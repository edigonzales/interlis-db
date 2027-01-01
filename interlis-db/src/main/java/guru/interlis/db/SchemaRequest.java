package guru.interlis.db;

import guru.interlis.db.DatabaseCommand.*;
import guru.interlis.db.Ili2dbLayout.SchemaOption;
import guru.interlis.execution.CancellationToken;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

import static guru.interlis.db.JobOption.*;

/** Bind effective settings and model sources once for schema import and combined import. */
record SchemaRequest(Map<JobOption, String> settings, BackendProfile backend, List<String> warnings) {
    private boolean enabled(JobOption key) { return Boolean.parseBoolean(settings.get(key)); }

    CreateSchema resolve(ModelSelection selection, Path file, List<Path> extra, JobResources resources,
                         CancellationToken token, Ili2dbSchemaOptions.Mapping mapping,
                         Set<JobOption> explicit, Nullability nullability) throws IOException {
        var pair = Optional.ofNullable(settings.get(ALT_SRS_MODEL)).map(value ->
                DbCrsPair.Models.parse(value, value.split("=", -1)[0]));
        if (pair.isPresent()) {
            var names = pair.orElseThrow().names();
            if (!enabled(MULTI_SRS) || !names.containsAll(selection.names())
                    || selection.origin() == Origin.COMMAND_LINE && !selection.names().equals(List.of(names.getFirst()))) {
                throw new DbException("Alternate CRS model requires multiple CRS support and selection of the original model alone");
            }
            selection = new ModelSelection(names, selection.origin(), selection.languages());
        }
        var sources = selection.sources(file, extra, resources, enabled(DO_SCHEMA_IMPORT), token);
        var flags = EnumSet.noneOf(SchemaOption.class);
        Ili2dbSchemaOptions.FLAGS.forEach((name, flag) -> { if (enabled(name)) flags.add(flag); });
        String authority = settings.getOrDefault(DEFAULT_SRS_AUTH, "EPSG");
        if (!Set.of("EPSG", "epsg").contains(authority)) {
            throw new DbException("Only EPSG is supported for the default CRS authority");
        }
        int epsg = settings.containsKey(DEFAULT_SRS_CODE)
                ? Ili2dbLayout.parseEpsgCode(settings.get(DEFAULT_SRS_CODE), "the default EPSG code") : 0;
        Long min = settings.containsKey(ID_SEQ_MIN) ? Long.valueOf(settings.get(ID_SEQ_MIN)) : null;
        Long max = settings.containsKey(ID_SEQ_MAX) ? Long.valueOf(settings.get(ID_SEQ_MAX)) : null;
        if (backend == GeoPackageBackend.PROFILE && (min != null || max != null)) {
            warnings.add("GeoPackage uses a table counter. Sequence bounds have no effect");
        }
        var schema = new Schema(sources.isEmpty() ? null : sources.getFirst(),
                sources.isEmpty() ? List.of() : sources.subList(1, sources.size()), enabled(CREATE_GEOM_IDX),
                backend == FileGdbBackend.PROFILE || backend == GeoPackageBackend.PROFILE ? !enabled(GPKG_MULTI_GEOM_PER_TABLE) : enabled(ONE_GEOM_PER_TABLE),
                epsg, enabled(MULTI_SRS), flags, backend == GeoPackageBackend.PROFILE
                        ? SchemaPlan.SequenceBounds.DEFAULT : new SchemaPlan.SequenceBounds(min, max));
        if (backend == DuckDbBackend.PROFILE && !enabled(STROKE_ARCS)) {
            throw new DbException("DuckDB schema creation requires arc stroking");
        }
        var lookup = DbEnumOptions.Lookup.NONE;
        for (var key : settings.keySet()) {
            if (!Boolean.parseBoolean(settings.get(key))) continue;
            switch (key) {
                case CREATE_SINGLE_ENUM_TAB -> lookup = DbEnumOptions.Lookup.SINGLE;
                case CREATE_ENUM_TABS -> lookup = DbEnumOptions.Lookup.PER_DEFINITION;
                case CREATE_ENUM_TABS_WITH_ID -> lookup = DbEnumOptions.Lookup.WITH_ID;
                default -> { }
            }
        }
        var enums = new DbEnumOptions(enabled(CREATE_ENUM_COL_AS_ITF_CODE), enabled(CREATE_ENUM_TXT_COL),
                enabled(BEAUTIFY_ENUM_DISP_NAME), lookup);
        boolean qualified = false;
        boolean byTopic = false;
        for (var key : settings.keySet()) {
            if (enabled(key) && (key == DISABLE_NAME_OPTIMIZATION || key == NAME_BY_TOPIC)) {
                qualified = key == DISABLE_NAME_OPTIMIZATION;
                byTopic = !qualified;
            }
        }
        int length;
        try { length = Integer.parseInt(settings.getOrDefault(MAX_NAME_LENGTH, "60")); }
        catch (NumberFormatException e) { throw new DbException("Invalid maximum identifier length"); }
        var naming = new SqlNames.Naming(length, qualified, JobConfig.list(settings.get(NAME_LANG)), enabled(CREATE_NLS_TAB));
        var specified = EnumSet.noneOf(JobOption.class);
        specified.addAll(explicit);
        settings.forEach((key, value) -> {
            if (key.schema && (!Ili2dbSchemaOptions.MAPPING.containsKey(key) || enabled(key))) specified.add(key);
        });
        return new CreateSchema(schema, pair, mapping.inheritance(), mapping.transformations(),
                enabled(STROKE_ARCS), enums, nullability,
                new SqlNames.Options(settings.getOrDefault(ID_COLUMN, Ili2dbLayout.ID_COLUMN), byTopic, naming),
                settings.containsKey(ILI_META_ATTRS) ? JobConfig.read(Path.of(settings.get(ILI_META_ATTRS)).toAbsolutePath().normalize()) : List.of(),
                DbMapping.CrsDefaults.parse(epsg, settings.get(MODEL_SRS_CODE), authority),
                specified);
    }
}
