package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.DbMapping.Table;
import guru.interlis.db.ReferenceLookup.StoredObject;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.RoleSlot;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferIdentity.BasketId;
import guru.interlis.transfer.TransferPlan;
import guru.interlis.transfer.TransferValue.Reference;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static guru.interlis.db.IdentityMapping.storedTid;
import static guru.interlis.db.Ili2dbLayout.DATASET;
import static guru.interlis.db.ReferenceLookup.findReference;

/** One delivery across all files. Owns the statement cache and checks the final dataset before commit by the host. */
final class ImportSession implements AutoCloseable {
    enum WriteMode { IMPORT, RESET, REPLACE, UPDATE }

    record InputSelection(Set<String> bids, Set<String> topics) {
        boolean filtered() {
            return !bids.isEmpty() || !topics.isEmpty();
        }

        boolean includes(TransferPlan plan, TransferEvent.StartBasket basket) {
            return (bids.isEmpty() || bids.contains(basket.id().value()))
                    && (topics.isEmpty() || topics.contains(plan.topic(basket.topic()).orElseThrow().name().declared().toString()));
        }
    }

    record Options(String dataset, String fallbackName, WriteMode mode, boolean rawScalarText,
                   boolean multipleFiles, InputSelection selection, boolean importTid, boolean importBid, boolean ili2db) { }

    private record AuditStamp(Timestamp time, String user) { }

    final Database db;
    final DbMapping mapping;
    final CancellationToken token;
    final boolean updating;
    final ImportStatements statements;
    final Set<SymbolRef> referenceTargets;
    private final Set<SymbolRef> externalTargets;
    private final Optional<Set<String>> storedBids;
    private final Optional<Set<String>> storedTids;
    private final Map<String, StoredObject> externalObjects = new HashMap<>();
    private final Map<String, ReferenceReservation> externalReservations = new LinkedHashMap<>();
    private final Map<Pending, Long> requiredExternal = new LinkedHashMap<>();
    private boolean sawBasket;
    private long datasetId;
    private String dataset;
    private final boolean importStatistics;
    final Options options;
    private final Set<SymbolRef> models;
    private final Optional<Long> existing;
    private boolean initialized;
    private InputSession activeInput;
    private final AuditStamp audit;

    private record Changes(List<DbDatasetWrite.ExistingObject> removed, List<Pending> references, List<PendingArray> arrays) { }
    private final Map<Long, Changes> changes = new LinkedHashMap<>();

    ImportSession(Database db, DbMapping mapping, Options options, CancellationToken token) throws SQLException {
        this.db = db;
        this.mapping = mapping;
        this.options = options;
        this.dataset = options.dataset();
        this.updating = options.mode() == WriteMode.UPDATE;
        this.token = token;
        models = mapping.plan().modelImportClosure(Set.copyOf(mapping.models()));
        if (db.batchSize() > 1 && mapping.tables().stream().anyMatch(table ->
                table.object().kind() != guru.interlis.model.SymbolKind.CLASS || table.subtype()
                        || !table.secondaryGeometries().isEmpty() || !table.directCollections().isEmpty()
                        || table.columns().stream().anyMatch(column -> !column.simpleScalar() && !column.kind().geometry()))) {
            throw new DbException("--importBatchSize requires flat classes without dependent writes");
        }
        statements = new ImportStatements(db, mapping);
        importStatistics = mapping.schemaOptions().contains(Ili2dbLayout.SchemaOption.IMPORT_TABS);
        audit = statements.standardColumns || importStatistics
                ? new AuditStamp(new Timestamp(System.currentTimeMillis()), db.values().auditUser(db.connection())) : null;
        if (importStatistics && !mapping.hasBasketColumn()) {
            throw new DbException("Import statistics require --create-basket-col");
        }
        if (options.mode() != WriteMode.IMPORT) DbDatasetWrite.lock(db, mapping);
        existing = mapping.hasBasketColumn() && dataset != null ? DbDatasetWrite.findDataset(db, dataset) : Optional.empty();
        if ((options.mode() == WriteMode.IMPORT || options.mode() == WriteMode.RESET) && existing.isPresent()) {
            throw new DbException("Dataset already exists: " + dataset);
        }
        referenceTargets = referenceTargets(false);
        externalTargets = referenceTargets(true);
        storedBids = options.multipleFiles() && !updating ? Optional.of(new HashSet<>()) : Optional.empty();
        storedTids = options.multipleFiles() || mapping.tables().stream().anyMatch(Table::uuidIdentity)
                ? Optional.of(new HashSet<>()) : Optional.empty();
    }

    private Set<SymbolRef> referenceTargets(boolean external) {
        // External collections resolve against the final database, so they need no cached targets.
        var declaredTargets = mapping.tables().stream().flatMap(table -> external ? table.columns().stream()
                : Stream.concat(table.columnBindings(),
                        table.directCollections().stream().flatMap(collection -> collection.columns().stream())))
                .filter(column -> column.kind() != DbMapping.Kind.REFERENCE_TEXT && column.external() == external)
                .filter(column -> !external || mapping.singleCollection(column) == null)
                .flatMap(column -> column.target().or(() -> column.array().flatMap(DbArray::idTarget)).stream())
                .collect(Collectors.toSet());
        return mapping.objectStorage().stream().filter(storage -> storage.object().transferable())
                .map(storage -> storage.object().symbol())
                .filter(type -> declaredTargets.stream().anyMatch(declared -> mapping.isAssignableTo(type, declared)))
                .collect(Collectors.toSet());
    }

    long datasetId() { return datasetId; }

    void registerTid(String tid) {
        storedTids.ifPresent(seen -> {
            if (!seen.add(tid)) throw new DbException("Duplicate stored object TID " + tid);
        });
    }

    void registerTarget(String tid, long id, SymbolRef type, BasketId basket) {
        // A delivery-local TID of the wrong type must also shadow a stored target.
        if (!externalTargets.isEmpty()) {
            externalReservations.remove(tid);
            externalObjects.put(tid, new StoredObject(id, type, Optional.of(basket)));
        }
    }

    StoredObject externalTarget(String tid) { return externalObjects.get(tid); }

    // Unlike local references, a mandatory external role can point into a later basket or input.
    long requiredExternal(Pending source, ReferenceBinding.Forward forward, ReferenceReservation local) throws SQLException {
        var target = externalObjects.get(source.targetTid());
        if (target == null) target = storedTarget(source);
        long id;
        if (target != null) {
            checkReference(source, target);
            id = target.id();
        } else {
            if (forward == ReferenceBinding.Forward.EXISTING_KEY) {
                throw new DbException("Immediate foreign key requires an existing target " + source.targetTid());
            }
            var reservation = externalReservations.get(source.targetTid());
            if (reservation == null) {
                reservation = local != null ? local : new ReferenceReservation(db.nextId(), new ArrayList<>());
                externalReservations.put(source.targetTid(), reservation);
            }
            id = reservation.id();
        }
        requiredExternal.put(source, id);
        return id;
    }

    private StoredObject storedTarget(Pending source) throws SQLException {
        return findReference(db, mapping, source.column(), source.targetTid(),
                source.targetBasket().map(BasketId::value), token);
    }

    ReferenceReservation reservation(String tid) { return externalReservations.get(tid); }

    private void verifyRequiredExternal() throws SQLException {
        for (var entry : requiredExternal.entrySet()) {
            token.throwIfCancellationRequested();
            var source = entry.getKey();
            var delivered = externalObjects.get(source.targetTid());
            var stored = storedTarget(source);
            var target = delivered != null ? delivered : stored;
            checkReference(source, target);
            if (target.id() != entry.getValue() || stored != null && stored.id() != target.id()) {
                throw ReferenceLookup.ambiguousTarget(source.targetTid(), source.column().slot().name().declared().toString());
            }
        }
    }

    private void begin() throws SQLException {
        if (options.mode() == WriteMode.RESET) DbDatasetWrite.clearData(db, mapping, token);
        if (existing.isPresent()) {
            datasetId = existing.orElseThrow();
            if (options.mode() == WriteMode.REPLACE) DbDatasetWrite.clearDataset(db, mapping, datasetId, "replace", token);
        } else {
            datasetId = insertDataset(options.fallbackName());
        }
    }

    private long insertDataset(String filename) throws SQLException {
        long id = db.nextId();
        if (dataset == null) dataset = generatedDatasetName(filename, id);
        String sql = "INSERT INTO " + db.technicalTable(DATASET)
                + " (" + db.rowId() + ", datasetname) VALUES (?, ?)";
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setLong(1, id);
            statement.setString(2, dataset);
            statement.executeUpdate();
        }
        return id;
    }

    private static String generatedDatasetName(String filename, long id) {
        var name = new StringBuilder();
        for (char character : filename.toCharArray()) {
            if (Character.isLetter(character) || character == '_'
                    || (!name.isEmpty() && (Character.isDigit(character) || character == '-' || character == '.'))) {
                name.append(character);
            }
        }
        return name.append('-').append(id).toString();
    }

    InputSession input(String argument) { return input(argument, null); }

    String attachmentKey(long basketId) {
        return activeInput.archive == null ? Long.toString(basketId) : activeInput.archive.key(basketId);
    }

    InputSession input(String argument, AttachmentArchive archive) {
        if (activeInput != null) throw new IllegalStateException("Previous input has not reached EOF");
        activeInput = new InputSession(argument, archive);
        return activeInput;
    }

    /** One checked event sequence. Keep reading unselected baskets through the physical end of input. */
    final class InputSession implements TransferReceiver {
        private final String argument;
        private long importRunId;
        private BasketSession basket;
        private boolean started;
        private boolean ended;

        private final AttachmentArchive archive;

        private InputSession(String argument, AttachmentArchive archive) {
            this.archive = archive;
            this.argument = argument;
        }

        @Override
        public void accept(TransferEvent event) throws SQLException {
            token.throwIfCancellationRequested();
            if (ended) throw new DbException("Unexpected event after EndTransfer");
            if (!started && !(event instanceof TransferEvent.StartTransfer)) throw new DbException("Missing transfer header");
            switch (event) {
                case TransferEvent.StartTransfer start -> {
                    if (started || start.models().isEmpty()
                            || start.models().stream().anyMatch(model -> !models.contains(model.model()))) {
                        throw new DbException("Expected the selected model and transfer-scoped identities in XTF");
                    }
                    if (!initialized) {
                        begin();
                        initialized = true;
                    }
                    if (importStatistics) importRunId = startStatistics(argument);
                    started = true;
                }
                case TransferEvent.StartBasket start -> {
                    if (options.selection().includes(mapping.plan(), start)) {
                        storedBids.ifPresent(seen -> {
                            if (!seen.add(start.id().value())) throw new DbException("Duplicate basket ID " + start.id().value());
                        });
                        sawBasket = true;
                        basket = new BasketSession(ImportSession.this, start);
                    }
                }
                case TransferEvent.ObjectEvent object -> {
                    if (basket != null) basket.insertObject(object);
                }
                case TransferEvent.EndBasket ignored -> {
                    if (basket != null) {
                        basket.finish(importRunId);
                        basket = null;
                    }
                }
                case TransferEvent.EndTransfer ignored -> ended = true;
            }
        }

        void endOfInput() {
            if (activeInput != this || !ended || basket != null) throw new DbException("Incomplete transfer");
            activeInput = null;
        }
    }

    private long startStatistics(String fileArgument) throws SQLException {
        long importRunId = db.nextId();
        String sql = "INSERT INTO " + db.technicalTable(Ili2dbLayout.IMPORT_RUN)
                + " (" + db.rowId() + ", dataset, importdate, importuser, importfile) VALUES (?, ?, ?, ?, ?)";
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setLong(1, importRunId);
            statement.setLong(2, datasetId);
            bindAuditTime(statement, 3);
            statement.setString(4, audit.user());
            statement.setString(5, fileArgument);
            statement.executeUpdate();
        }
        return importRunId;
    }

    void completeBasket(long basketId, long count, long importRunId,
                        Map<DbDatasetWrite.ObjectKey, DbDatasetWrite.ExistingObject> remaining,
                        List<Pending> references, List<PendingArray> arrays) throws SQLException {
        // Re-delivering a BID replaces all deferred work of the previous version together.
        if (remaining.isEmpty() && references.isEmpty() && arrays.isEmpty()) {
            changes.remove(basketId);
        } else {
            changes.put(basketId, new Changes(List.copyOf(remaining.values()), List.copyOf(references), List.copyOf(arrays)));
        }
        if (importStatistics) writeBasketStatistics(basketId, count, importRunId);
    }

    private void writeBasketStatistics(long basketId, long basketObjectCount, long importRunId) throws SQLException {
        String sql = "INSERT INTO " + db.technicalTable(Ili2dbLayout.IMPORT_BASKET)
                + " (" + db.rowId() + ", importrun, basket, objectcount) VALUES (?, ?, ?, ?)";
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setLong(1, db.nextId());
            statement.setLong(2, importRunId);
            statement.setLong(3, basketId);
            statement.setLong(4, basketObjectCount);
            statement.executeUpdate();
        }
    }

    void finish() throws SQLException {
        if (activeInput != null || !initialized) throw new DbException("Incomplete delivery");
        if (!sawBasket) {
            if (options.mode() == WriteMode.REPLACE || options.mode() == WriteMode.RESET
                    || updating && !options.selection().filtered()) {
                throw new DbException("A transfer must contain at least one basket");
            }
            return;
        }
        // Only the last delivery of each basket contributes removals. Some targets were
        // cached while processing an earlier version of a basket in the same update.
        var removedObjects = changes.values().stream().flatMap(change -> change.removed().stream()).toList();
        DbDatasetWrite.deleteRemovedObjects(db, mapping, removedObjects, token);
        // A reader checks only one file, before UUID normalization and without retained baskets.
        if (mapping.hasBasketColumn() && (updating || storedTids.isPresent())) {
            var scope = updating ? DbDatasetWrite.datasetMapping(db, mapping, datasetId, token) : mapping;
            DbDatasetWrite.checkBasketObjectIds(db, scope, datasetId, token);
        }
        if (!removedObjects.isEmpty() && !externalObjects.isEmpty()) {
            var removedIds = removedObjects.stream().map(DbDatasetWrite.ExistingObject::id).collect(Collectors.toSet());
            externalObjects.values().removeIf(target -> removedIds.contains(target.id()));
        }
        verifyRequiredExternal();
        for (var change : changes.values()) patchReferences(change.references(), externalObjects);
        for (var change : changes.values()) patchArrayReferences(change.arrays(), Map.of());
    }

    int bindRowMetadata(PreparedStatement statement, int index, boolean update) throws SQLException {
        if (statements.datasetColumn) statement.setString(index++, dataset);
        if (statements.standardColumns) {
            bindAuditTime(statement, index++);
            if (!update) bindAuditTime(statement, index++);
            statement.setString(index++, audit.user());
        }
        return index;
    }

    private void bindAuditTime(PreparedStatement statement, int index) throws SQLException {
        db.values().bindAudit(statement, index, audit.time());
    }

    boolean mappedInColumn(Column column, StoredObject target) {
        return column.referenceTable().isEmpty() || mapping.occupies(target.type(), column.referenceTable().orElseThrow());
    }

    void patchReferences(List<Pending> references, Map<String, StoredObject> targets) throws SQLException {
        for (var patch : references) {
            token.throwIfCancellationRequested();
            // A cached object cannot establish uniqueness in the final set of persisted targets.
            var target = patch.resolveFromFinalDatabase() ? null : targets.get(patch.targetTid());
            if (target == null && patch.column().external()) {
                target = findReference(db, mapping, patch.column(), patch.targetTid(),
                        patch.targetBasket().map(BasketId::value), token);
            }
            checkReference(patch, target);
            if (!mappedInColumn(patch.column(), target)) continue;
            patchReference(patch.source(), target, patch.objectId(), patch.objectTid());
        }
    }

    void patchReference(ReferenceColumn source, StoredObject target, long objectId, String objectTid)
            throws SQLException {
        var statement = statements.referenceUpdate(source);
        statement.setLong(1, target.id());
        statement.setLong(2, objectId);
        if (statement.executeUpdate() != 1) throw new DbException("Could not patch reference on object " + objectTid);
    }

    void patchArrayReferences(List<PendingArray> pending, Map<String, StoredObject> objects) throws SQLException {
        for (var patch : pending) {
            var array = patch.column().column().array().orElseThrow();
            var targetType = array.target().orElseThrow();
            var targetTable = mapping.table(targetType);
            var ids = new ArrayList<Object>(patch.references().size());
            for (var reference : patch.references()) {
                token.throwIfCancellationRequested();
                String tid = storedTid(targetTable, reference.target().value());
                var target = array.external()
                        ? findReference(db, mapping, targetType, targetTable, tid,
                                reference.targetBasket().map(BasketId::value), patch.path(), token)
                        : objects.get(tid);
                if (target == null || !targetType.equals(target.type())) {
                    String scope = array.external() ? "the schema" : "this basket";
                    throw new DbException("Cannot encode array reference to " + tid + " in " + scope + " at " + patch.path());
                }
                ids.add(target.id());
            }
            var statement = statements.referenceUpdate(patch.column());
            db.values().bindArray(statement, 1, array, ids, patch.path());
            statement.setLong(2, patch.objectId());
            if (statement.executeUpdate() != 1) throw new DbException("Could not patch array at " + patch.path());
        }
    }

    void checkReference(Pending patch, StoredObject target) {
        if (target == null || !mapping.isAssignableTo(target.type(), patch.column().target().orElseThrow())) {
            String scope = patch.resolveFromFinalDatabase() ? "schema" : patch.column().external() ? "dataset" : "basket";
            throw new DbException("Cannot encode reference from " + patch.objectTid() + " at "
                    + patch.column().slot().name().declared() + " to " + patch.targetTid()
                    + " as an ID in the mapped target table in this " + scope);
        }
        var expectedBid = target.basket().map(BasketId::value);
        var requestedBid = patch.targetBasket().map(BasketId::value);
        if (requestedBid.isPresent() && !requestedBid.equals(expectedBid)) {
            throw new DbException("Wrong target BID for reference from " + patch.objectTid() + " at "
                    + patch.column().slot().name().declared() + " to " + patch.targetTid()
                    + ": expected " + expectedBid.orElse("<none>") + ", got " + requestedBid.orElseThrow());
        }
    }

    @Override
    public void close() throws SQLException {
        statements.close();
    }

    record ReferenceReservation(long id, List<Pending> references) { }

    record ReferenceColumn(String table, Column column) { }

    record PendingRole(Table table, RoleSlot role, long objectId, String objectTid, Reference reference) { }

    record PendingArray(ReferenceColumn column, long objectId, String path, List<Reference> references) { }

    record Pending(ReferenceColumn source, long objectId, String objectTid, String targetTid,
                   Optional<BasketId> targetBasket, boolean resolveFromFinalDatabase) {
        Column column() { return source.column(); }
    }
}
