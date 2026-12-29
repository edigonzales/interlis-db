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
record ModelSelection(List<String> names, Origin origin) {
    static ModelSelection ili(Path path, CancellationToken token) throws IOException {
        var syntax = SyntaxServices.create().parse(SchemaSources.readSource(path),
                ParseOptions.defaults(ParseMode.EDITOR), token);
        var models = syntax.root().models();
        if (models.isEmpty()) throw new DbException("no models given");
        return new ModelSelection(List.of(models.getLast().name()), Origin.ILI);
    }

    static ModelSelection header(List<DbTransfer.InputFile> files, CancellationToken token) throws IOException {
        var names = new LinkedHashSet<String>();
        for (var file : files) {
            try (var stream = Files.newInputStream(file.path())) {
                names.addAll(XtfHeaderProbe.inspect(stream, 1024, token).models().keySet());
            } catch (XtfHeaderProbe.InvalidHeader failure) {
                throw new DbException("Invalid XTF header", failure);
            }
        }
        return new ModelSelection(List.copyOf(names), Origin.HEADER);
    }

    List<Path> sources(Path explicit, List<Path> directories, CancellationToken token) throws IOException {
        var paths = new LinkedHashSet<Path>();
        var pending = new LinkedHashSet<>(names);
        if (explicit != null) paths.add(explicit);
        var found = new LinkedHashSet<String>();
        while (!pending.isEmpty() || explicit != null) {
            token.throwIfCancellationRequested();
            Path path = explicit;
            if (path == null) {
                var name = pending.getFirst();
                if (!name.matches("[a-zA-Z][a-zA-Z0-9_]*")) throw new DbException("Invalid model name");
                path = directories.stream().map(dir -> dir.resolve(name + ".ili")).filter(Files::isRegularFile)
                        .findFirst().orElseThrow(() -> new DbException("Local model not found: " + name));
                if (!paths.add(path)) throw new DbException("Model not declared by " + path.getFileName());
            }
            explicit = null;
            var syntax = SyntaxServices.create().parse(SchemaSources.readSource(path),
                    ParseOptions.defaults(ParseMode.EDITOR), token);
            for (var model : syntax.root().models()) {
                found.add(model.name());
                for (var dependency : model.imports()) pending.add(dependency.modelName());
            }
            pending.remove("INTERLIS");
            pending.removeAll(found);
        }
        return List.copyOf(paths);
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
