package guru.interlis.db;

import guru.interlis.db.DatabaseCommand.Origin;
import guru.interlis.db.DatabaseCommand.Query;
import guru.interlis.execution.CancellationToken;
import guru.interlis.syntax.ParseMode;
import guru.interlis.syntax.ParseOptions;
import guru.interlis.syntax.SyntaxServices;
import guru.interlis.xtf.XtfHeaderProbe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Resolve local roots without interpreting ILI or XTF syntax in the CLI. */
record ModelSelection(List<String> names, Origin origin, List<String> languages) {
    ModelSelection(List<String> names, Origin origin) {
        this(names, origin, List.of("ili2_4", "ili2_3"));
    }

    static ModelSelection ili(Path path, CancellationToken token) throws IOException {
        var syntax = SyntaxServices.create().parse(SchemaSources.readSource(path),
                ParseOptions.defaults(ParseMode.EDITOR), token);
        var models = syntax.root().models();
        if (models.isEmpty()) throw new DbException.InvalidInput("no models given");
        return new ModelSelection(List.of(models.getLast().name()), Origin.ILI);
    }

    static ModelSelection header(List<DbTransfer.InputFile> files, CancellationToken token) throws IOException {
        var names = new LinkedHashSet<String>();
        String language = null;
        for (var file : files) {
            try (var stream = Files.newInputStream(file.path())) {
                var header = XtfHeaderProbe.inspectIli2db(stream, 1024, token);
                String current = switch (header.encoding()) {
                    case XTF23 -> "ili2_3";
                    case XTF24 -> "ili2_4";
                };
                if (language != null && !language.equals(current)) throw new DbException("Mixed XTF language versions");
                language = current;
                names.addAll(header.models().keySet());
            } catch (XtfHeaderProbe.InvalidHeader failure) {
                throw new DbException("Invalid XTF header", failure);
            }
        }
        return new ModelSelection(List.copyOf(names), Origin.HEADER, List.of(language));
    }

    List<Path> sources(Path explicit, JobResources resources, boolean allowStored, CancellationToken token) throws IOException {
        return sources(explicit, List.of(), resources, allowStored, token);
    }

    List<Path> sources(Path explicit, List<Path> extra, JobResources resources,
                       boolean allowStored, CancellationToken token) throws IOException {
        var paths = new LinkedHashSet<Path>();
        var pending = new LinkedHashSet<>(names);
        if (explicit != null) paths.add(explicit);
        paths.addAll(extra);
        var supplied = List.copyOf(paths).iterator();
        var found = new LinkedHashSet<String>();
        while (!pending.isEmpty() || supplied.hasNext()) {
            token.throwIfCancellationRequested();
            Path path = supplied.hasNext() ? supplied.next() : null;
            if (path == null) {
                var name = pending.getFirst();
                if (!name.matches("[a-zA-Z][a-zA-Z0-9_]*")) throw new DbException("Invalid model name");
                // A 2.4 source may depend on a library available only in 2.3.
                var candidates = languages.equals(List.of("ili2_4")) && !names.contains(name)
                        ? List.of("ili2_4", "ili2_3") : languages;
                path = resources.model(name, candidates);
                if (path == null) {
                    // A combined import may bind an existing schema using only %ILI_FROM_DB.
                    if (allowStored) return List.of();
                    throw new DbException.InvalidInput("Local model not found: " + name);
                }
                if (!paths.add(path)) throw new DbException("Model not declared by " + path.getFileName());
            }
            var syntax = SyntaxServices.create().parse(SchemaSources.readSource(path),
                    ParseOptions.defaults(ParseMode.EDITOR), token);
            // An explicitly supplied broken source must not be rescued by a repository hit.
            if (path.equals(explicit) && (syntax.root().models().isEmpty()
                    || syntax.diagnostics().stream().anyMatch(d -> d.severity() == guru.interlis.diagnostics.Severity.ERROR))) {
                throw new DbException.InvalidInput("Invalid model source: " + path.getFileName());
            }
            for (var model : syntax.root().models()) {
                found.add(model.name());
                for (var dependency : model.imports()) pending.add(dependency.modelName());
            }
            pending.remove("INTERLIS");
            pending.removeAll(found);
        }
        return List.copyOf(paths);
    }

    static Path locate(String name, Path directory, CancellationToken token, List<String> unreadable) throws IOException {
        Path named = directory.resolve(name + ".ili");
        if (Files.isRegularFile(named)) return named;
        Path candidate = null;
        try (var entries = Files.newDirectoryStream(directory, "*.ili")) {
            for (var file : entries) {
                token.throwIfCancellationRequested();
                if (!Files.isRegularFile(file)) continue;
                guru.interlis.source.SourceText source;
                try {
                    source = SchemaSources.readSource(file);
                } catch (DbException failure) {
                    if (!(failure.getCause() instanceof java.nio.charset.CharacterCodingException)) throw failure;
                    unreadable.add(file.getFileName().toString());
                    continue;
                }
                var parsed = SyntaxServices.create().parse(source, ParseOptions.defaults(ParseMode.EDITOR), token);
                if (parsed.root().models().stream().noneMatch(model -> model.name().equals(name))) continue;
                if (candidate != null) throw new DbException("Ambiguous local model: " + name);
                candidate = file;
            }
        }
        return candidate;
    }

    static List<String> stored(Database db, Query query) throws SQLException {
        var topics = new ArrayList<>(query.topics());
        if (topics.isEmpty()) {
            ExportBaskets selection;
            if (!query.datasets().isEmpty()) {
                var ids = new ArrayList<Long>();
                for (String name : query.datasets()) ids.add(DbDatasetWrite.findDataset(db, name)
                        .orElseThrow(() -> new DbException("Dataset does not exist: " + name)));
                selection = ExportBaskets.byValues("dataset", ids);
            } else selection = ExportBaskets.byValues(Ili2dbLayout.T_ILI_TID, query.baskets());
            try (var statement = selection.prepare(db, "SELECT DISTINCT topic FROM export_baskets ORDER BY topic");
                 var rows = statement.executeQuery()) {
                while (rows.next()) topics.add(rows.getString(1));
            }
        }
        var names = new LinkedHashSet<String>();
        for (var topic : topics) {
            if (topic == null || topic.indexOf('.') < 1) throw new DbException("Invalid basket topic");
            names.add(topic.substring(0, topic.indexOf('.')));
        }
        if (names.isEmpty()) throw new DbException("no models given");
        return List.copyOf(names);
    }
}
