package guru.interlis.db;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.*;
import guru.interlis.transfer.TransferIdentity.*;
import guru.interlis.validation.*;

import java.sql.SQLException;
import java.util.*;

/** Transaction-local validation view. Never changes the events sent to SQL or XTF. */
final class ValidationReferences {
    private record Request(DbMapping.Column column, String tid, Optional<String> bid) { }
    private final Database db;
    private final DbMapping mapping;
    private final CancellationToken token;
    private final Map<SymbolRef, DbMapping.Column> columns = new HashMap<>();
    private final Map<Request, ReferenceLookup.StoredObject> pending = new LinkedHashMap<>();
    private final Set<String> supplied = new HashSet<>();
    private Map<String, BasketId> local = Map.of();
    private final boolean active;
    private boolean shared;
    private boolean query;

    ValidationReferences(Database db, DbMapping mapping, CancellationToken token) {
        this.db = db;
        this.mapping = mapping;
        this.token = token;
        for (var table : mapping.tables()) {
            table.columnBindings().filter(c -> c.kind() == DbMapping.Kind.REFERENCE)
                    .forEach(c -> columns.put(c.catalogueReference().map(binding -> binding.field().symbol())
                            .orElse(c.slot().symbol()), c));
        }
        active = columns.values().stream().anyMatch(DbMapping.Column::external);
    }

    boolean active() { return active; }

    void input(Map<String, BasketId> ids, boolean multiple) {
        local = ids;
        shared = multiple;
    }
    void query() { query = true; }

    TransferEvent bind(TransferEvent event) throws SQLException {
        if (event instanceof TransferEvent.StartBasket start) {
            var original = mapping.plan().topic(start.topic()).orElseThrow().name().canonical();
            if (!original.equals(start.topic())) return new TransferEvent.StartBasket(start.id(), original,
                    start.additionalTopics(), start.kind(), start.consistency(), start.startState(), start.endState(),
                    start.stableOid(), start.domainBindings());
        }
        if (!(event instanceof TransferEvent.ObjectEvent row)) return event;
        var object = mapping.translations().toOriginal(row.object());
        var id = object.identity();
        if (!query && id.tid().isPresent() && mapping.rootTable(object.type()).uuidIdentity()) {
            var tid = id.tid().orElseThrow();
            String normalized = IdentityMapping.storedTid(mapping.rootTable(object.type()), tid.value());
            id = new TransferIdentity(id.currentBasket(), id.originalBasket(),
                    Optional.of(new TransferId(normalized, tid.origin())), id.oid().map(oid -> new ObjectOid(normalized)), id.source());
        }
        if ((query || shared) && id.tid().isPresent() && id.oid().isEmpty()) {
            id = new TransferIdentity(id.currentBasket(), id.originalBasket(), id.tid(),
                    Optional.of(new ObjectOid(id.tid().orElseThrow().value())), id.source());
        }
        id.oid().ifPresent(oid -> supplied.add(oid.value()));
        return new TransferEvent.ObjectEvent(new TransferObject(id, (TransferValue.Structured) bind(null, object.data())),
                row.operation(), row.consistency());
    }

    private TransferValue bind(SymbolRef field, TransferValue value) throws SQLException {
        if (value instanceof TransferValue.Structured structure) {
            var fields = new LinkedHashMap<SymbolRef, TransferValue>();
            for (var entry : structure.values().entrySet()) fields.put(entry.getKey(), bind(entry.getKey(), entry.getValue()));
            return new TransferValue.Structured(structure.type(), fields);
        }
        if (value instanceof TransferValue.Repeated repeated) {
            var items = new ArrayList<TransferValue>();
            for (var item : repeated.values()) items.add(bind(field, item));
            return new TransferValue.Repeated(repeated.kind(), items);
        }
        if (!(value instanceof TransferValue.Reference ref)) return value;
        var column = columns.get(field);
        if (column == null) return value;
        String tid = IdentityMapping.storedTid(mapping.referenceRoot(column), ref.target().value());
        var bid = ref.targetBasket();
        ObjectKey key = ref.target() instanceof TransferId transfer ? new TransferId(tid, transfer.origin()) : new ObjectOid(tid);
        if (!ref.external()) return new TransferValue.Reference(key, bid, false, ref.orderPosition(), ref.invalidOrderPosition());
        if (local.containsKey(tid)) {
            if (shared) key = new ObjectOid(tid);
            if (bid.isEmpty() && mapping.version() == LanguageVersion.ILI23) bid = Optional.of(local.get(tid));
        } else {
            var request = new Request(column, tid, bid.map(BasketId::value));
            if (!pending.containsKey(request)) {
                pending.put(request, bid.isEmpty() && mapping.version() == LanguageVersion.ILI23 ? lookup(request) : null);
            }
            var target = pending.get(request);
            if (target != null) bid = target.basket();
            key = new ObjectOid(tid);
        }
        return new TransferValue.Reference(key, bid, true, ref.orderPosition(), ref.invalidOrderPosition());
    }

    private ReferenceLookup.StoredObject lookup(Request request) throws SQLException {
        return ReferenceLookup.findReference(db, mapping, request.column(), request.tid(), request.bid(), token);
    }

    /** Resolve again after updates have removed stale rows. Supply each required target once. */
    void supply(DatasetValidationSession session) throws SQLException {
        var baskets = new LinkedHashMap<BasketId, Map<String, ReferenceLookup.StoredObject>>();
        for (var entry : pending.entrySet()) {
            var request = entry.getKey();
            if (supplied.contains(request.tid())) continue;
            var target = lookup(request);
            if (target == null || target.basket().isEmpty() || entry.getValue() != null && !entry.getValue().equals(target)) {
                throw new DbException("Missing or changed stored reference target " + request.tid());
            }
            var previous = baskets.computeIfAbsent(target.basket().orElseThrow(), ignored -> new LinkedHashMap<>())
                    .putIfAbsent(request.tid(), target);
            if (previous != null && !previous.equals(target)) throw ReferenceLookup.ambiguousTarget(request.tid(), "validation");
        }
        if (baskets.isEmpty()) return;
        var layout = ReadProjection.prepare(db, mapping, token, DatabaseCommand.IdPolicy.TRANSFER);
        var decoder = new RowValues(db, mapping, layout, token);
        var input = new InputDescriptor(new InputId("stored"), InputRole.REFERENCE);
        session.<SQLException>readEvents(input, mapping.plan(), basket -> true, sink -> {
            sink.accept(DbEventSource.header(mapping, mapping.plan().models().stream().map(ModelDescriptor::symbol)));
            for (var basket : baskets.entrySet()) {
                var bid = basket.getKey();
                var first = basket.getValue().values().iterator().next();
                // Stored layouts support a single topic, which may extend the declaring topic.
                var topic = first.storedTopic().map(name -> mapping.plan().topics().stream()
                        .filter(candidate -> candidate.name().declared().toString().equals(name))
                        .findFirst().orElseThrow(() -> new DbException("Unknown basket topic " + name)))
                        .orElseGet(() -> mapping.plan().object(first.type()).orElseThrow().topic()
                                .flatMap(mapping.plan()::topic).orElseThrow());
                topic = mapping.plan().topic(topic.name().canonical()).orElseThrow();
                sink.accept(new TransferEvent.StartBasket(bid, topic.symbol(), List.of(), TransferEvent.BasketKind.FULL,
                        TransferEvent.Consistency.COMPLETE, Optional.empty(), Optional.empty(),
                        IdentityMapping.basketOid(mapping, topic, bid), List.of()));
                for (var item : basket.getValue().entrySet()) {
                    String tid = item.getKey();
                    var id = new TransferIdentity(bid, Optional.empty(), Optional.of(new TransferId(tid, IdOrigin.SOURCE)),
                            Optional.of(new ObjectOid(tid)), Optional.empty());
                    var object = new TransferObject(id, read(item.getValue(), tid, layout, decoder));
                    sink.accept(new TransferEvent.ObjectEvent(object, Optional.empty(), TransferEvent.Consistency.COMPLETE));
                }
                sink.accept(new TransferEvent.EndBasket(bid));
            }
            sink.accept(new TransferEvent.EndTransfer());
        }, token);
    }

    private TransferValue.Structured read(ReferenceLookup.StoredObject target, String tid, ReadProjection layout,
                                          RowValues decoder) throws SQLException {
        var values = new LinkedHashMap<SymbolRef, TransferValue>();
        for (var table : mapping.tableChain(target.type())) {
            token.throwIfCancellationRequested();
            var fields = new StringJoiner(", ").add("obj." + db.rowId());
            var from = new StringBuilder(db.table(table.name())).append(" obj");
            layout.append(table, "obj", fields, from);
            var sql = "SELECT " + fields + " FROM " + from + " WHERE obj." + db.rowId() + " = ?";
            try (var statement = db.connection().prepareStatement(sql)) {
                statement.setLong(1, target.id());
                try (var rows = statement.executeQuery()) {
                    if (!rows.next()) throw new DbException("Missing stored target row for " + tid);
                    values.putAll(decoder.readFields(rows, 2, table, tid, GeometrySelection.ALL, target.type()));
                }
            }
        }
        return new TransferValue.Structured(target.type(), values);
    }
}
