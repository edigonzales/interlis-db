package guru.interlis.db;

import guru.interlis.model.NumericType;
import guru.interlis.model.TextType;
import guru.interlis.model.TypeDescriptor;

import java.util.List;
import java.util.stream.Collectors;

import static guru.interlis.db.Database.quote;
import static guru.interlis.db.Ili2dbLayout.ATTRNAME;
import static guru.interlis.db.Ili2dbLayout.ATTRNAME_KEY;
import static guru.interlis.db.Ili2dbLayout.CREATE_DATE_COLUMN;
import static guru.interlis.db.Ili2dbLayout.DATASET;
import static guru.interlis.db.Ili2dbLayout.DATASET_KEY;
import static guru.interlis.db.Ili2dbLayout.KEY_OBJECT;
import static guru.interlis.db.Ili2dbLayout.LAST_CHANGE_COLUMN;
import static guru.interlis.db.Ili2dbLayout.MODEL;
import static guru.interlis.db.Ili2dbLayout.MODEL_KEY;
import static guru.interlis.db.Ili2dbLayout.SEQUENCE;
import static guru.interlis.db.Ili2dbLayout.USER_COLUMN;
import static guru.interlis.db.LayoutSettingsCodec.UUID_DEFAULT;

/** DDL expressions for the shared schema writer. Container registration stays with the backend. */
abstract class SchemaDialect {
    List<DbMapping.Column> collectionColumns(DbMapping.DirectCollection collection, DbInheritance.Profile profile) {
        return collection.columns();
    }

    private final String schema;
    private final java.util.List<String> created = new java.util.ArrayList<>();

    List<String> createdTables() { return List.copyOf(created); }

    final LayoutSettingsCodec.Format format;
    final DbEnumOptions enumOptions;

    SchemaDialect(String schema, LayoutSettingsCodec.Format format, DbEnumOptions enumOptions) {
        this.schema = schema;
        this.format = format;
        this.enumOptions = enumOptions;
    }

    DbEnumOptions enumOptions() { return enumOptions; }
    String table(String name) { return Database.qualified(schema, format.names().stored(name)); }

    enum ForeignKeys { INLINE, ALTER_TABLE, METADATA_ONLY }
    abstract ForeignKeys foreignKeys();
    boolean deferredColumnChecks() { return false; }
    abstract String primary();
    abstract String idType();
    abstract String text(int length);
    abstract String timestamp();
    abstract String tidType(boolean uuid);
    abstract String sequenceDefault();
    String booleanType() { return "BOOLEAN"; }
    String enumIdExpression() { return ""; }
    abstract String uniqueConstraint(String name, String columns);
    abstract String index(String table, String column);
    abstract String references(String target);
    abstract String arrayType(DbArray array);
    abstract String jsonType();
    abstract String uuidType();
    abstract String binaryType();
    abstract String xmlType();
    abstract String decimalType(TypeDescriptor type);
    abstract String geometryType(DbMapping.Column column);
    abstract void addAllocator(List<String> commands);
    abstract void addMetadata(List<String> ddl);
    void addLookupIndexes(List<String> commands, SchemaPlan plan, boolean newSchema) { }
    abstract void addSpatialIndexes(List<String> commands, SchemaPlan plan);

    String compositePrimary(String columns) { return ", PRIMARY KEY (" + columns + ")"; }

    String modelKeyColumns() { return "modelName, iliversion"; }

    void addUniqueKey(DbMapping.Table table, List<String> key, List<String> columns, List<String> indexes) {
        columns.add("UNIQUE (" + key.stream().map(Database::quote).collect(Collectors.joining(", ")) + ")");
    }

    final String uniqueIndex(String name, String table, String columns) {
        return "CREATE UNIQUE INDEX " + quote(Ili2dbLayout.foldedName(name)) + " ON " + table(table)
                + " (" + columns + ")";
    }

    final void addSequence(List<String> commands, SchemaPlan.SequenceBounds sequence) {
        commands.add("CREATE SEQUENCE " + table(SEQUENCE)
                + (sequence.minimum() == null ? "" : " MINVALUE " + sequence.minimum())
                + (sequence.maximum() == null ? "" : " MAXVALUE " + sequence.maximum()));
    }

    final void addMetadataIndexes(List<String> ddl, String modelKey) {
        ddl.add(uniqueIndex(DATASET_KEY, DATASET, "datasetName"));
        ddl.add(uniqueIndex(modelKey, MODEL, modelKeyColumns()));
        ddl.add(uniqueIndex(ATTRNAME_KEY, ATTRNAME, "ColOwner, SqlName"));
    }

    String foreignKey(SchemaPlan.ForeignKey key) {
        return "FOREIGN KEY (" + quote(format.names().stored(key.column())) + ") " + references(key.target());
    }

    String create(String table, String columns) {
        created.add(table);
        return "CREATE TABLE " + table(table) + " (" + columns + ")";
    }

    String create(String table, String columns, List<SchemaPlan.ForeignKey> foreignKeys) {
        String constraints = foreignKeys.stream().map(key -> ", " + foreignKey(key)).collect(Collectors.joining());
        return create(table, columns + constraints);
    }

    String primaryId(String rowId) {
        return quote(format.names().stored(rowId)) + " " + idType() + primary();
    }

    List<String> auditColumns() {
        return List.of(LAST_CHANGE_COLUMN + " " + timestamp() + " NOT NULL", CREATE_DATE_COLUMN + " " + timestamp()
                + " NOT NULL", USER_COLUMN + " " + text(40) + " NOT NULL");
    }

    static String numericType(TypeDescriptor type) {
        var decimal = DbDecimal.describe((NumericType) type);
        return "numeric(" + decimal.precision() + "," + decimal.scale() + ")";
    }

    String columnType(DbMapping.Column column, int index) {
        if (index == 1 && column.enumText().isPresent()) return text(255);
        if (column.array().isPresent()) return arrayType(column.array().orElseThrow());
        if (column.jsonValue().isPresent()) return jsonType();
        if (column.textExpansion().isPresent()) {
            return column.textExpansion().orElseThrow().translations().isEmpty() && index == 1 ? text(2) : "TEXT";
        }
        return switch (column.kind()) {
            case BOOLEAN -> booleanType();
            case INTEGER -> "INTEGER";
            case BIGINT -> idType();
            case DATE -> "DATE";
            case TIME -> "TIME";
            case DATETIME -> timestamp();
            case FORMATTED, OID_TEXT, CLASS_NAME, ATTRIBUTE_PATH, REFERENCE_TEXT -> text(255);
            case UUID -> uuidType();
            case BINARY -> binaryType();
            case XML -> xmlType();
            case DECIMAL -> decimalType(column.effectiveType().orElseThrow());
            case ENUMERATION -> column.enumeration().isPresent() || enumOptions.lookup() == DbEnumOptions.Lookup.WITH_ID
                    ? idType() : text(255);
            case REFERENCE -> idType();
            case POINT, POLYLINE, SURFACE, MULTIPOINT, MULTICURVE, MULTISURFACE -> geometryType(column);
            case TEXT -> {
                var type = (TextType) column.effectiveType().orElseThrow();
                int length = type.maxLength().orElse(0);
                yield length > 0 ? text(length) : "TEXT";
            }
        };
    }

    static final class GeoPackage extends SchemaDialect {
        GeoPackage(DbEnumOptions options) { super("main", GeoPackageBackend.FORMAT, options); }

        @Override ForeignKeys foreignKeys() { return ForeignKeys.INLINE; }
        @Override String primary() { return " NOT NULL PRIMARY KEY"; }
        @Override String idType() { return "INTEGER"; }
        @Override String text(int length) { return "TEXT(" + length + ")"; }
        @Override String timestamp() { return "DATETIME"; }
        @Override String uuidType() { return text(36); }
        @Override String binaryType() { return "BLOB"; }
        @Override String xmlType() { return "TEXT"; }
        @Override String decimalType(TypeDescriptor type) { return "DOUBLE"; }
        @Override String geometryType(DbMapping.Column column) { return column.geometryType(); }
        @Override String tidType(boolean uuid) { return text(uuid ? 36 : 200); }
        @Override String sequenceDefault() { return ""; }
        @Override String arrayType(DbArray array) { return "TEXT"; }
        @Override String jsonType() { return "TEXT"; }
        @Override String uniqueConstraint(String name, String columns) {
            return ", CONSTRAINT " + quote(name) + " UNIQUE (" + columns + ")";
        }
        @Override String references(String target) {
            return "REFERENCES " + quote(target) + " DEFERRABLE INITIALLY DEFERRED";
        }
        @Override String index(String table, String column) {
            String name = table + "_" + Ili2dbLayout.foldedName(column) + "_idx";
            return "CREATE INDEX " + quote(name) + " ON " + quote(table) + " (" + quote(column) + ")";
        }
        @Override void addAllocator(List<String> commands) { /* Counter table created with the metadata. */ }
        @Override void addMetadata(List<String> ddl) {
            ddl.add(create(KEY_OBJECT, "T_Key " + text(30) + primary() + ", T_LastUniqueId INTEGER NOT NULL"
                    + ", T_LastChange DATETIME NOT NULL, T_CreateDate DATETIME NOT NULL, T_User " + text(40) + " NOT NULL"));
        }
        @Override void addSpatialIndexes(List<String> commands, SchemaPlan plan) {
            // GeoPackageSchema registers the RTree and triggers after the contents rows.
        }
    }

    static final class Postgres extends SchemaDialect {
        @Override
        List<DbMapping.Column> collectionColumns(DbMapping.DirectCollection collection, DbInheritance.Profile profile) {
            // ili2pg 5.5.2 Smart1 emits the two reference alternatives in reverse order.
            // Only DDL is positional. Existing layouts stay bound by ATTRNAME.
            var columns = collection.columns();
            return profile == DbInheritance.Profile.SMART1 && columns.size() == 2
                    && columns.stream().allMatch(column -> column.kind() == DbMapping.Kind.REFERENCE
                    && column.slot().symbol().equals(collection.element().slot().symbol())) ? columns.reversed() : columns;
        }

        private final SqlDialect spatial;

        private final SchemaPlan.SequenceBounds sequence;

        Postgres(String schema, SqlDialect spatial, DbEnumOptions options, SchemaPlan.SequenceBounds sequence) {
            super(schema, PostgisBackend.FORMAT, options);
            this.spatial = spatial;
            this.sequence = sequence;
        }

        @Override void addUniqueKey(DbMapping.Table table, List<String> key, List<String> columns, List<String> indexes) {
            var shapes = table.columns().stream().filter(c -> c.kind().geometry()).map(DbMapping.Column::name)
                    .collect(Collectors.toSet());
            if (key.stream().noneMatch(shapes::contains)) {
                super.addUniqueKey(table, key, columns, indexes);
                return;
            }
            String expression = key.stream().map(name -> shapes.contains(name)
                    ? spatial.extensionObject("st_asbinary") + "(" + quote(name) + ")" : quote(name))
                    .collect(Collectors.joining(", "));
            indexes.add("CREATE UNIQUE INDEX ON " + table(table.name()) + " (" + expression + ")");
        }

        @Override ForeignKeys foreignKeys() { return ForeignKeys.ALTER_TABLE; }
        @Override String primary() { return " PRIMARY KEY"; }
        @Override String idType() { return "bigint"; }
        @Override String text(int length) { return "varchar(" + length + ")"; }
        @Override String timestamp() { return "timestamp"; }
        @Override String uuidType() { return "uuid"; }
        @Override String binaryType() { return "bytea"; }
        @Override String xmlType() { return "xml"; }
        @Override String decimalType(TypeDescriptor type) { return numericType(type); }
        @Override String geometryType(DbMapping.Column column) {
            return spatial.extensionObject("geometry") + "(" + column.geometryType() + (column.dimensions() == 3 ? "Z" : "") + ", " + column.srsId() + ")";
        }
        @Override String tidType(boolean uuid) { return uuid ? "uuid DEFAULT " + UUID_DEFAULT : text(200); }
        @Override String jsonType() { return "jsonb"; }
        @Override String arrayType(DbArray array) {
            String element = switch (array.kind()) {
                case TEXT -> array.textLength() == 0 ? "TEXT" : text(array.textLength());
                case ENUMERATION -> enumOptions.numeric() ? idType() : text(255);
                case BOOLEAN -> booleanType();
                case INTEGER -> "INTEGER";
                case DECIMAL -> numericType(array.type());
                case DATE -> "DATE";
                case TIME -> "TIME";
                case DATETIME -> "TIMESTAMP";
                case UUID -> "UUID";
                case REFERENCE -> "BIGINT";
                case REFERENCE_TEXT -> text(255);
                default -> throw new IllegalStateException("Unsupported SQL array element " + array.kind());
            };
            return element + "[]";
        }

        @Override String uniqueConstraint(String name, String columns) { return ""; }
        @Override String references(String target) {
            return "REFERENCES " + table(target) + " DEFERRABLE INITIALLY DEFERRED";
        }
        @Override String index(String table, String column) {
            return "CREATE INDEX ON " + table(table) + " (" + quote(Ili2dbLayout.foldedName(column)) + ")";
        }

        @Override String sequenceDefault() {
            String name = table(SEQUENCE).replace("\\", "\\\\").replace("'", "''");
            return " DEFAULT pg_catalog.nextval(E'" + name + "'::pg_catalog.regclass)";
        }

        @Override void addAllocator(List<String> commands) { addSequence(commands, sequence); }
        @Override void addMetadata(List<String> ddl) { addMetadataIndexes(ddl, MODEL_KEY); }
        @Override void addSpatialIndexes(List<String> commands, SchemaPlan plan) {
            for (String table : plan.addedStorageTables()) {
                for (var geometry : plan.geometryColumns().getOrDefault(table, List.of())) {
                    commands.add("CREATE INDEX ON " + table(table)
                            + " USING gist (" + quote(geometry.column().name()) + ")");
                }
            }
        }
    }
}
