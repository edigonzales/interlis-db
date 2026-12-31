package guru.interlis.db;

import guru.interlis.db.DbMapping.DirectCollection;
import guru.interlis.db.DbMapping.Table;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TopicDescriptor;
import guru.interlis.transfer.TransferEvent.DomainBinding;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static guru.interlis.db.Ili2dbLayout.ATTRNAME;
import static guru.interlis.db.Ili2dbLayout.BASKET;
import static guru.interlis.db.Ili2dbLayout.COLUMN_PROP;
import static guru.interlis.db.Ili2dbLayout.DATASET;
import static guru.interlis.db.Ili2dbLayout.PREFIX;
import static guru.interlis.db.Ili2dbLayout.T_BASKET;
import static guru.interlis.db.Ili2dbLayout.T_ILI_TID;
import static guru.interlis.db.Ili2dbLayout.T_TYPE;
import static guru.interlis.db.Ili2dbLayout.TRAFO;

/** Operations on rows of existing datasets. All writes belong to the caller's transaction. */
final class DbDatasetWrite {
    private DbDatasetWrite() { }

    static void lock(Database db, DbMapping mapping) throws SQLException {
        db.lock(() -> lockTargets(db, mapping));
    }

    private static Set<String> lockTargets(Database db, DbMapping mapping) throws SQLException {
        var tables = new HashSet<String>();
        tables.add(db.technicalTable(DATASET));
        tables.add(db.technicalTable(BASKET));
        for (var table : mapping.storageTables()) tables.add(db.table(table));
        for (var reference : incomingReferences(db, mapping)) tables.add(db.table(reference.source()));
        return tables;
    }

    static OptionalLong findBasket(Database db, DbMapping mapping, long dataset, TopicDescriptor topic,
                                   String bid, List<DomainBinding> bindings) throws SQLException {
        String baskets = db.technicalTable(BASKET);
        String sql = "SELECT " + db.rowId() + ", dataset, topic, domains FROM " + baskets + " WHERE " + T_ILI_TID + " = ?";
        String topicName = topic.name().declared().toString();
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setString(1, bid);
            try (var rows = statement.executeQuery()) {
                if (rows.next()) {
                    long id = rows.getLong(1);
                    boolean belongs = rows.getLong(2) == dataset && topicName.equals(rows.getString(3));
                    String domains = rows.getString(4);
                    if (rows.next()) throw new DbException("Ambiguous stored BID " + bid);
                    if (!belongs) throw new DbException("BID " + bid + " belongs to another dataset or topic");
                    if (!DbDomains.read(mapping.plan(), topic, domains, bid).equals(bindings)) {
                        throw new DbException("Cannot change domain assignments when updating basket " + bid);
                    }
                    return OptionalLong.of(id);
                }
            }
        }
        String missing = "SELECT 1 FROM " + baskets + " WHERE dataset = ? AND topic = ? AND ("
                + T_ILI_TID + " IS NULL OR " + T_ILI_TID + " = '')" + db.sql().limitOne();
        try (var statement = db.connection().prepareStatement(missing)) {
            statement.setLong(1, dataset);
            statement.setString(2, topicName);
            try (var rows = statement.executeQuery()) {
                if (rows.next()) throw new DbException("Missing stored BID in the dataset for topic " + topicName);
            }
        }
        return OptionalLong.empty();
    }

    record ObjectKey(SymbolRef family, String tid) { }
    record ExistingObject(DbMapping.ObjectStorage type, long basket, long id) { }

    static Map<ObjectKey, ExistingObject> readObjects(Database db, DbMapping mapping, TopicDescriptor topic, long basket,
                                                       CancellationToken token) throws SQLException {
        var objects = new HashMap<ObjectKey, ExistingObject>();
        for (var table : mapping.tables()) {
            boolean mixed = mapping.hasClassRows(table);
            if (!table.hasTidColumn() || table.object().kind() == SymbolKind.STRUCTURE && !mixed
                    || table.object().topic().filter(declared -> mapping.includesTopic(topic.symbol(), declared)).isEmpty()) continue;
            token.throwIfCancellationRequested();
            String discriminator = table.hasDiscriminator() ? ", " + T_TYPE : "";
            String sql = "SELECT " + db.rowId() + ", " + T_ILI_TID + discriminator + " FROM " + db.table(table.name())
                    + " WHERE " + T_BASKET + " = ?"
                    + (mixed ? " AND " + T_TYPE + " IN " + JdbcIdentity.classDiscriminators(mapping, table) : "");
            try (var statement = db.connection().prepareStatement(sql)) {
                statement.setLong(1, basket);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        token.throwIfCancellationRequested();
                        long id = rows.getLong(1);
                        String raw = rows.getString(2);
                        if (raw == null || raw.isEmpty()) {
                            throw new DbException("Missing stored TID at " + table.name() + " T_Id " + id);
                        }
                        String tid = IdentityMapping.storedTid(table, raw);
                        var concrete = table.hasDiscriminator()
                                ? mapping.concreteType(table, rows.getString(3), id, topic.symbol())
                                : mapping.storage(table.object().symbol());
                        var key = new ObjectKey(mapping.identityFamily(concrete.object().symbol()), tid);
                        if (objects.putIfAbsent(key, new ExistingObject(concrete, basket, id)) != null) {
                            throw new DbException("Ambiguous stored object TID " + tid + " at " + table.name());
                        }
                    }
                }
            }
        }
        return objects;
    }

    /** An update may select just one model of a dataset that will be exported as a whole. */
    static DbMapping datasetMapping(Database db, DbMapping selected, long dataset, CancellationToken token)
            throws SQLException {
        var models = datasetModels(db, dataset);
        for (var ref : selected.models()) models.add(selected.plan().model(ref).orElseThrow().name().declared().last());
        if (models.size() == selected.models().size()) return selected;
        var complete = DbSchemaReader.read(db, List.copyOf(models), token);
        lock(db, complete);
        return complete;
    }

    private static Set<String> datasetModels(Database db, long dataset) throws SQLException {
        var models = new TreeSet<String>();
        String sql = "SELECT DISTINCT topic FROM " + db.technicalTable(BASKET) + " WHERE dataset = ?";
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setLong(1, dataset);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    String topic = rows.getString(1);
                    int separator = topic == null ? -1 : topic.indexOf('.');
                    if (separator <= 0) throw new DbException("Invalid stored topic " + topic);
                    models.add(topic.substring(0, separator));
                }
            }
        }
        return models;
    }

    /** Check only identities that will survive together in the exported dataset. */
    static void checkBasketObjectIds(Database db, DbMapping mapping, long dataset, CancellationToken token)
            throws SQLException {
        for (var table : mapping.tables()) {
            if (!table.hasTidColumn() || !table.carriesObjectId() && !mapping.hasClassRows(table)) continue;
            token.throwIfCancellationRequested();
            String sql = """
                    SELECT b.t_ili_tid FROM %1$s obj
                    JOIN %2$s owner ON owner.%3$s = obj.t_basket
                    JOIN %2$s b ON b.dataset = owner.dataset AND b.t_ili_tid = %4$s
                    WHERE owner.dataset = ? AND b.t_ili_tid <> ''
                    """.formatted(db.table(table.name()), db.technicalTable(BASKET), db.rowId(),
                    JdbcIdentity.tidExpression(table, "obj")) + db.sql().limitOne();
            try (var statement = db.connection().prepareStatement(sql)) {
                statement.setLong(1, dataset);
                try (var rows = statement.executeQuery()) {
                    if (rows.next()) throw new DbException("BID/TID collision: " + rows.getString(1));
                }
            }
        }
    }

    static void checkStableObjectBasket(Database db, Table table, long dataset, long basket, String tid) throws SQLException {
        String sql = """
                SELECT 1 FROM %1$s obj JOIN %2$s b ON b.%3$s = obj.t_basket
                WHERE b.dataset = ? AND b.%3$s <> ? AND %4$s = ?
                """.formatted(db.table(table.name()), db.technicalTable(BASKET), db.rowId(), JdbcIdentity.tidExpression(table, "obj")) + db.sql().limitOne();
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setLong(1, dataset);
            statement.setLong(2, basket);
            statement.setString(3, tid);
            try (var rows = statement.executeQuery()) {
                if (rows.next()) throw new DbException("Object OID " + tid + " is already stored in another basket");
            }
        }
    }

    static void clearBasketPayload(Database db, DbMapping mapping, long basket,
                                   CancellationToken token) throws SQLException {
        for (var table : mapping.tables().reversed()) {
            checkDirectCollectionOwners(db, mapping, table, "= ?", basket, token);
            for (var collection : table.directCollections()) {
                token.throwIfCancellationRequested();
                delete(db, "DELETE FROM " + db.table(collection.table()) + " WHERE " + T_BASKET + " = ?", basket);
            }
            boolean anonymousLink = table.object().kind() == SymbolKind.ASSOCIATION
                    && !mapping.rootTable(table.object().symbol()).hasTidColumn();
            if (table.object().kind() != SymbolKind.STRUCTURE && !anonymousLink) continue;
            token.throwIfCancellationRequested();
            checkGeometryFragments(db, mapping, table, "= ?", basket, token);
            var root = mapping.rootTable(table.object().symbol());
            String filter = " WHERE " + T_BASKET + " = ?";
            if (mapping.hasClassRows(root)) {
                // The class fragments participate in the ordinary update and removal checks.
                filter += " AND " + db.rowId() + " NOT IN (SELECT " + db.rowId() + " FROM " + db.table(root.name())
                        + " WHERE " + T_TYPE + " IN " + JdbcIdentity.classDiscriminators(mapping, root) + ")";
            }
            for (var geometry : table.secondaryGeometries()) {
                token.throwIfCancellationRequested();
                delete(db, "DELETE FROM " + db.table(geometry.table()) + filter, basket);
            }
            delete(db, "DELETE FROM " + db.table(table.name()) + filter, basket);
        }
    }

    static void deleteRemovedObjects(Database db, DbMapping mapping, List<ExistingObject> removed,
                                     CancellationToken token) throws SQLException {
        if (removed.isEmpty()) return;
        var byRoot = new HashMap<Table, Set<Long>>();
        for (var object : removed) {
            var root = object.type().root();
            byRoot.computeIfAbsent(root, ignored -> new HashSet<>()).add(object.id());
        }
        for (var table : mapping.tables()) {
            var sourceRoot = mapping.rootTable(table.object().symbol());
            var removedSources = byRoot.getOrDefault(sourceRoot, Set.of());
            for (var column : table.columnBindings().toList()) {
                var arrayTarget = column.array().flatMap(DbArray::idTarget);
                if (column.kind() != DbMapping.Kind.REFERENCE && arrayTarget.isEmpty()) continue;
                var targetRoot = arrayTarget.map(mapping::table).orElseGet(() -> mapping.referenceRoot(column));
                var targets = byRoot.get(targetRoot);
                if (targets != null) checkUpdateReferences(db, table.name(), column.name(),
                        column.slot().name().declared().toString(), arrayTarget.isPresent() ? targetRoot.name() : null,
                        List.copyOf(targets), removedSources, token);
            }
            for (var collection : table.directCollections()) {
                for (var element : collection.columns()) {
                    if (element.kind() != DbMapping.Kind.REFERENCE) continue;
                    var targets = byRoot.get(mapping.referenceRoot(element));
                    // A surviving helper row has its own ID, independent of the owner ID.
                    if (targets != null) checkUpdateReferences(db, collection.table(), element.name(),
                            element.slot().name().declared().toString(), null, List.copyOf(targets), Set.of(), token);
                }
            }
        }
        for (var reference : incomingReferences(db, mapping)) {
            String targetName = catalogName(db, reference.target());
            for (var entry : byRoot.entrySet()) {
                var root = entry.getKey();
                boolean target = catalogName(db, root.name()).equals(targetName)
                        || mapping.hierarchy(root).stream().anyMatch(table -> catalogName(db, table.name()).equals(targetName));
                if (target) checkUpdateReferences(db, reference.source(), reference.column(), reference.path(),
                        reference.array() ? root.name() : null, List.copyOf(entry.getValue()), Set.of(), token);
            }
        }
        for (var removedObject : removed) {
            token.throwIfCancellationRequested();
            deleteObject(db, mapping, removedObject);
        }
    }

    private static void checkUpdateReferences(Database db, String table, String column, String path, String target,
                                              List<Long> targetIds, Set<Long> removedSources, CancellationToken token) throws SQLException {
        boolean array = target != null;
        // Bound parameter counts on both databases when many objects disappear from a basket.
        final int batchSize = 256;
        String field = "src." + Database.quote(column);
        String relation = db.table(table) + " src" + (array ? db.sql().referenceArrayJoin(field, db.table(target), db.rowId()) : "");
        String value = array ? db.sql().referenceArrayElement() : field;
        for (int offset = 0; offset < targetIds.size(); offset += batchSize) {
            token.throwIfCancellationRequested();
            int batch = Math.min(batchSize, targetIds.size() - offset);
            String sql = "SELECT src." + db.rowId() + ", " + value + " FROM " + relation + " WHERE " + value
                    + " IN (" + String.join(", ", Collections.nCopies(batch, "?")) + ")";
            try (var statement = db.connection().prepareStatement(sql)) {
                for (int i = 0; i < batch; i++) statement.setLong(i + 1, targetIds.get(offset + i));
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        token.throwIfCancellationRequested();
                        if (!removedSources.contains(rows.getLong(1))) {
                            throw referencedTarget("delete", path, rows.getLong(2));
                        }
                    }
                }
            }
        }
    }

    private static void deleteObject(Database db, DbMapping mapping, ExistingObject object) throws SQLException {
        for (var table : object.type().rows().reversed()) {
            for (var secondary : table.secondaryGeometries()) {
                if (mapping.applies(secondary.column(), object.type().object().symbol())) {
                    deleteObjectRow(db, secondary.table(), object);
                }
            }
            deleteObjectRow(db, table.name(), object);
        }
    }

    private static void deleteObjectRow(Database db, String table, ExistingObject object) throws SQLException {
        try (var statement = db.connection().prepareStatement("DELETE FROM " + db.table(table)
                + " WHERE " + db.rowId() + " = ? AND " + T_BASKET + " = ?")) {
            statement.setLong(1, object.id());
            statement.setLong(2, object.basket());
            if (statement.executeUpdate() != 1) {
                throw new DbException("Missing stored row for T_Id " + object.id() + " in " + table);
            }
        }
    }

    private record IncomingReference(String source, String column, String target, boolean array) {
        String path() { return source + "." + column; }
    }

    private static List<IncomingReference> incomingReferences(Database db, DbMapping mapping) throws SQLException {
        var tables = mapping.storageTables().stream().map(table -> catalogName(db, table)).collect(Collectors.toSet());
        var references = new ArrayList<IncomingReference>();
        String owner = db.profile().names().comparison("attr.colowner") + " = " + db.profile().names().comparison("prop.tablename");
        String columnName = db.profile().names().comparison("attr.sqlname") + " = " + db.profile().names().comparison("prop.columnname");
        String sql = """
                SELECT prop.tablename, prop.columnname, prop.setting,
                  EXISTS (SELECT 1 FROM %s attr JOIN %s trafo ON trafo.iliname = attr.iliname
                    WHERE %s AND %s AND trafo.tag = ? AND trafo.setting = ?)
                FROM %s prop WHERE prop.tag = ?
                """.formatted(db.technicalTable(ATTRNAME), db.technicalTable(TRAFO), owner, columnName,
                db.technicalTable(COLUMN_PROP));
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setString(1, Ili2dbLayout.AttributeTransformation.ARRAY.tag);
            statement.setString(2, Ili2dbLayout.AttributeTransformation.ARRAY.setting);
            statement.setString(3, PREFIX + "foreignKey");
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    if (tables.contains(catalogName(db, rows.getString(3)))
                            && !tables.contains(catalogName(db, rows.getString(1)))) {
                        String column = rows.getString(2);
                        if (db.rowIdColumn().equalsIgnoreCase(column)) column = db.rowIdColumn();
                        references.add(new IncomingReference(rows.getString(1), column, rows.getString(3), rows.getBoolean(4)));
                    }
                }
            }
        }
        return references;
    }

    private static String catalogName(Database db, String name) {
        return db.profile().names().key(name);
    }

    static Optional<Long> findDataset(Database db, String dataset) throws SQLException {
        String sql = "SELECT " + db.rowId() + " FROM " + db.technicalTable(DATASET)
                + " WHERE datasetname = ?";
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setString(1, dataset);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                long id = rows.getLong(1);
                if (rows.next()) {
                    throw new DbException("Dataset name is ambiguous: " + dataset);
                }
                return Optional.of(id);
            }
        }
    }

    /** ili2db --deleteData clears the complete model payload and all dataset and basket rows.
     * Import history, metadata, unrelated SQL tables and the key allocator survive. */
    static void clearData(Database db, DbMapping mapping, CancellationToken token) throws SQLException {
        var models = mapping.models().stream()
                .map(ref -> mapping.plan().model(ref).orElseThrow().name().declared().last()).collect(Collectors.toSet());
        // Dropping the shared basket registry with only a partial model binding would orphan other data.
        try (var statement = db.connection().createStatement()) {
            for (var query : List.of("SELECT iliname FROM " + db.technicalTable(Ili2dbLayout.CLASSNAME),
                    "SELECT DISTINCT topic FROM " + db.technicalTable(BASKET))) {
                try (var rows = statement.executeQuery(query)) {
                    while (rows.next()) {
                        token.throwIfCancellationRequested();
                        String path = rows.getString(1);
                        if (path == null || !models.contains(StoredLayout.MetadataScope.modelName(path))) {
                            throw new DbException("--deleteData requires the complete schema model selection: " + path);
                        }
                    }
                }
            }
            if (!incomingReferences(db, mapping).isEmpty()) {
                throw new DbException("--deleteData cannot leave references from unselected tables");
            }
            var tables = new ArrayList<>(mapping.storageTables().reversed().stream().map(db::table).toList());
            tables.add(db.technicalTable(BASKET));
            tables.add(db.technicalTable(DATASET));
            for (var table : tables) {
                token.throwIfCancellationRequested();
                statement.executeUpdate("DELETE FROM " + table);
            }
        }
    }

    static void deleteDataset(Database db, List<String> models, String dataset, CancellationToken token)
            throws SQLException {
        token.throwIfCancellationRequested();
        // The compatible starter may omit --models. Resolve names and the physical key under the
        // same locks as deletion. A dataset without baskets has no model to bind.
        db.lock(() -> List.of(db.technicalTable(BASKET), db.technicalTable(DATASET)));
        var settings = StoredLayout.readSettings(db, models);
        if (!settings.schemaOptions().contains(Ili2dbLayout.SchemaOption.BASKET_COLUMN)) {
            throw new DbException("Dataset operations require a schema created with --create-basket-col");
        }
        db.setRowIdColumn(settings.rowIdColumn());
        long id = findDataset(db, dataset).orElseThrow(() -> new DbException("Dataset does not exist: " + dataset));
        if (models.isEmpty()) models = List.copyOf(datasetModels(db, id));
        if (!models.isEmpty()) {
            var mapping = DbSchemaReader.read(db, models, token);
            lock(db, mapping);
            clearDataset(db, mapping, id, "delete", token);
        }
        token.throwIfCancellationRequested();
        delete(db, "DELETE FROM " + db.technicalTable(DATASET) + " WHERE " + db.rowId() + " = ?", id);
    }

    static void clearDataset(Database db, DbMapping mapping, long dataset, String operation, CancellationToken token) throws SQLException {
        var topics = mapping.plan().topics().stream()
                .filter(topic -> mapping.models().contains(topic.model()))
                .map(topic -> topic.name().declared().toString()).collect(Collectors.toSet());
        String baskets = db.technicalTable(BASKET);
        try (var statement = db.connection().prepareStatement("SELECT DISTINCT topic FROM " + baskets + " WHERE dataset = ?")) {
            statement.setLong(1, dataset);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    if (!topics.contains(rows.getString(1))) {
                        throw new DbException("Cannot " + operation + " a dataset with a basket outside the selected model: "
                                + rows.getString(1));
                    }
                }
            }
        }
        checkDatasetReferences(db, mapping, dataset, operation, token);
        checkDatasetGeometryFragments(db, mapping, dataset, token);
        String basketPredicate = "IN (SELECT " + db.rowId() + " FROM " + baskets + " WHERE dataset = ?)";
        for (var table : mapping.tables()) {
            checkDirectCollectionOwners(db, mapping, table, basketPredicate, dataset, token);
        }
        for (var table : mapping.storageTables().reversed()) {
            token.throwIfCancellationRequested();
            delete(db, "DELETE FROM " + db.table(table) + " WHERE " + T_BASKET
                    + " IN (SELECT " + db.rowId() + " FROM " + baskets + " WHERE dataset = ?)", dataset);
        }
        token.throwIfCancellationRequested();
        if (mapping.schemaOptions().contains(Ili2dbLayout.SchemaOption.IMPORT_TABS)) {
            delete(db, "DELETE FROM " + db.technicalTable(Ili2dbLayout.IMPORT_BASKET)
                    + " WHERE basket IN (SELECT " + db.rowId() + " FROM " + baskets + " WHERE dataset = ?)", dataset);
        }
        delete(db, "DELETE FROM " + baskets + " WHERE dataset = ?", dataset);
    }

    static String directCollectionOwnerJoin(Database db, Table owner, DirectCollection collection) {
        return db.table(collection.table()) + " item LEFT JOIN " + db.table(owner.name())
                + " obj ON obj." + db.rowId() + " = item." + Database.quote(collection.ownerColumn());
    }

    static DbException inconsistentDirectCollectionOwner(DirectCollection collection) {
        return new DbException("Inconsistent direct collection owner or basket at "
                + collection.element().slot().name().declared());
    }

    static void checkDirectCollectionOwners(Database db, DbMapping mapping, Table owner, String basketPredicate,
                                            long selectionId, CancellationToken token) throws SQLException {
        boolean basketed = mapping.hasBasketColumn();
        for (var collection : owner.directCollections()) {
            token.throwIfCancellationRequested();
            String filter = basketed ? "(item.t_basket " + basketPredicate + " OR obj.t_basket " + basketPredicate
                    + ") AND (obj.t_basket IS NULL OR obj.t_basket <> item.t_basket)"
                    : "obj." + db.rowId() + " IS NULL";
            String sql = "SELECT 1 FROM " + directCollectionOwnerJoin(db, owner, collection) + " WHERE " + filter + db.sql().limitOne();
            try (var statement = db.connection().prepareStatement(sql)) {
                if (basketed) {
                    statement.setLong(1, selectionId);
                    statement.setLong(2, selectionId);
                }
                try (var rows = statement.executeQuery()) {
                    if (rows.next()) throw inconsistentDirectCollectionOwner(collection);
                }
            }
        }
    }

    private static void checkDatasetGeometryFragments(Database db, DbMapping mapping, long dataset,
                                                       CancellationToken token) throws SQLException {
        String basketPredicate = "IN (SELECT " + db.rowId() + " FROM " + db.technicalTable(BASKET) + " WHERE dataset = ?)";
        for (var table : mapping.tables()) {
            checkGeometryFragments(db, mapping, table, basketPredicate, dataset, token);
        }
    }

    private static void checkGeometryFragments(Database db, DbMapping mapping, Table table, String basketPredicate,
                                               long selectionId, CancellationToken token) throws SQLException {
        for (var geometry : table.secondaryGeometries()) {
            token.throwIfCancellationRequested();
            // Check both sides of the basket boundary. An orphan left by ili2db UPDATE has no owner
            // row and can be removed by its own basket.
            String from = db.table(table.name()) + " obj LEFT JOIN " + db.table(geometry.table())
                    + " geom ON obj." + db.rowId() + " = geom." + db.rowId();
            String problem = "(geom.t_basket IS NULL OR geom.t_basket <> obj.t_basket)";
            var root = mapping.rootTable(table.object().symbol());
            if (mapping.profile() != DbInheritance.Profile.NEW_CLASS && root.hasDiscriminator()) {
                var types = mapping.objectStorage().stream()
                        .filter(binding -> binding.rows().contains(table)
                                && mapping.applies(geometry.column(), binding.object().symbol()))
                        .map(DbMapping.ObjectStorage::discriminator)
                        .map(type -> "'" + type.replace("'", "''") + "'").collect(Collectors.joining(", "));
                String typeAlias = "obj";
                if (!root.equals(table)) {
                    from += " LEFT JOIN " + db.table(root.name()) + " root ON root." + db.rowId() + " = obj." + db.rowId();
                    typeAlias = "root";
                }
                String applies = types.isEmpty() ? "FALSE" : typeAlias + ".t_type IN (" + types + ")";
                problem = "(CASE WHEN " + applies + " THEN " + problem + " ELSE geom." + db.rowId() + " IS NOT NULL END)";
            }
            String sql = """
                    SELECT obj.%1$s FROM %2$s
                    WHERE (obj.t_basket %3$s AND %4$s)
                       OR (geom.t_basket %3$s AND geom.t_basket <> obj.t_basket)
                    """.formatted(db.rowId(), from, basketPredicate, problem) + db.sql().limitOne();
            try (var statement = db.connection().prepareStatement(sql)) {
                statement.setLong(1, selectionId);
                statement.setLong(2, selectionId);
                try (var rows = statement.executeQuery()) {
                    if (rows.next()) {
                        throw new DbException("Missing or basket-mismatched secondary geometry row for "
                                + geometry.column().slot().name().declared() + " at T_Id " + rows.getLong(1));
                    }
                }
            }
        }
    }

    private static void checkDatasetReferences(Database db, DbMapping mapping, long dataset, String operation,
                                               CancellationToken token) throws SQLException {
        for (var table : mapping.tables()) {
            for (var column : table.columnBindings().toList()) {
                var arrayTarget = column.array().flatMap(DbArray::idTarget);
                if (column.kind() != DbMapping.Kind.REFERENCE && arrayTarget.isEmpty()) continue;
                var root = arrayTarget.map(mapping::table).orElseGet(() -> mapping.referenceRoot(column));
                checkDatasetReference(db, table.name(), column.name(), root.name(), column.slot().name().declared().toString(),
                        arrayTarget.isPresent(), dataset, operation, true, token);
            }
            for (var collection : table.directCollections()) {
                for (var element : collection.columns()) {
                    if (element.kind() != DbMapping.Kind.REFERENCE) continue;
                    checkDatasetReference(db, collection.table(), element.name(), mapping.referenceRoot(element).name(),
                            element.slot().name().declared().toString(), false, dataset, operation, true, token);
                }
            }
        }
        for (var reference : incomingReferences(db, mapping)) {
            checkDatasetReference(db, reference.source(), reference.column(), reference.target(), reference.path(),
                    reference.array(), dataset, operation, false, token);
        }
    }

    private static void checkDatasetReference(Database db, String source, String column, String target, String path,
                                              boolean array, long dataset, String operation, boolean mapped, CancellationToken token)
            throws SQLException {
        token.throwIfCancellationRequested();
        String baskets = db.technicalTable(BASKET);
        String surviving = mapped ? " AND NOT EXISTS (SELECT 1 FROM " + baskets
                + " own WHERE own." + db.rowId() + " = src.t_basket AND own.dataset = ?)" : "";
        String field = "src." + Database.quote(column);
        String relation = db.table(source) + " src" + (array ? db.sql().referenceArrayJoin(field, db.table(target), db.rowId()) : "");
        String value = array ? db.sql().referenceArrayElement() : field;
        String sql = """
                SELECT ref.%1$s FROM %2$s JOIN %3$s ref ON ref.%1$s = %4$s
                JOIN %5$s dst ON dst.%1$s = ref.t_basket
                WHERE dst.dataset = ?%6$s
                """.formatted(db.rowId(), relation, db.table(target), value, baskets, surviving) + db.sql().limitOne();
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setLong(1, dataset);
            if (mapped) statement.setLong(2, dataset);
            try (var rows = statement.executeQuery()) {
                if (rows.next()) throw referencedTarget(operation, path, rows.getLong(1));
            }
        }
    }

    private static DbException referencedTarget(String operation, String path, long id) {
        return new DbException("Cannot " + operation + " referenced object T_Id " + id + " at " + path);
    }

    private static void delete(Database db, String sql, long id) throws SQLException {
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setLong(1, id);
            statement.executeUpdate();
        }
    }
}
