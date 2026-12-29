package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.DbMapping.Kind;
import guru.interlis.db.DbMapping.Table;
import guru.interlis.db.LayoutSettingsCodec.Settings;
import guru.interlis.db.ReferenceBinding.Forward;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TransferPlan;

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static guru.interlis.db.Ili2dbLayout.ATTRNAME;
import static guru.interlis.db.Ili2dbLayout.BASKET;
import static guru.interlis.db.Ili2dbLayout.DATASET;
import static guru.interlis.db.Ili2dbLayout.PREFIX;
import static guru.interlis.db.Ili2dbLayout.T_BASKET;
import static guru.interlis.db.Ili2dbLayout.T_CREATE_DATE;
import static guru.interlis.db.Ili2dbLayout.T_DATASET_NAME;
import static guru.interlis.db.Ili2dbLayout.T_ILI_TID;
import static guru.interlis.db.Ili2dbLayout.T_LAST_CHANGE;
import static guru.interlis.db.Ili2dbLayout.T_SEQ;
import static guru.interlis.db.Ili2dbLayout.T_TYPE;
import static guru.interlis.db.Ili2dbLayout.T_USER;
import static guru.interlis.db.Ili2dbLayout.foldedName;

/** Reads physical catalog facts for the selected tables. Names are folded only where the backend does so. */
final class CatalogFacts {
    private CatalogFacts() { }

    private static final Set<String> SUPPLEMENTARY_COLUMNS =
            Set.of(T_TYPE, T_SEQ, T_DATASET_NAME, T_USER, T_CREATE_DATE, T_LAST_CHANGE);

    record CatalogTable(String name, Map<String, String> columns, Set<String> notNull, Set<String> used) { }
    record PhysicalColumns(Map<String, String> types, Set<String> notNull) { }

    /** Only physical constraints determine whether an unresolved reference may start as NULL. */
    static Map<Column, Forward> referenceWrites(Database db, List<Table> tables, Map<SymbolRef, CatalogTable> catalog,
                                                CancellationToken token) throws SQLException {
        var writes = new IdentityHashMap<Column, Forward>();
        var checks = db.gpkg() ? Map.<String, Set<String>>of() : mandatoryCheckColumns(db, tables);
        for (var table : tables) {
            token.throwIfCancellationRequested();
            var physical = catalog.get(table.object().symbol());
            var checked = checks.getOrDefault(table.name(), Set.of());
            Set<String> immediate = null;
            for (var column : table.columns()) {
                if (column.kind() != Kind.REFERENCE) continue;
                String name = key(db, column.name());
                if (!physical.notNull().contains(name) && !checked.contains(name)) continue;
                // A key reservation must identify one local target branch.
                if (column.external() || table.columns().stream().anyMatch(other ->
                        other != column && other.slot().symbol().equals(column.slot().symbol()))) {
                    writes.put(column, Forward.REJECT);
                    continue;
                }
                if (immediate == null) immediate = immediateForeignKeys(db, table.name());
                writes.put(column, immediate.contains(name) ? Forward.EXISTING_KEY : Forward.RESERVE_KEY);
            }
        }
        return writes;
    }

    private static Set<String> immediateForeignKeys(Database db, String table) throws SQLException {
        var immediate = new HashSet<String>();
        if (db.gpkg()) {
            // SQLite's JDBC driver reports a fixed deferrability. Match the actual table constraint
            // for this source column. Unrecognised declarations are treated as immediate.
            String sql = """
                    SELECT fk."from", s.sql, count(*) OVER (PARTITION BY lower(fk."from")),
                           count(*) OVER (PARTITION BY fk.id)
                    FROM sqlite_schema s, pragma_foreign_key_list(s.name) fk
                    WHERE s.type='table' AND s.name=? COLLATE NOCASE
                    """;
            try (var statement = db.connection().prepareStatement(sql)) {
                statement.setString(1, table);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        String column = rows.getString(1);
                        // Only reserve keys for unambiguous, single-column constraints.
                        if (rows.getInt(3) != 1 || rows.getInt(4) != 1 || !deferredKey(rows.getString(2), column)) {
                            immediate.add(key(db, column));
                        }
                    }
                }
            }
        } else {
            var metadata = db.connection().getMetaData();
            try (var rows = metadata.getImportedKeys(db.connection().getCatalog(), db.schema(), table)) {
                while (rows.next()) {
                    if (rows.getShort("DEFERRABILITY") != DatabaseMetaData.importedKeyInitiallyDeferred) {
                        immediate.add(rows.getString("FKCOLUMN_NAME"));
                    }
                }
            }
        }
        return immediate;
    }

    private static boolean deferredKey(String ddl, String column) {
        String identifier = "(?:" + Pattern.quote(Database.quote(column)) + "|" + Pattern.quote(column) + ")";
        String name = "(?:\"(?:\"\"|[^\"])+\"|\\w+)";
        String constraint = "(?:CONSTRAINT\\s+" + name + "\\s+)?";
        String tableKey = constraint + "FOREIGN\\s+KEY\\s*\\(\\s*" + identifier + "\\s*\\)\\s+";
        String inlineKey = identifier + "\\s+INTEGER(?:\\s+NOT\\s+NULL)?\\s+" + constraint;
        String references = "REFERENCES\\s+" + name + "(?:\\s*\\([^)]*\\))?\\s+DEFERRABLE\\s+INITIALLY\\s+DEFERRED\\b";
        return Pattern.compile("(?i)[(,]\\s*(?:" + tableKey + "|" + inlineKey + ")" + references).matcher(ddl).find();
    }

    private static Map<String, Set<String>> mandatoryCheckColumns(Database db, List<Table> tables) throws SQLException {
        var names = tables.stream().filter(table -> table.columns().stream().anyMatch(c -> c.kind() == Kind.REFERENCE))
                .map(Table::name).toList();
        if (names.isEmpty()) return Map.of();
        String sql = """
                SELECT t.relname, a.attname
                FROM pg_catalog.pg_constraint c
                JOIN pg_catalog.pg_class t ON t.oid=c.conrelid
                JOIN pg_catalog.pg_namespace n ON n.oid=t.relnamespace
                JOIN pg_catalog.pg_attribute a ON a.attrelid=t.oid AND c.conkey=ARRAY[a.attnum]
                WHERE n.nspname=? AND t.relname = ANY (?) AND c.contype='c'
                  AND pg_catalog.pg_get_expr(c.conbin,c.conrelid) = '(' || pg_catalog.quote_ident(a.attname) || ' IS NOT NULL)'
                """;
        var result = new HashMap<String, Set<String>>();
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setString(1, db.schema());
            statement.setArray(2, db.connection().createArrayOf("text", names.toArray()));
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    result.computeIfAbsent(rows.getString(1), ignored -> new HashSet<>()).add(rows.getString(2));
                }
            }
        }
        return result;
    }

    static Map<SymbolRef, CatalogTable> readCatalog(Database db, TransferPlan plan,
                                                           List<DbInheritance.Relation> relations, Settings settings,
                                                           CancellationToken token)
            throws SQLException {
        var result = new HashMap<SymbolRef, CatalogTable>();
        for (var relation : relations) {
            token.throwIfCancellationRequested();
            var object = relation.object();
            String name = relation.declaration().sqlName();
            var physicalColumns = readPhysicalColumns(db, name);
            var physical = physicalColumns.types();
            requireIdPrimaryKey(db, name);
            var used = bindRowIdentity(db, name, physical, settings);
            bindAdditionalColumns(db, name, physical, used, settings);
            boolean subtype = relation.base().isPresent();
            var domain = relation.oidDomain();
            if (!subtype && (domain.isPresent() || object.kind() != SymbolKind.ASSOCIATION
                    && settings.schemaOptions().contains(Ili2dbLayout.SchemaOption.TID_COLUMN))) {
                if (domain.isPresent()) {
                    requireIdentityColumn(db, name, physical, domain.orElseThrow());
                } else {
                    requireColumns(db, name, physical, Map.of(T_ILI_TID, Kind.TEXT));
                }
                used.add(T_ILI_TID);
            }
            if (relation.discriminator()) {
                requireColumns(db, name, physical, Map.of(T_TYPE, Kind.TEXT));
                requireDiscriminator(db, name);
                used.add(T_TYPE);
            }
            if (!subtype && object.kind() == SymbolKind.STRUCTURE) {
                requireColumns(db, name, physical, Map.of(T_SEQ, Kind.REFERENCE));
                used.add(T_SEQ);
            }
            result.put(object.symbol(), new CatalogTable(name, physical, physicalColumns.notNull(), used));
        }
        return result;
    }

    static void bindAdditionalColumns(Database db, String table, Map<String, String> physical, Set<String> used,
                                              Settings settings) {
        if (settings.schemaOptions().contains(Ili2dbLayout.SchemaOption.DATASET_COLUMN)) {
            requireColumns(db, table, physical, Map.of(T_DATASET_NAME, Kind.TEXT));
            used.add(T_DATASET_NAME);
        }
        if (settings.schemaOptions().contains(Ili2dbLayout.SchemaOption.STANDARD_COLUMNS)) {
            var columns = Map.of(T_LAST_CHANGE, Kind.DATETIME, T_CREATE_DATE, Kind.DATETIME, T_USER, Kind.TEXT);
            requireColumns(db, table, physical, columns);
            used.addAll(columns.keySet());
        }
    }

    static Set<String> bindRowIdentity(Database db, String table, Map<String, String> physical, Settings settings) {
        requireColumns(db, table, physical, Map.of(db.rowIdColumn(), Kind.REFERENCE));
        var used = new HashSet<>(Set.of(key(db, db.rowIdColumn())));
        if (settings.schemaOptions().contains(Ili2dbLayout.SchemaOption.BASKET_COLUMN)) {
            requireColumns(db, table, physical, Map.of(T_BASKET, Kind.REFERENCE));
            used.add(T_BASKET);
        }
        return used;
    }

    private static void requireIdentityColumn(Database db, String table, Map<String, String> physical, String domain)
            throws SQLException {
        if (Ili2dbLayout.UUID_OID.equals(domain)) {
            if (!(db.gpkg() ? "text" : "uuid").equals(physical.get(T_ILI_TID))) {
                throw new DbException("Expected UUID identity column " + table + "." + T_ILI_TID);
            }
        } else {
            requireColumns(db, table, physical, Map.of(T_ILI_TID, Kind.TEXT));
        }
        String sql = "SELECT setting FROM " + db.technicalTable(Ili2dbLayout.COLUMN_PROP)
                + " WHERE tablename = ? AND subtype IS NULL AND lower(columnname) = ? AND tag = ?";
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setString(1, table);
            statement.setString(2, T_ILI_TID);
            statement.setString(3, Ili2dbLayout.OID_DOMAIN_PROPERTY);
            try (var rows = statement.executeQuery()) {
                if (!rows.next() || !domain.equals(rows.getString(1)) || rows.next()) {
                    throw new DbException("Missing or inconsistent oidDomain for " + table + "." + T_ILI_TID);
                }
            }
        }
    }

    static void requireSecondaryOwner(Database db, String table, String parent, String path) throws SQLException {
        String query = "SELECT setting FROM " + db.technicalTable(Ili2dbLayout.COLUMN_PROP)
                + " WHERE tablename = ? AND subtype IS NULL AND lower(columnname) = ? AND tag = ?";
        try (var stmt = db.connection().prepareStatement(query)) {
            stmt.setString(1, table);
            stmt.setString(2, foldedName(db.rowIdColumn()));
            stmt.setString(3, PREFIX + "foreignKey");
            try (var rows = stmt.executeQuery()) {
                if (!rows.next() || !parent.equals(rows.getString(1)) || rows.next()) {
                    throw new DbException("Invalid secondary geometry owner for " + path);
                }
            }
        }
    }

    static void checkApplicationColumns(Database db, String table, Map<String, String> physical, Set<String> used)
            throws SQLException {
        if (physical.keySet().equals(used)) return;
        var extra = new HashSet<>(physical.keySet());
        extra.removeAll(used);
        for (String column : extra) {
            String folded = foldedName(column);
            String type = physical.get(column);
            if (Ili2dbLayout.TECHNICAL_COLUMNS.contains(folded)
                    || SUPPLEMENTARY_COLUMNS.contains(folded)
                    || folded.endsWith("_" + T_SEQ) || type.equals("geometry") || type.equals("geography")) {
                throw unexpectedColumn(table, column);
            }
        }

        // Read mappings for the physical table even when their model lies outside the transfer scope.
        String owner = db.gpkg() ? "lower(colowner)" : "colowner";
        String tableName = db.gpkg() ? "lower(tablename)" : "tablename";
        String sql = "SELECT sqlname FROM " + db.technicalTable(ATTRNAME) + " WHERE " + owner + " = ?"
                + " UNION ALL SELECT columnname FROM " + db.technicalTable(Ili2dbLayout.COLUMN_PROP)
                + " WHERE " + tableName + " = ?";
        if (db.gpkg()) {
            sql += " UNION ALL SELECT column_name FROM main.gpkg_geometry_columns WHERE lower(table_name) = ?";
        }
        try (var stmt = db.connection().prepareStatement(sql)) {
            stmt.setString(1, key(db, table));
            stmt.setString(2, key(db, table));
            if (db.gpkg()) stmt.setString(3, key(db, table));
            try (var rows = stmt.executeQuery()) {
                while (rows.next()) {
                    String column = rows.getString(1);
                    if (column != null && extra.contains(key(db, column))) throw unexpectedColumn(table, column);
                }
            }
        }
    }

    private static DbException unexpectedColumn(String table, String column) {
        return new DbException("Unexpected physical column " + table + "." + column + " in the ili2db mapping");
    }

    static Column bindGeometry(Database db, String table, Column column, Settings settings) throws SQLException {
        var stored = db.geometryStorage(table, column, settings.referenceEpsgHeader());
        String names = db.gpkg() ? "lower(tablename) = ? AND lower(columnname) = ?" : "tablename = ? AND columnname = ?";
        String sql = "SELECT tag, setting FROM " + db.technicalTable(Ili2dbLayout.COLUMN_PROP)
                + " WHERE " + names + " AND subtype IS NULL AND tag IN (?, ?)";
        var seen = new HashSet<String>();
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setString(1, key(db, table));
            statement.setString(2, key(db, column.name()));
            statement.setString(3, PREFIX + Ili2dbLayout.SRID_PROPERTY);
            statement.setString(4, PREFIX + Ili2dbLayout.GEOMETRY_TYPE_PROPERTY);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    String tag = rows.getString(1);
                    boolean srid = tag.equals(PREFIX + Ili2dbLayout.SRID_PROPERTY);
                    String property = "COLUMN_PROP." + tag.substring(PREFIX.length()) + " for " + table + "." + column.name();
                    String value = rows.getString(2);
                    boolean matches = srid ? Ili2dbLayout.parseEpsgCode(value, property) == column.epsgCode()
                            : column.geometryType().equals(value);
                    if (!seen.add(tag) || !matches) {
                        throw new DbException("Inconsistent " + property + ": expected one "
                                + (srid ? "EPSG:" + column.epsgCode() : column.geometryType()));
                    }
                }
            }
        }
        return stored;
    }

    static void requireGeometryColumn(Database db, String table, Map<String, String> physical, Column column) {
        String name = table + "." + column.name();
        String actual = physical.get(key(db, column.name()));
        if (actual == null) throw new DbException("Missing physical column " + name);
        String expected = db.gpkg() ? column.geometryType() : "geometry";
        if (!expected.equalsIgnoreCase(actual)) {
            throw new DbException("Unsupported SQL type for " + name + " (" + actual + "), expected " + expected);
        }
    }

    static void requireForeignKey(Database db, String owner, String column, String target, String path)
            throws SQLException {
        String fields = db.gpkg() ? "lower(tablename) = ? AND lower(columnname) = ?" : "tablename = ? AND columnname = ?";
        String sql = "SELECT setting FROM " + db.technicalTable(Ili2dbLayout.COLUMN_PROP) + " WHERE "
                + fields + " AND subtype IS NULL AND tag = ?";
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setString(1, key(db, owner));
            statement.setString(2, key(db, column));
            statement.setString(3, PREFIX + "foreignKey");
            try (var rows = statement.executeQuery()) {
                if (!rows.next() || !key(db, target).equals(key(db, required(rows, 1, "COLUMN_PROP.setting"))) || rows.next()) {
                    throw new DbException("Inconsistent COLUMN_PROP.foreignKey for " + path + " in " + owner + "." + column);
                }
            }
        }
    }

    static Column bindPosition(Database db, CatalogTable table, Column role) throws SQLException {
        var column = role.withPositionColumn(db.gpkg());
        String position = column.positionColumn().orElseThrow();
        String columnKey = key(db, position);
        requireColumns(db, table.name(), table.columns(), Map.of(position, Kind.REFERENCE));
        String type = table.columns().get(columnKey);
        var metadata = db.connection().getMetaData();
        String escape = metadata.getSearchStringEscape();
        try (var columns = metadata.getColumns(db.connection().getCatalog(), searchPattern(db.schema(), escape),
                searchPattern(table.name(), escape), searchPattern(position, escape))) {
            while (columns.next()) {
                if (!columnKey.equals(key(db, columns.getString("COLUMN_NAME")))) continue;
                boolean idType = db.gpkg() ? type.equals("integer") : type.equals("int8") || type.equals("bigint");
                if (idType && columns.getInt("NULLABLE") == DatabaseMetaData.columnNullable
                        && table.used().add(columnKey)) return column;
                break;
            }
        }
        throw new DbException("Expected distinct nullable ID column " + table.name() + "." + position
                + " for role position at " + role.slot().name().declared());
    }

    static Map<String, DbEnumeration> readEnumTables(Database db, Map<String, String> classNames, Set<String> usedNames,
                                       Map<String, String> definitions, DbEnumOptions.Lookup mode, CancellationToken token) throws SQLException {
        if (mode == DbEnumOptions.Lookup.SINGLE) {
            requireEnumTable(db, foldedName(Ili2dbLayout.ENUM), true);
        }
        var bindings = new HashMap<String, DbEnumeration>();
        var tables = new HashMap<String, String>();
        boolean ids = mode == DbEnumOptions.Lookup.WITH_ID;
        for (var entry : definitions.entrySet()) {
            token.throwIfCancellationRequested();
            String definition = entry.getKey();
            String root = entry.getValue();
            String table = tables.get(root);
            if (table == null) {
                table = classNames.remove(root);
                if (table == null || !usedNames.add(key(db, table)) || Ili2dbLayout.reservedTable(foldedName(table), db.gpkg())) {
                    throw new DbException("Missing or inconsistent enumeration CLASSNAME mapping for " + root);
                }
                requireEnumTable(db, table, ids);
                if (ids) {
                    requireColumns(db, table, physicalColumns(db, table), Map.of(db.rowIdColumn(), Kind.REFERENCE));
                    requireIdPrimaryKey(db, table);
                }
                tables.put(root, table);
            }
            if (ids) bindings.put(definition, readEnumerationIds(db, table, definition, token));
        }
        return Map.copyOf(bindings);
    }

    static DbEnumeration enumeration(Map<String, DbEnumeration> enumerations, String definition) {
        var encoding = enumerations.get(definition);
        if (encoding == null) throw new DbException("Missing enumeration lookup for " + definition);
        return encoding;
    }

    private static DbEnumeration readEnumerationIds(Database db, String table, String definition, CancellationToken token)
            throws SQLException {
        var numbers = new HashMap<String, Long>();
        var paths = new HashMap<Long, String>();
        var labels = new HashMap<String, String>();
        String sql = "SELECT " + db.rowId() + ", ilicode, dispname FROM " + db.table(table) + " WHERE thisclass = ?";
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setString(1, definition);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    token.throwIfCancellationRequested();
                    String path = required(rows, 2, "enumeration iliCode");
                    long id = rows.getLong(1);
                    if (rows.wasNull() || numbers.putIfAbsent(path, id) != null || paths.putIfAbsent(id, path) != null) {
                        throw new DbException("Ambiguous enumeration lookup for " + definition + " at " + path);
                    }
                    String label = rows.getString(3);
                    if (label != null && !label.isEmpty()) labels.put(path, label);
                }
            }
        }
        return new DbEnumeration(numbers, paths, labels);
    }

    private static void requireEnumTable(Database db, String table, boolean shared) throws SQLException {
        var physical = physicalColumns(db, table);
        requireColumns(db, table, physical, Map.of("ilicode", Kind.TEXT, "itfcode", Kind.INTEGER, "seq", Kind.INTEGER,
                "dispname", Kind.TEXT, "description", Kind.TEXT, "inactive", Kind.BOOLEAN));
        if (shared) requireColumns(db, table, physical, Map.of("thisclass", Kind.TEXT, "baseclass", Kind.TEXT));
    }

    static void checkSystemTables(Database db) throws SQLException {
        String baskets = foldedName(BASKET);
        var basketColumns = physicalColumns(db, baskets);
        requireColumns(db, baskets, basketColumns, Map.of(db.rowIdColumn(), Kind.REFERENCE));
        requireIdPrimaryKey(db, baskets);
        requireColumns(db, baskets, basketColumns, Map.of("dataset", Kind.REFERENCE, "topic", Kind.TEXT,
                T_ILI_TID, Kind.TEXT, "attachmentkey", Kind.TEXT, "domains", Kind.TEXT));
        String datasets = foldedName(DATASET);
        var datasetColumns = physicalColumns(db, datasets);
        requireColumns(db, datasets, datasetColumns, Map.of(db.rowIdColumn(), Kind.REFERENCE));
        requireIdPrimaryKey(db, datasets);
        requireColumns(db, datasets, datasetColumns, Map.of("datasetname", Kind.TEXT));
    }

    static void checkImportTables(Database db) throws SQLException {
        String run = foldedName(Ili2dbLayout.IMPORT_RUN);
        requireColumns(db, run, physicalColumns(db, run), Map.of(db.rowIdColumn(), Kind.REFERENCE,
                "dataset", Kind.REFERENCE, "importdate", Kind.DATETIME, "importuser", Kind.TEXT, "importfile", Kind.TEXT));
        requireIdPrimaryKey(db, run);
        String baskets = foldedName(Ili2dbLayout.IMPORT_BASKET);
        requireColumns(db, baskets, physicalColumns(db, baskets), Map.of(db.rowIdColumn(), Kind.REFERENCE,
                "importrun", Kind.REFERENCE, "basket", Kind.REFERENCE, "objectcount", Kind.INTEGER));
        requireIdPrimaryKey(db, baskets);
    }

    static Map<String, String> physicalColumns(Database db, String name) throws SQLException {
        return readPhysicalColumns(db, name).types();
    }

    static PhysicalColumns readPhysicalColumns(Database db, String name) throws SQLException {
        requirePhysicalTable(db, name);
        var metadata = db.connection().getMetaData();
        String catalog = db.connection().getCatalog();
        String escape = metadata.getSearchStringEscape();
        String pattern = searchPattern(name, escape);
        String schemaPattern = searchPattern(db.schema(), escape);
        var columns = new HashMap<String, String>();
        var notNull = new HashSet<String>();
        try (var rows = metadata.getColumns(catalog, schemaPattern, pattern, null)) {
            while (rows.next()) {
                String column = key(db, rows.getString("COLUMN_NAME"));
                columns.put(column, rows.getString("TYPE_NAME").toLowerCase(Locale.ROOT));
                if (rows.getInt("NULLABLE") == DatabaseMetaData.columnNoNulls && !rows.wasNull()) notNull.add(column);
            }
        }
        return new PhysicalColumns(columns, notNull);
    }

    static void requirePhysicalTable(Database db, String name) throws SQLException {
        var metadata = db.connection().getMetaData();
        String escape = metadata.getSearchStringEscape();
        try (var tables = metadata.getTables(db.connection().getCatalog(), searchPattern(db.schema(), escape),
                searchPattern(name, escape), new String[]{"TABLE"})) {
            if (!tables.next() || !key(db, name).equals(key(db, tables.getString("TABLE_NAME"))) || tables.next()) {
                throw new DbException("Missing or ambiguous physical table " + name);
            }
        }
    }

    static String searchPattern(String name, String escape) {
        return name.replace(escape, escape + escape).replace("_", escape + "_").replace("%", escape + "%");
    }

    private static void requireDiscriminator(Database db, String name) throws SQLException {
        var metadata = db.connection().getMetaData();
        String escape = metadata.getSearchStringEscape();
        try (var columns = metadata.getColumns(db.connection().getCatalog(), searchPattern(db.schema(), escape),
                searchPattern(name, escape), null)) {
            while (columns.next()) {
                if (!T_TYPE.equals(key(db, columns.getString("COLUMN_NAME")))) continue;
                if (columns.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls) break;
                return;
            }
        }
        throw new DbException("Expected non-null T_Type discriminator in " + name);
    }

    static void requireIdPrimaryKey(Database db, String table) throws SQLException {
        var metadata = db.connection().getMetaData();
        try (var keys = metadata.getPrimaryKeys(db.connection().getCatalog(), db.schema(), table)) {
            if (!keys.next() || !key(db, db.rowIdColumn()).equals(key(db, keys.getString("COLUMN_NAME"))) || keys.next()) {
                throw new DbException("Expected " + db.rowIdColumn() + " primary key in " + table);
            }
        }
    }

    static void requireColumns(Database db, String table, Map<String, String> physical,
                                       Map<String, Kind> expected) {
        expected.forEach((name, kind) -> {
            String type = physical.get(key(db, name));
            if (type == null) throw new DbException("Missing physical column " + table + "." + name);
            boolean supported = switch (kind) {
                case TEXT, OID_TEXT, CLASS_NAME, ATTRIBUTE_PATH, FORMATTED, ENUMERATION, REFERENCE_TEXT ->
                        type.equals("text") || type.equals("varchar");
                case BOOLEAN -> type.equals("boolean") || type.equals("bool");
                case INTEGER -> type.equals("integer") || type.equals("int4") || type.equals("int2")
                        || type.equals("smallint");
                case BINARY -> db.gpkg() ? type.equals("blob") : type.equals("bytea");
                case XML -> db.gpkg() ? type.equals("text") : type.equals("xml");
                case UUID -> db.gpkg() ? type.equals("text") || type.equals("varchar") : type.equals("uuid");
                case DATE -> type.equals("date");
                case TIME -> type.equals("time");
                case DATETIME -> db.gpkg() ? type.equals("datetime") : type.equals("timestamp") || type.equals("timestamp without time zone");
                case DECIMAL -> db.gpkg() ? type.equals("double") : type.equals("numeric") || type.equals("decimal");
                case BIGINT -> db.gpkg() ? type.equals("integer") : type.equals("int8") || type.equals("bigint");
                case REFERENCE -> type.equals("integer") || type.equals("int4") || type.equals("int8")
                        || type.equals("bigint") || type.equals("bigserial") || type.equals("serial");
                case POINT, POLYLINE, SURFACE, MULTIPOINT, MULTICURVE, MULTISURFACE ->
                        db.gpkg() ? type.equalsIgnoreCase(kind.geometryType()) : type.equals("geometry");
            };
            if (!supported) throw new DbException("Unsupported SQL type for " + table + "." + name + " (" + type + ")");
        });
    }

    static void requireMetadataColumns(Database db, String table, String... names) throws SQLException {
        var physical = physicalColumns(db, table);
        for (String name : names) requireColumns(db, table, physical, Map.of(name, Kind.TEXT));
    }

    static String key(Database db, String name) {
        return db.gpkg() ? name.toLowerCase(Locale.ROOT) : name;
    }

    static String required(ResultSet rows, int index, String field) throws SQLException {
        String value = rows.getString(index);
        if (value == null || value.isBlank() || value.indexOf('\0') >= 0) {
            throw new DbException("Missing or invalid " + field);
        }
        return value;
    }
}
