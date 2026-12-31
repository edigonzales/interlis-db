package guru.interlis.db;

import guru.interlis.compiler.AnalysisBudget;
import guru.interlis.db.SchemaPlan.ModelFile;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.ModelSymbol;
import guru.interlis.model.Origin;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import guru.interlis.transfer.TransferPlan;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** One bounded local source closure, its compilation and the original files for MODEL. */
record SchemaSources(DbModelSources.Compiled compiled, List<ModelFile> modelFiles, TransferPlan labels) {
    SchemaSources(DbModelSources.Compiled compiled, List<ModelFile> modelFiles) {
        this(compiled, modelFiles, compiled.plan());
    }

    SchemaSources {
        modelFiles = List.copyOf(modelFiles);
    }

    static SchemaSources read(List<String> models, Path file, List<Path> imports, CancellationToken token)
            throws IOException {
        return read(models, file, imports, List.of(), SqlNames.Naming.DEFAULT, token);
    }

    static SchemaSources read(List<String> models, Path file, List<Path> imports, List<JobConfig.Entry> metadata,
                              SqlNames.Naming naming, CancellationToken token) throws IOException {
        var files = new ArrayList<Path>();
        files.add(file);
        files.addAll(imports);
        var sources = new LinkedHashMap<SourceId, SourceText>();
        var filenames = new HashMap<SourceId, String>();
        long totalLength = 0;
        for (var path : files) {
            token.throwIfCancellationRequested();
            var source = readSource(path);
            totalLength += source.text().length();
            if (totalLength > AnalysisBudget.defaults().maxTotalSourceUtf16Length()) {
                throw new DbException("Model file closure exceeds the size limit");
            }
            sources.put(source.id(), source);
            filenames.put(source.id(), path.getFileName().toString());
        }
        var initial = DbModelSources.compile(models, sources.values(), "model files", token);
        var compiled = metadata.isEmpty() ? initial : DbModelSources.compile(models, sources.values(), "model files",
                false, DbLabels.overlays(initial.plan(), metadata), token);
        // A file may declare further translations that contribute labels without adding storage roots.
        var labels = naming.nls() || !naming.languages().isEmpty()
                ? translations(compiled, metadata, token) : compiled.plan();
        var declarations = labels.models().stream()
                .map(model -> (ModelSymbol) labels.symbol(model.symbol()).known().orElseThrow())
                .collect(Collectors.groupingBy(model -> origin(model).range().source()));
        var modelFiles = new ArrayList<ModelFile>();
        for (var source : sources.values()) {
            var fileModels = declarations.get(source.id());
            if (fileModels == null) continue;
            // ili2db indexes complete source files, including sibling declarations
            // outside the transfer plan. They need no tables of their own.
            var syntax = compiled.syntax().stream().filter(unit -> unit.source().id().equals(source.id())).findFirst().orElseThrow();
            String modelEntries = syntax.root().models().stream().map(model -> {
                var dependencies = Stream.concat(model.imports().stream().map(entry -> entry.modelName()),
                        model.translationSource().stream().map(entry -> entry.text())).distinct().sorted().toList();
                return dependencies.isEmpty() ? model.name() : model.name() + "{ " + String.join(" ", dependencies) + "}";
            }).collect(Collectors.joining(" "));
            modelFiles.add(new ModelFile(filenames.get(source.id()), fileModels.getFirst().languageVersion(),
                    modelEntries, source.text()));
        }
        return new SchemaSources(compiled, modelFiles, labels);
    }

    private static TransferPlan translations(DbModelSources.Compiled compiled, List<JobConfig.Entry> metadata,
                                             CancellationToken token) {
        var selected = new LinkedHashSet<String>();
        compiled.plan().models().forEach(model -> selected.add(model.name().declared().last()));
        int known = selected.size();
        int before;
        do {
            before = selected.size();
            for (var file : compiled.syntax()) {
                token.throwIfCancellationRequested();
                for (var model : file.root().models()) {
                    if (model.translationSource().filter(source -> selected.contains(source.text())).isPresent()) {
                        selected.add(model.name());
                    }
                }
            }
        } while (selected.size() > before);
        if (known == selected.size()) return compiled.plan();
        var sources = compiled.syntax().stream().map(file -> file.source()).toList();
        var labels = DbModelSources.compile(List.copyOf(selected), sources, "model translations", token);
        return metadata.isEmpty() ? labels.plan() : DbModelSources.compile(List.copyOf(selected), sources,
                "model translations", false, DbLabels.overlays(labels.plan(), metadata), token).plan();
    }

    private static Origin.DeclaredOrigin origin(ModelSymbol model) {
        return (Origin.DeclaredOrigin) model.header().origin();
    }

    static SourceText readSource(Path file) throws IOException {
        String filename = file.getFileName().toString();
        if (!filename.toLowerCase(Locale.ROOT).endsWith(".ili") || filename.codePointCount(0, filename.length()) > 250) {
            throw new DbException("Expected an .ili model filename of at most 250 characters");
        }
        if (!Files.isRegularFile(file)) {
            throw new DbException("Expected a regular .ili model file: " + filename);
        }
        int maxBytes = 4 * Ili2dbLayout.MAX_MODEL_CHARACTERS;
        byte[] bytes;
        try (var input = Files.newInputStream(file)) {
            bytes = input.readNBytes(maxBytes + 1);
        }
        if (bytes.length > maxBytes) throw new DbException("Model file exceeds the size limit");
        String content;
        try {
            content = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (java.nio.charset.CharacterCodingException malformed) {
            // Legacy INTERLIS 2.3 files may carry a Latin-1 licence block.
            // Never guess the encoding of declarations, literals or metadata.
            String legacy = new String(bytes, StandardCharsets.ISO_8859_1);
            int end = legacy.indexOf("*/");
            if (!legacy.startsWith("/*") || end < 0 || !legacy.substring(end + 2).stripLeading().startsWith("INTERLIS 2.3;")
                    || !StandardCharsets.US_ASCII.newEncoder().canEncode(legacy.substring(end + 2))) {
                throw new DbException("Invalid UTF-8 in model file " + filename, malformed);
            }
            content = legacy;
        }
        if (content.codePointCount(0, content.length()) > Ili2dbLayout.MAX_MODEL_CHARACTERS) {
            throw new DbException("Model file exceeds the size limit");
        }
        return new SourceText(new SourceId(file.toUri().toString()), new SourceRevision(1), content);
    }
}
