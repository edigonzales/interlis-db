package guru.interlis.db;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.SymbolKind;
import guru.interlis.transfer.AttributeSlot;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static guru.interlis.db.Database.quote;
import static guru.interlis.db.Ili2dbLayout.ATTRNAME;
import static guru.interlis.db.Ili2dbLayout.ATTRNAME_KEY;
import static guru.interlis.db.Ili2dbLayout.BASKET;
import static guru.interlis.db.Ili2dbLayout.BASKET_COLUMN;
import static guru.interlis.db.Ili2dbLayout.CLASSNAME;
import static guru.interlis.db.Ili2dbLayout.COLUMN_PROP;
import static guru.interlis.db.Ili2dbLayout.DATASET;
import static guru.interlis.db.Ili2dbLayout.DATASET_KEY;
import static guru.interlis.db.Ili2dbLayout.DATASET_NAME_COLUMN;
import static guru.interlis.db.Ili2dbLayout.EMBEDDED;
import static guru.interlis.db.Ili2dbLayout.IMPORT_BASKET;
import static guru.interlis.db.Ili2dbLayout.IMPORT_RUN;
import static guru.interlis.db.Ili2dbLayout.INHERITANCE;
import static guru.interlis.db.Ili2dbLayout.INHERITANCE_TAG;
import static guru.interlis.db.Ili2dbLayout.META_ATTRS;
import static guru.interlis.db.Ili2dbLayout.MODEL;
import static guru.interlis.db.Ili2dbLayout.MODEL_KEY;
import static guru.interlis.db.Ili2dbLayout.PREFIX;
import static guru.interlis.db.Ili2dbLayout.SEQ_COLUMN;
import static guru.interlis.db.Ili2dbLayout.SETTINGS;
import static guru.interlis.db.Ili2dbLayout.TABLE_PROP;
import static guru.interlis.db.Ili2dbLayout.TID_COLUMN;
import static guru.interlis.db.Ili2dbLayout.TRAFO;
import static guru.interlis.db.Ili2dbLayout.TYPE_COLUMN;

/** DDL and parameterized ili2db metadata for the 5.5.2 profile. */
final class SchemaSql {

    private SchemaSql() { }

    static void apply(Connection connection, SchemaPlan plan, SchemaDialect dialect, boolean newSchema,
                              boolean createGeometryIndexes, CancellationToken token) throws SQLException {
        try (var statement = connection.createStatement()) {
            for (String sql : ddl(plan, dialect, newSchema, createGeometryIndexes)) {
                token.throwIfCancellationRequested();
                statement.execute(sql);
            }
        }
        token.throwIfCancellationRequested();
        writeMetadata(connection, plan, dialect, newSchema, createGeometryIndexes, token);
        writeEnumLookups(connection, plan, dialect, newSchema, token);
        writeMetaInformation(connection, plan, dialect, newSchema, token);
        if (plan.names().naming().nls()) writeLabels(connection, plan, dialect, newSchema, token);
    }

    static List<String> ddl(SchemaPlan plan, SchemaDialect dialect, boolean newSchema, boolean createGeometryIndexes) {
        var commands = new ArrayList<String>();
        String rowId = plan.names().rowId();
        boolean createForeignKeys = dialect.foreignKeys() != SchemaDialect.ForeignKeys.METADATA_ONLY
                && plan.schemaOptions().contains(Ili2dbLayout.SchemaOption.FOREIGN_KEY);
        boolean createForeignKeyIndexes = plan.schemaOptions().contains(Ili2dbLayout.SchemaOption.FOREIGN_KEY_INDEX);
        boolean createDatasetColumn = plan.schemaOptions().contains(Ili2dbLayout.SchemaOption.DATASET_COLUMN);
        boolean createBasketColumn = plan.mapping().hasBasketColumn();
        String basketColumn = BASKET_COLUMN + " " + dialect.idType() + " NOT NULL";
        String datasetColumn = createDatasetColumn ? DATASET_NAME_COLUMN + " " + dialect.text(200) + " NOT NULL" : "";
        var auditColumns = plan.schemaOptions().contains(Ili2dbLayout.SchemaOption.STANDARD_COLUMNS)
                ? dialect.auditColumns() : List.<String>of();
        var keys = createForeignKeys || createForeignKeyIndexes ? plan.foreignKeys(newSchema) : List.<SchemaPlan.ForeignKey>of();
        Map<String, List<SchemaPlan.ForeignKey>> inlineKeys = createForeignKeys && dialect.foreignKeys() == SchemaDialect.ForeignKeys.INLINE
                ? keys.stream().collect(Collectors.groupingBy(SchemaPlan.ForeignKey::table)) : Map.of();
        if (newSchema) dialect.addAllocator(commands);
        for (var lookup : plan.enumLookups()) {
            if (lookup.create()) commands.add(enumTable(lookup, dialect, rowId));
        }
        var uniqueIndexes = new ArrayList<String>();
        for (var table : plan.addedTables()) {
            var columns = new ArrayList<String>();
            var owners = plan.ownerPositions(table);
            addOwners(columns, owners, -1, dialect);
            columns.add(dialect.primaryId(rowId) + (table.subtype() ? "" : dialect.sequenceDefault()));
            if (createBasketColumn) columns.add(basketColumn);
            if (createDatasetColumn) columns.add(datasetColumn);
            if (table.hasDiscriminator()) {
                String constraint = "";
                if (!dialect.deferredColumnChecks() && plan.schemaOptions().contains(Ili2dbLayout.SchemaOption.TYPE_CONSTRAINT)) {
                    var types = plan.discriminatorTypes(table);
                    if (!types.isEmpty()) {
                        constraint = " CONSTRAINT " + quote(typeCheckName(table.name())) + " " + typeCheck(types);
                    }
                }
                columns.add(TYPE_COLUMN + " " + dialect.text(plan.names().naming().length()) + " NOT NULL" + constraint);
            }
            if (table.hasTidColumn()) {
                columns.add(TID_COLUMN + " " + dialect.tidType(table.uuidIdentity()));
            }
            if (table.hasSequenceColumn()) {
                columns.add(SEQ_COLUMN + " " + dialect.idType());
            }
            var required = plan.requiredColumns().getOrDefault(table.name(), Set.of());
            for (int i = 0; i < table.columns().size(); i++) {
                addOwners(columns, owners, i, dialect);
                var column = table.columns().get(i);
                addColumnDefinitions(columns, column, dialect, required, plan.schemaOptions());
                column.positionColumn().ifPresent(position -> columns.add(quote(position) + " " + dialect.idType()));
            }
            columns.addAll(auditColumns);
            addOwners(columns, owners, table.columns().size(), dialect);
            if (createForeignKeys) {
                for (String owner : plan.linkOwnerColumns(table)) columns.add("UNIQUE (" + quote(owner) + ")");
            }
            for (var key : plan.uniqueKeys().getOrDefault(table.name(), List.of())) {
                dialect.addUniqueKey(table, key, columns, uniqueIndexes);
            }
            if (!dialect.deferredColumnChecks()) {
                addColumnChecks(columns, plan.columnChecks().get(table.name()), plan.mapping().mandatorySqlChecks());
            }
            commands.add(dialect.create(table.name(), String.join(", ", columns), inlineKeys.getOrDefault(table.name(), List.of())));
            for (var geometry : table.secondaryGeometries()) {
                var column = geometry.column();
                var requiredGeometry = plan.requiredColumns().getOrDefault(geometry.table(), Set.of());
                commands.add(dialect.create(geometry.table(), dialect.primaryId(rowId)
                        + (createBasketColumn ? ", " + basketColumn : "") + ", "
                        + (createDatasetColumn ? datasetColumn + ", " : "")
                        + quote(column.name()) + " " + dialect.columnType(column, 0)
                        + (requiredGeometry.contains(column.name()) ? " NOT NULL" : "")
                        + (auditColumns.isEmpty() ? "" : ", " + String.join(", ", auditColumns)),
                        inlineKeys.getOrDefault(geometry.table(), List.of())));
            }
            for (var collection : table.directCollections()) {
                var collectionColumns = new ArrayList<String>();
                collectionColumns.add(dialect.primaryId(rowId) + dialect.sequenceDefault());
                if (createBasketColumn) collectionColumns.add(basketColumn);
                if (createDatasetColumn) collectionColumns.add(datasetColumn);
                collectionColumns.add(SEQ_COLUMN + " " + dialect.idType());
                collectionColumns.add(quote(collection.ownerColumn()) + " " + dialect.idType() + " NOT NULL");
                for (var column : dialect.collectionColumns(collection, plan.mapping().profile())) {
                    addColumnDefinitions(collectionColumns, column, dialect,
                            plan.requiredColumns().getOrDefault(collection.table(), Set.of()), plan.schemaOptions());
                }
                collectionColumns.addAll(auditColumns);
                if (!dialect.deferredColumnChecks()) {
                    addColumnChecks(collectionColumns, plan.columnChecks().get(collection.table()), plan.mapping().mandatorySqlChecks());
                }
                commands.add(dialect.create(collection.table(), String.join(", ", collectionColumns),
                        inlineKeys.getOrDefault(collection.table(), List.of())));
            }
        }
        commands.addAll(uniqueIndexes);
        if (createGeometryIndexes) dialect.addSpatialIndexes(commands, plan);
        if (newSchema) commands.addAll(metadataDdl(dialect, rowId, inlineKeys.getOrDefault(BASKET, List.of())));
        if (newSchema && plan.schemaOptions().contains(Ili2dbLayout.SchemaOption.IMPORT_TABS)) {
            commands.add(dialect.create(IMPORT_RUN, dialect.primaryId(rowId) + ", dataset " + dialect.idType()
                    + " NOT NULL, importDate " + dialect.timestamp() + " NOT NULL, importUser " + dialect.text(40)
                    + " NOT NULL, importFile " + dialect.text(200)));
            commands.add(dialect.create(IMPORT_BASKET, dialect.primaryId(rowId) + ", importrun " + dialect.idType()
                    + " NOT NULL, basket " + dialect.idType() + " NOT NULL, objectCount INTEGER",
                    inlineKeys.getOrDefault(IMPORT_BASKET, List.of())));
            if (createForeignKeyIndexes) {
                commands.add(dialect.index(IMPORT_RUN, "dataset"));
                commands.add(dialect.index(IMPORT_BASKET, "basket"));
            }
        }
        if (newSchema && plan.names().naming().nls()) {
            commands.add(dialect.create(Ili2dbLayout.NLS, "ilielement " + dialect.text(255) + " NOT NULL, lang "
                    + dialect.text(20) + ", uivariant " + dialect.text(30) + ", label " + dialect.text(70)
                    + ", mnemonic " + dialect.text(20) + ", tooltip " + dialect.text(200) + ", descr TEXT, symbol "
                    + dialect.binaryType()));
        }
        if (newSchema && plan.schemaOptions().contains(Ili2dbLayout.SchemaOption.META_INFO)) {
            commands.add(dialect.create(META_ATTRS, "ilielement " + dialect.text(255) + " NOT NULL, attr_name "
                    + dialect.text(1024) + " NOT NULL, attr_value " + dialect.text(8000) + " NOT NULL"));
        }
        if (createForeignKeys && dialect.foreignKeys() == SchemaDialect.ForeignKeys.ALTER_TABLE) {
            for (var key : keys) commands.add("ALTER TABLE " + dialect.table(key.table()) + " ADD " + dialect.foreignKey(key));
        }
        if (createForeignKeyIndexes) {
            dialect.addLookupIndexes(commands, plan, newSchema);
            for (var key : keys) if (key.index()) commands.add(dialect.index(key.table(), key.column()));
            for (var table : plan.addedTables()) {
                for (var column : table.columns()) {
                    if (column.kind() == DbMapping.Kind.REFERENCE_TEXT && plan.mapping().singleCollection(column) != null) {
                        commands.add(dialect.index(table.name(), column.name()));
                    }
                }
                for (var collection : table.directCollections()) {
                    if (collection.element().kind() == DbMapping.Kind.REFERENCE_TEXT) {
                        commands.add(dialect.index(collection.table(), collection.element().name()));
                    }
                }
            }
        }
        if (createDatasetColumn) {
            for (String table : plan.addedStorageTables()) commands.add(dialect.index(table, DATASET_NAME_COLUMN));
        }
        return List.copyOf(commands);
    }

    private static void addOwners(List<String> columns, Map<Integer, List<String>> owners, int position, SchemaDialect dialect) {
        for (var name : owners.getOrDefault(position, List.of())) columns.add(quote(name) + " " + dialect.idType());
    }

    private static List<String> metadataDdl(SchemaDialect d, String rowId, List<SchemaPlan.ForeignKey> basketKeys) {
        String t200 = d.text(200);
        String t255 = d.text(255);
        String t1024 = d.text(1024);
        String t8000 = d.text(8000);
        var ddl = new ArrayList<>(List.of(
                d.create(BASKET, d.primaryId(rowId) + ", dataset " + d.idType() + ", topic " + t200
                        + " NOT NULL, " + TID_COLUMN + " " + t200 + ", attachmentKey " + t200 + " NOT NULL, domains " + t1024,
                        basketKeys),
                d.create(DATASET, d.primaryId(rowId) + ", datasetName " + t200
                        + d.uniqueConstraint(DATASET_KEY, "datasetName")),
                d.create(INHERITANCE, "thisClass " + t1024 + d.primary() + ", baseClass " + t1024),
                d.create(SETTINGS, "tag " + d.text(60) + d.primary() + ", setting " + t8000),
                d.create(TRAFO, "iliname " + t1024 + " NOT NULL, tag " + t1024
                        + " NOT NULL, setting " + t1024 + " NOT NULL"),
                d.create(MODEL, "filename " + d.text(250) + " NOT NULL, iliversion " + d.text(3)
                        + " NOT NULL, modelName TEXT NOT NULL, content TEXT NOT NULL, importDate " + d.timestamp()
                        + " NOT NULL" + d.uniqueConstraint(MODEL_KEY, "modelName, iliversion")
                        + d.compositePrimary(d.modelKeyColumns())),
                d.create(CLASSNAME, "IliName " + t1024 + d.primary() + ", SqlName " + t1024 + " NOT NULL"),
                d.create(ATTRNAME, "IliName " + t1024 + " NOT NULL, SqlName " + t1024 + " NOT NULL, ColOwner " + t1024
                        + " NOT NULL, Target " + t1024 + d.uniqueConstraint(ATTRNAME_KEY, "ColOwner, SqlName")
                        + d.compositePrimary("ColOwner, SqlName")),
                d.create(COLUMN_PROP, "tablename " + t255 + " NOT NULL, subtype " + t255 + ", columnname " + t255
                        + " NOT NULL, tag " + t1024 + " NOT NULL, setting " + t8000 + " NOT NULL"),
                d.create(TABLE_PROP, "tablename " + t255 + " NOT NULL, tag " + t1024 + " NOT NULL, setting "
                        + t8000 + " NOT NULL")
        ));
        d.addMetadata(ddl);
        return ddl;
    }

    private static void writeLabels(Connection connection, SchemaPlan plan, SchemaDialect dialect, boolean newSchema,
                                    CancellationToken token) throws SQLException {
        String table = dialect.table(Ili2dbLayout.NLS);
        // 5.5.2 leaves mnemonic, tooltip and symbol null on creation. Preserve edited rows on extension.
        String query = "INSERT INTO " + table + " (ilielement, lang, uivariant, label, descr) "
                + (newSchema ? "VALUES (?, ?, 'ili', ?, ?)" : "SELECT ?, ?, 'ili', ?, ? WHERE NOT EXISTS (SELECT 1 FROM "
                + table + " WHERE ilielement = ? AND COALESCE(lang, '') = ? AND uivariant = 'ili')");
        try (var statement = connection.prepareStatement(query)) {
            for (var row : plan.labels()) {
                token.throwIfCancellationRequested();
                statement.setString(1, row.element());
                statement.setString(2, row.language());
                statement.setString(3, row.label());
                statement.setString(4, row.description());
                if (!newSchema) {
                    statement.setString(5, row.element());
                    statement.setString(6, row.language() == null ? "" : row.language());
                }
                statement.executeUpdate();
            }
        }
    }

    private static void writeMetaInformation(Connection connection, SchemaPlan plan, SchemaDialect dialect, boolean newSchema,
                                             CancellationToken token) throws SQLException {
        if (plan.metaInformation().isEmpty()) return;
        String table = dialect.table(META_ATTRS);
        String query = "INSERT INTO " + table + " (ilielement, attr_name, attr_value) " + (newSchema ? "VALUES (?, ?, ?)"
                : "SELECT ?, ?, ? WHERE NOT EXISTS (SELECT 1 FROM " + table + " WHERE ilielement = ? AND attr_name = ?)");
        try (var statement = connection.prepareStatement(query)) {
            for (var entry : plan.metaInformation()) {
                token.throwIfCancellationRequested();
                statement.setString(1, entry.element());
                statement.setString(2, entry.key());
                statement.setString(3, entry.value());
                if (!newSchema) {
                    statement.setString(4, entry.element());
                    statement.setString(5, entry.key());
                }
                statement.executeUpdate();
            }
        }
    }

    private static void writeMetadata(Connection connection, SchemaPlan plan, SchemaDialect d, boolean newSchema,
                                      boolean createGeometryIndexes, CancellationToken token)
            throws SQLException {
        try (var models = insert(connection, d, MODEL, "filename, iliversion, modelName, content, importDate", 5)) {
            var imported = Timestamp.from(Instant.now());
            for (var model : plan.modelFiles()) {
                token.throwIfCancellationRequested();
                models.setString(1, model.filename());
                models.setString(2, model.version().literal());
                models.setString(3, model.modelNames());
                models.setString(4, model.content());
                models.setTimestamp(5, imported);
                models.executeUpdate();
            }
        }
        try (var settings = insert(connection, d, SETTINGS, "tag, setting", 2);
             var classes = insert(connection, d, CLASSNAME, "IliName, SqlName", 2);
             var attributes = insert(connection, d, ATTRNAME, "IliName, SqlName, ColOwner, Target", 4);
             var inheritance = insert(connection, d, INHERITANCE, "thisClass, baseClass", 2);
             var transformations = insert(connection, d, TRAFO, "iliname, tag, setting", 3);
             var tableProps = insert(connection, d, TABLE_PROP, "tablename, tag, setting", 3);
             var colProps = insert(connection, d, COLUMN_PROP, "tablename, subtype, columnname, tag, setting", 5)) {
            if (newSchema) {
                var profile = LayoutSettingsCodec.forPlan(plan, createGeometryIndexes);
                for (var entry : LayoutSettingsCodec.encode(profile, d.format).entrySet()) {
                    row(settings, entry.getKey(), entry.getValue());
                }
            }
            for (var entry : plan.reservedStructures().entrySet()) {
                row(classes, entry.getKey(), entry.getValue());
            }
            for (var view : plan.viewNames().entrySet()) {
                row(classes, view.getKey(), view.getValue());
                row(transformations, view.getKey(), INHERITANCE_TAG, DbInheritance.Strategy.NEW_CLASS.value);
            }
            for (var declaration : plan.addedVirtualClasses()) {
                token.throwIfCancellationRequested();
                String name = declaration.object().name().declared().toString();
                row(classes, name, declaration.sqlName());
                row(inheritance, name, baseClass(plan, declaration.object()));
                row(transformations, name, INHERITANCE_TAG, declaration.strategy().value);
            }
            for (var lookup : plan.enumLookups()) {
                token.throwIfCancellationRequested();
                if (lookup.create() && lookup.mappedName().isPresent()) {
                    row(classes, lookup.mappedName().orElseThrow(), lookup.table());
                    row(tableProps, lookup.table(), PREFIX + "tableKind", "ENUM");
                }
            }
            var transformedAttributes = new HashSet<String>();
            for (var table : plan.addedTables()) {
                token.throwIfCancellationRequested();
                String name = table.object().name().declared().toString();
                row(classes, name, table.name());
                var base = table.baseTable().map(plan.mapping()::table);
                row(inheritance, name, baseClass(plan, table.object()));
                row(transformations, name, INHERITANCE_TAG, plan.mapping().inheritance().strategy(table.object().symbol()).value);
                if (base.isPresent()) {
                    row(colProps, table.name(), null, plan.names().rowId(), PREFIX + "foreignKey",
                            base.orElseThrow().name());
                } else if (table.object().kind() != SymbolKind.VIEW) {
                    row(tableProps, table.name(), PREFIX + "tableKind", plan.tableKind(table));
                }
                if (table.hasDiscriminator()) {
                    String types = plan.discriminatorTypes(table).stream().map(type -> "\"" + type + "\"")
                            .collect(Collectors.joining(",", "[", "]"));
                    row(colProps, table.name(), null, TYPE_COLUMN, PREFIX + "types", types);
                }
                String displayName = plan.displayName(table);
                if (displayName != null) row(tableProps, table.name(), PREFIX + "dispName", displayName);
                for (var column : table.columns()) {
                    token.throwIfCancellationRequested();
                    String target = attributeTarget(plan.mapping(), column);
                    String path = Ili2dbLayout.geometryAttribute(column.slot().name().declared().toString(), column.epsgCode(), plan.multiSrs());
                    if (column.expandedStructure().isPresent()) {
                        writeExpandedAttributes(attributes, plan.mapping(), table.name(), column.expandedStructure().orElseThrow());
                    } else {
                        row(attributes, path, column.name(), table.name(), target);
                    }
                    writeAttributeTransformation(transformations, transformedAttributes, column);
                }
                for (var check : plan.columnChecks().get(table.name()).mandatoryReferences()) {
                    if (check.column().slot() instanceof AttributeSlot attribute) {
                        row(attributes, attribute.name().declared().toString(), check.name(), table.name(), null);
                    }
                }
                for (var secondary : table.secondaryGeometries()) {
                    var column = secondary.column();
                    String path = column.slot().name().declared().toString();
                    String attribute = Ili2dbLayout.geometryAttribute(path, column.epsgCode(), plan.multiSrs());
                    row(classes, Ili2dbLayout.secondaryClass(attribute, name), secondary.table());
                    row(transformations, Ili2dbLayout.secondaryTransformation(path, name, column.epsgCode()),
                            Ili2dbLayout.SECONDARY_TABLE_TAG, secondary.table());
                    row(attributes, attribute, column.name(), secondary.table(), null);
                    writeAttributeTransformation(transformations, transformedAttributes, column);
                }
                for (var collection : table.directCollections()) {
                    var element = collection.element();
                    var field = (AttributeSlot) element.slot();
                    String path = field.name().declared().toString();
                    row(classes, Ili2dbLayout.secondaryClass(path, name), collection.table());
                    row(transformations, DbMapping.directCollectionTransformation(field, table.object()),
                            Ili2dbLayout.SECONDARY_TABLE_TAG, collection.table());
                    row(attributes, path, collection.ownerColumn(), collection.table(), table.name());
                    for (var column : collection.columns()) {
                        String target = attributeTarget(plan.mapping(), column);
                        row(attributes, path, column.name(), collection.table(), target);
                    }
                }
            }
            for (var composition : plan.addedCompositionColumns()) {
                token.throwIfCancellationRequested();
                String parent = plan.mapping().table(composition.composition().parent()).name();
                String child = plan.mapping().table(composition.childRoot()).name();
                row(attributes, composition.composition().slot().name().declared().toString(), composition.ownerColumn(), child, parent);
            }
            for (var association : plan.addedAssociations()) {
                token.throwIfCancellationRequested();
                String name = association.object().name().declared().toString();
                row(classes, name, association.name());
                row(inheritance, name, null);
                row(transformations, name, INHERITANCE_TAG, EMBEDDED);
            }
            for (var property : plan.columnProperties()) {
                token.throwIfCancellationRequested();
                row(colProps, property.table(), property.subtype(), property.column(), property.key(), property.value());
            }
        }
    }

    private static String attributeTarget(DbMapping mapping, DbMapping.Column column) {
        if (column.kind() == DbMapping.Kind.REFERENCE_TEXT) {
            return mapping.inheritance().declaredName(column.target().orElseThrow());
        }
        return column.target().map(unused -> column.targetRelation()).or(() -> column.array().flatMap(DbArray::target))
                .map(relation -> mapping.table(relation).name()).orElse(null);
    }

    private static String enumTable(DbEnumLookup lookup, SchemaDialect dialect, String rowId) {
        String code = "iliCode " + dialect.text(1024) + " NOT NULL";
        String sequence = "seq INTEGER, inactive " + dialect.booleanType() + " NOT NULL";
        String label = ", dispName " + dialect.text(250) + " NOT NULL, description TEXT";
        String definition = "thisClass " + dialect.text(1024) + " NOT NULL, baseClass " + dialect.text(1024);
        String columns = switch (dialect.enumOptions().lookup()) {
            case SINGLE -> definition + ", " + sequence + ", " + code + ", itfCode INTEGER NOT NULL";
            case PER_DEFINITION -> "itfCode INTEGER" + dialect.primary() + ", " + code + ", " + sequence;
            case WITH_ID -> dialect.primaryId(rowId) + dialect.sequenceDefault() + ", " + definition
                    + ", itfCode INTEGER NOT NULL, " + code + ", " + sequence;
            case NONE -> throw new IllegalStateException("No enumeration lookup table was planned");
        };
        return dialect.create(lookup.table(), columns + label);
    }

    private static void writeEnumLookups(Connection connection, SchemaPlan plan, SchemaDialect dialect, boolean newSchema,
                                         CancellationToken token) throws SQLException {
        for (var lookup : plan.enumLookups()) {
            boolean shared = plan.enumOptions().lookup() != DbEnumOptions.Lookup.PER_DEFINITION;
            if (!lookup.create() && !shared) continue;
            String table = dialect.table(lookup.table());
            boolean add = shared && !newSchema && !lookup.create();
            String id = plan.enumOptions().lookup() == DbEnumOptions.Lookup.WITH_ID ? dialect.enumIdExpression() : "";
            String column = id.isEmpty() ? "" : quote(plan.names().rowId()) + ", ";
            String value = id.isEmpty() ? "" : id + ", ";
            String sql = "INSERT INTO " + table + " (" + column + "iliCode, itfCode, seq, dispName, description, inactive"
                    + (shared ? ", thisClass, baseClass)" : ")")
                    + (add ? " SELECT " + value + "?, ?, ?, ?, ?, ?, ?, ? WHERE NOT EXISTS (SELECT 1 FROM " + table
                            + " WHERE thisClass = ? AND iliCode = ?)"
                            : shared ? " VALUES (" + value + "?, ?, ?, ?, ?, ?, ?, ?)" : " VALUES (?, ?, ?, ?, ?, ?)");
            try (var statement = connection.prepareStatement(sql)) {
                for (var row : lookup.rows()) {
                    token.throwIfCancellationRequested();
                    statement.setString(1, row.path());
                    statement.setInt(2, row.itfCode());
                    statement.setObject(3, row.sequence(), java.sql.Types.INTEGER);
                    statement.setString(4, row.label());
                    statement.setString(5, row.documentation());
                    statement.setBoolean(6, false);
                    if (shared) {
                        statement.setString(7, row.definition());
                        statement.setString(8, row.base());
                    }
                    if (add) {
                        statement.setString(9, row.definition());
                        statement.setString(10, row.path());
                    }
                    statement.addBatch();
                }
                statement.executeBatch();
            } catch (SQLException failure) {
                throw new DbException("Cannot write enumeration lookup rows for " + lookup.table(), failure);
            }
        }
    }

    private static void addColumnDefinitions(List<String> columns, DbMapping.Column column, SchemaDialect dialect,
                                             Set<String> required, Set<Ili2dbLayout.SchemaOption> options) {
        if (column.expandedStructure().isPresent()) {
            for (var group : column.expandedStructure().orElseThrow().groups()) {
                group.typeColumn().ifPresent(marker -> columns.add(quote(marker) + " " + dialect.text(60)));
                for (var field : group.fields()) addColumnDefinitions(columns, field, dialect, required, options);
            }
        } else {
            var names = column.physicalNames();
            for (int i = 0; i < names.size(); i++) {
                String name = names.get(i);
                String type = i == 0 && column.scalarText(options) ? "TEXT" : dialect.columnType(column, i);
                columns.add(quote(name) + " " + type + (required.contains(name) ? " NOT NULL" : ""));
            }
        }
    }

    private static void writeExpandedAttributes(PreparedStatement statement, DbMapping mapping, String table, DbExpandedStructure expansion)
            throws SQLException {
        for (var group : expansion.groups()) {
            if (group.typeColumn().isPresent()) {
                row(statement, group.path() + "._type", group.typeColumn().orElseThrow(), table, null);
            }
            for (var field : group.fields()) {
                if (field.expandedStructure().isPresent()) {
                    writeExpandedAttributes(statement, mapping, table, field.expandedStructure().orElseThrow());
                } else {
                    String path = expansion.direct() ? group.path() : group.path() + "." + field.slot().name().declared().last();
                    row(statement, path, field.name(), table, attributeTarget(mapping, field));
                }
            }
        }
    }

    private static void writeAttributeTransformation(PreparedStatement statement, Set<String> used,
                                                      DbMapping.Column column) throws SQLException {
        var transformation = column.transformation();
        String path = column.slot().name().declared().toString();
        if (transformation != null && used.add(path)) row(statement, path, transformation.tag, transformation.setting);
    }

    private static String baseClass(SchemaPlan plan, guru.interlis.transfer.ObjectDescriptor type) {
        return type.baseType().flatMap(plan.mapping().plan()::object)
                .map(value -> value.name().declared().toString()).orElse(null);
    }

    private static void addColumnChecks(List<String> definitions, SchemaPlan.ColumnChecks checks, boolean mandatoryChecks) {
        for (var check : checks.numbers()) {
            definitions.add("CHECK (" + quote(check.column()) + " BETWEEN " + check.minimum() + " AND " + check.maximum() + ")");
        }
        for (var check : checks.texts()) {
            String field = quote(check.column());
            // Match ili2pg's literals under PostgreSQL's standard_conforming_strings default.
            String normalized = check.normalized() ? "position('\\n' IN " + field + ") = 0 AND position('\\r' IN "
                    + field + ") = 0 AND position('\\t' IN " + field + ") = 0 AND " : "";
            definitions.add("CHECK (" + normalized + "length(trim(" + field + ")) >= 1)");
        }
        for (var check : checks.times()) {
            definitions.add("CHECK (" + quote(check.column()) + " BETWEEN "
                    + check.sqlType() + " " + literal(check.minimum()) + " AND "
                    + check.sqlType() + " " + literal(check.maximum()) + ")");
        }
        if (mandatoryChecks) {
            for (var check : checks.mandatoryReferences()) {
                definitions.add("CONSTRAINT " + quote("ili_" + check.name()) + " CHECK ("
                        + check.discriminator().map(type -> TYPE_COLUMN + " <> " + literal(type) + " OR ").orElse("")
                        + check.columns().stream().map(c -> quote(c) + " IS NOT NULL").collect(Collectors.joining(" OR ")) + ")");
            }
        }
    }

    private static String typeCheckName(String table) {
        return table.substring(0, Math.min(50, table.length())) + "_t_type_check";
    }

    private static String typeCheck(List<String> types) {
        return "CHECK (" + TYPE_COLUMN + " IN (" + types.stream().map(SchemaSql::literal).collect(Collectors.joining(", ")) + "))";
    }

    static String literal(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    private static PreparedStatement insert(Connection connection, SchemaDialect dialect, String table, String columns,
                                            int parameters) throws SQLException {
        String values = "?, ".repeat(parameters - 1) + "?";
        return connection.prepareStatement("INSERT INTO " + dialect.table(table) + " (" + columns + ") VALUES (" + values + ")");
    }

    private static void row(PreparedStatement statement, String... values) throws SQLException {
        for (int index = 0; index < values.length; index++) {
            statement.setString(index + 1, values[index]);
        }
        statement.executeUpdate();
    }
}
