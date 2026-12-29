package guru.interlis.db;

import guru.interlis.compiler.AnalysisBudget;
import guru.interlis.db.SchemaPlan.ModelFile;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.ModelImport;
import guru.interlis.model.ModelSymbol;
import guru.interlis.model.ModelTranslation;
import guru.interlis.model.Origin;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** One bounded local source closure, its compilation and the original files for MODEL. */
record SchemaSources(DbModelSources.Compiled compiled, List<ModelFile> modelFiles) {
    SchemaSources {
        modelFiles = List.copyOf(modelFiles);
    }

    static SchemaSources read(List<String> models, Path file, List<Path> imports, CancellationToken token)
            throws IOException {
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
        var compiled = DbModelSources.compile(models, sources.values(), "model files", token);
        var declarations = compiled.plan().models().stream()
                .map(model -> (ModelSymbol) compiled.plan().symbol(model.symbol()).known().orElseThrow())
                .collect(Collectors.groupingBy(model -> origin(model).range().source()));
        var modelFiles = new ArrayList<ModelFile>();
        for (var source : sources.values()) {
            var fileModels = declarations.get(source.id());
            if (fileModels == null) continue;
            String modelEntries = fileModels.stream().sorted(Comparator.comparingInt(model -> origin(model).range().startOffset()))
                    .map(SchemaSources::modelEntry).collect(Collectors.joining(" "));
            modelFiles.add(new ModelFile(filenames.get(source.id()), fileModels.getFirst().languageVersion(),
                    modelEntries, source.text()));
        }
        return new SchemaSources(compiled, modelFiles);
    }

    private static Origin.DeclaredOrigin origin(ModelSymbol model) {
        return (Origin.DeclaredOrigin) model.header().origin();
    }

    private static String modelEntry(ModelSymbol model) {
        String name = model.name().value();
        var imports = Stream.concat(model.imports().stream().map(ModelImport::importedModel),
                model.translation().stream().map(ModelTranslation::sourceModel)).distinct().sorted().toList();
        return imports.isEmpty() ? name : name + "{ " + String.join(" ", imports) + "}";
    }

    private static SourceText readSource(Path file) throws IOException {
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
        String content = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        if (content.codePointCount(0, content.length()) > Ili2dbLayout.MAX_MODEL_CHARACTERS) {
            throw new DbException("Model file exceeds the size limit");
        }
        return new SourceText(new SourceId(file.toUri().toString()), new SourceRevision(1), content);
    }
}
