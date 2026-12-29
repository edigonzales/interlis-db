package guru.interlis.db;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.SymbolRef;
import guru.interlis.source.SourceId;
import guru.interlis.transfer.*;
import guru.interlis.transfer.TransferIdentity.BasketId;
import guru.interlis.transfer.TransferIdentity.ObjectOid;
import guru.interlis.xtf23.Xtf23Reader;

import java.io.IOException;
import java.nio.file.Files;
import java.util.*;

/** XTF 2.3 encodes UUID OIDs as plain TIDs. Bind those, and only those, across reference files. */
record ReferenceData23(Map<String, BasketId> baskets) {
    static ReferenceData23 index(DbMapping mapping, List<DbTransfer.InputFile> files,
                                 ImportSession.InputSelection selection, CancellationToken token) throws IOException {
        var ids = new HashMap<String, BasketId>();
        for (var file : files) {
            try (var stream = Files.newInputStream(file.path());
                 var reader = Xtf23Reader.forBoundIli2db(mapping.plan(), stream, Set.of(), new SourceId(file.path().toUri().toString()))) {
                boolean selected = false;
                for (var next = reader.readNext(token); next.isPresent(); next = reader.readNext(token)) {
                    var event = next.orElseThrow();
                    if (event instanceof TransferEvent.StartBasket basket) selected = selection.includes(mapping.plan(), basket);
                    if (selected && event instanceof TransferEvent.ObjectEvent row && row.object().identity().tid().isPresent()
                            && mapping.rootTable(row.object().type()).uuidIdentity()) {
                        var identity = row.object().identity();
                        var id = identity.tid().orElseThrow().value();
                        if (ids.putIfAbsent(id, identity.currentBasket()) != null) throw new DbException("Duplicate reference OID " + id);
                    }
                }
            }
        }
        return new ReferenceData23(Map.copyOf(ids));
    }

    TransferReader bind(TransferReader source) {
        return new TransferReader(source.transferPlan(), true) {
            @Override public Optional<XtfEncoding> xtfEncoding() { return source.xtfEncoding(); }
            @Override protected Optional<TransferEvent> readEvent(CancellationToken token) {
                return source.readNext(token).map(ReferenceData23.this::bind);
            }
            @Override protected void release() { /* Source belongs to DbTransfer. */ }
        };
    }

    private TransferEvent bind(TransferEvent event) {
        if (!(event instanceof TransferEvent.ObjectEvent row)) return event;
        var identity = row.object().identity();
        var stable = identity.tid().map(TransferIdentity.TransferId::value)
                .filter(tid -> identity.currentBasket().equals(baskets.get(tid))).map(ObjectOid::new);
        var bound = stable.isEmpty() ? identity : new TransferIdentity(identity.currentBasket(), identity.originalBasket(),
                identity.tid(), stable, identity.source());
        var object = new TransferObject(bound, (TransferValue.Structured) bind(row.object().data()));
        return new TransferEvent.ObjectEvent(object, row.operation(), row.consistency());
    }

    private TransferValue bind(TransferValue value) {
        if (value instanceof TransferValue.Reference ref && ref.external()) {
            var target = baskets.get(ref.target().value());
            if (target != null) return new TransferValue.Reference(new ObjectOid(ref.target().value()),
                    ref.targetBasket().or(() -> Optional.of(target)), true, ref.orderPosition(), ref.invalidOrderPosition());
        } else if (value instanceof TransferValue.Structured structure) {
            var values = new LinkedHashMap<SymbolRef, TransferValue>();
            structure.values().forEach((name, field) -> values.put(name, bind(field)));
            return new TransferValue.Structured(structure.type(), values);
        } else if (value instanceof TransferValue.Repeated repeated) {
            return new TransferValue.Repeated(repeated.kind(), repeated.values().stream().map(this::bind).toList());
        }
        return value;
    }
}
