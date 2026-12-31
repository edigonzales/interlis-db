package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.DbMapping.Composition;
import guru.interlis.db.DbMapping.EmbeddedAssociation;
import guru.interlis.db.DbMapping.SecondaryGeometry;
import guru.interlis.db.DbMapping.Table;
import guru.interlis.db.ImportSession.Pending;
import guru.interlis.db.ImportSession.PendingArray;
import guru.interlis.db.ImportSession.PendingRole;
import guru.interlis.db.ImportSession.ReferenceColumn;
import guru.interlis.db.ImportSession.ReferenceReservation;
import guru.interlis.db.ReferenceLookup.StoredObject;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.Modifier;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.RoleSlot;
import guru.interlis.transfer.TopicDescriptor;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferEvent.BasketKind;
import guru.interlis.transfer.TransferEvent.Consistency;
import guru.interlis.transfer.TransferGeometry;
import guru.interlis.transfer.TransferIdentity.BasketId;
import guru.interlis.transfer.TransferIdentity.IdOrigin;
import guru.interlis.transfer.TransferIdentity.ObjectOid;
import guru.interlis.transfer.TransferIdentity.TransferId;
import guru.interlis.transfer.TransferObject;
import guru.interlis.transfer.TransferValue;
import guru.interlis.transfer.TransferValue.Binary;
import guru.interlis.transfer.TransferValue.BooleanValue;
import guru.interlis.transfer.TransferValue.Enumeration;
import guru.interlis.transfer.TransferValue.NumberValue;
import guru.interlis.transfer.TransferValue.Oid;
import guru.interlis.transfer.TransferValue.Reference;
import guru.interlis.transfer.TransferValue.Repeated;
import guru.interlis.transfer.TransferValue.Structured;
import guru.interlis.transfer.TransferValue.Text;
import guru.interlis.transfer.TransferValue.Undefined;
import guru.interlis.transfer.TransferValue.XmlFragment;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static guru.interlis.db.DbScalarValues.bigIntValue;
import static guru.interlis.db.DbScalarValues.integerValue;
import static guru.interlis.db.IdentityMapping.alternativeKey;
import static guru.interlis.db.IdentityMapping.basketOid;
import static guru.interlis.db.IdentityMapping.hasStableBasketOid;
import static guru.interlis.db.IdentityMapping.hasWireOid;
import static guru.interlis.db.IdentityMapping.storedTid;
import static guru.interlis.db.IdentityMapping.uuid;
import static guru.interlis.db.IdentityMapping.withOrderPosition;
import static guru.interlis.db.IdentityMapping.writeExternalTextReference;
import static guru.interlis.db.Ili2dbLayout.BASKET;
import static guru.interlis.db.Ili2dbLayout.T_ILI_TID;
import static guru.interlis.db.ReferenceLookup.ambiguousTarget;

/** One selected basket. Local keys, forward references and object counts never cross its end. */
final class BasketSession {
    private final ImportSession delivery;
    private final Database db;
    private final DbMapping mapping;
    private final CancellationToken token;
    private final long datasetId;
    private final long basketId;
    private final SymbolRef basketTopic;
    private final GeometrySelection basketGeometry;
    private final Map<DbDatasetWrite.ObjectKey, DbDatasetWrite.ExistingObject> existingObjects;
    private long basketObjectCount;
    private final Map<String, StoredObject> objects = new HashMap<>();
    private final Map<String, ReferenceReservation> reservations = new LinkedHashMap<>();
    private final List<Pending> pending = new ArrayList<>();
    private record DeferredLink(TransferObject object, long id) { }
    private final List<DeferredLink> deferredLinks = new ArrayList<>();
    private final List<PendingRole> pendingRoles = new ArrayList<>();
    private final List<PendingArray> pendingArrays = new ArrayList<>();
    private final List<Pending> externalReferences = new ArrayList<>();
    private final List<PendingArray> externalArrays = new ArrayList<>();

    BasketSession(ImportSession delivery, TransferEvent.StartBasket start) throws SQLException {
        this.delivery = delivery;
        db = delivery.db;
        mapping = delivery.mapping;
        token = delivery.token;
        datasetId = delivery.datasetId();
        var topic = mapping.plan().topic(start.topic()).orElseThrow();
        if (!mapping.models().contains(topic.model())
                || start.kind() != BasketKind.FULL || start.consistency() != Consistency.COMPLETE
                || !start.additionalTopics().isEmpty()
                || start.startState().isPresent() || start.endState().isPresent()
                || start.id().origin() != IdOrigin.SOURCE
                || !start.stableOid().equals(basketOid(mapping, topic, start.id()))) {
            throw new DbException("Unsupported basket metadata for " + start.id().value());
        }
        basketTopic = topic.symbol();
        var domainsForBasket = DbDomains.resolve(mapping.plan(), topic, start.domainBindings(), start.id().value());
        basketGeometry = new GeometrySelection(domainsForBasket,
                mapping.crsPair().map(pair -> pair.epsgCodes(topic.symbol())).orElse(Map.of()));
        String domains = DbDomains.format(mapping.plan(), start.domainBindings(), start.id().value());
        if (delivery.updating) {
            if (!delivery.options.importBid() && !hasStableBasketOid(topic)) {
                throw new DbException("Update requires --importBid or a stable basket OID at " + topic.name().declared());
            }
            if (!mapping.storesTransferTids()) requireStableUpdateOids(topic, start.id().value());
            var stored = DbDatasetWrite.findBasket(db, mapping, datasetId, topic, start.id().value(), domainsForBasket);
            if (stored.isPresent()) {
                basketId = stored.getAsLong();
                existingObjects = DbDatasetWrite.readObjects(db, mapping, topic, basketId, token);
                DbDatasetWrite.clearBasketPayload(db, mapping, basketId, token);
                return;
            }
        }
        existingObjects = new LinkedHashMap<>();
        basketId = db.nextId();
        String sql = "INSERT INTO " + db.technicalTable(BASKET)
                + " (" + db.rowId() + ", topic, " + T_ILI_TID
                + ", attachmentkey, dataset, domains) VALUES (?, ?, ?, ?, ?, ?)";
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setLong(1, basketId);
            statement.setString(2, topic.name().declared().toString());
            statement.setString(3, delivery.options.importBid() || IdentityMapping.hasStableBasketOid(topic)
                    ? start.id().value() : null);
            statement.setString(4, delivery.attachmentKey(basketId));
            statement.setLong(5, datasetId);
            statement.setString(6, domains);
            statement.executeUpdate();
        }
    }

    private void requireStableUpdateOids(TopicDescriptor topic, String bid) {
        String context = "Cannot update basket " + bid + " without --create-tid-col because ";
        if (!hasStableBasketOid(topic)) {
            throw new DbException(context + topic.name().declared() + " has no basket OID");
        }
        // UPDATE replaces the complete basket contents, including types absent from the input.
        for (var storage : mapping.objectStorage()) {
            token.throwIfCancellationRequested();
            var object = storage.object();
            if (object.kind() == SymbolKind.CLASS && object.transferable() && storage.root().oidDomain().isEmpty()
                    && object.topic().filter(declared -> mapping.includesTopic(topic.symbol(), declared)).isPresent()) {
                throw new DbException(context + object.name().declared() + " has no stored object OID");
            }
        }
    }

    // A codec can preserve malformed components for diagnostics, but SQL cannot encode them.
    private static void requireEncodable(TransferValue value) {
        switch (value) {
            case TransferValue.Invalid invalid -> throw new DbException(invalid.reason());
            case TransferValue.InvalidGeometry geometry -> {
                for (var part : geometry.parts()) requireEncodable(part.value());
            }
            case TransferValue.InvalidReference reference ->
                    throw new DbException(reference.components().values().iterator().next().reason());
            case TransferValue.Reference reference -> reference.invalidOrderPosition().ifPresent(BasketSession::requireEncodable);
            case TransferValue.Structured structure -> structure.values().values().forEach(BasketSession::requireEncodable);
            case TransferValue.Repeated collection -> collection.values().forEach(BasketSession::requireEncodable);
            default -> { }
        }
    }

    void insertObject(TransferEvent.ObjectEvent event) throws SQLException {
        requireEncodable(event.object().data());
        basketObjectCount++;
        var object = mapping.crsPair().map(pair -> pair.originalObject(event.object())).orElse(event.object());
        object = mapping.translations().toOriginal(object);
        var identity = object.identity();
        if (event.operation().isPresent() || event.consistency() != Consistency.COMPLETE
                || identity.originalBasket().isPresent()) {
            throw new DbException("Unsupported object metadata for " + object.type());
        }
        var storage = mapping.storage(object.type());
        var table = storage.rows().getLast();
        if (mapping.isEmbeddedLink(table)) {
            throw new DbException("Expected an embedded association at " + table.object().name().declared());
        }
        var root = storage.root();
        boolean hasTid = root.carriesObjectId() || storage.object().kind() == SymbolKind.CLASS;
        var sourceTid = identity.tid().filter(value -> value.origin() == IdOrigin.SOURCE).map(TransferId::value);
        var expectedOid = hasWireOid(mapping, root)
                ? sourceTid : Optional.<String>empty();
        if (!identity.oid().map(ObjectOid::value).equals(expectedOid)) {
            throw new DbException("Unsupported object identity for " + table.object().name().declared());
        }
        var tid = sourceTid.map(value -> storedTid(root, value));
        tid.ifPresent(delivery::registerTid);
        if (hasTid && tid.isEmpty()) {
            throw new DbException("Missing source TID");
        }
        if (!hasTid && identity.tid().isPresent()) {
            throw new DbException("Unexpected TID for link " + table.object().name().declared());
        }
        DbDatasetWrite.ExistingObject previous = delivery.updating && tid.isPresent()
                ? existingObjects.remove(new DbDatasetWrite.ObjectKey(mapping.identityFamily(object.type()), tid.orElseThrow()))
                : null;
        if (previous != null && !previous.type().equals(storage)) {
            throw new DbException("Cannot change concrete class for TID " + tid.orElseThrow() + " from "
                    + previous.type().object().name().declared() + " to " + storage.object().name().declared());
        }
        if (delivery.updating && previous == null && root.oidDomain().isPresent()) {
            DbDatasetWrite.checkStableObjectBasket(db, root, datasetId, basketId, tid.orElseThrow());
        }
        var reserved = tid.map(reservations::remove).orElse(null);
        if (reserved == null) reserved = tid.map(delivery::reservation).orElse(null);
        long id = previous != null ? previous.id() : reserved != null ? reserved.id() : db.nextId();
        if (reserved != null || delivery.referenceTargets.contains(object.type())) {
            var target = new StoredObject(id, object.type(), Optional.of(identity.currentBasket()));
            if (reserved != null) {
                for (var source : reserved.references()) {
                    token.throwIfCancellationRequested();
                    delivery.checkReference(source, delivery.mappedInColumn(source.column(), target) ? target : null);
                }
            }
            // Publish the concrete type and ID before binding roles on this object, including self-references.
            objects.put(tid.orElseThrow(), target);
        }
        if (tid.isPresent()) delivery.registerTarget(tid.orElseThrow(), id, object.type(), identity.currentBasket());
        // A mandatory split role cannot be inserted with all branches NULL. Keep the
        // allocated ID and bind the anonymous link once the concrete targets are known.
        if (!hasTid && mapping.requiresConcreteLinkTarget(table)) {
            deferredLinks.add(new DeferredLink(object, id));
            return;
        }
        writeObject(storage, object, id, tid, previous != null);
    }

    private void writeObject(DbMapping.ObjectStorage storage, TransferObject object, long id,
                             Optional<String> tid, boolean update) throws SQLException {
        var identity = object.identity();
        var table = storage.rows().getLast();
        String context = tid.orElseGet(() -> table.object().name().declared() + " T_Id " + id);
        int found = 0;
        for (var part : storage.rows()) {
            token.throwIfCancellationRequested();
            found += writeObjectRow(part, storage.discriminator(), object, id, context, tid, update);
        }
        var compositions = mapping.compositionsForObject(object.type());
        for (var composition : compositions) {
            if (object.value(mapping.compositionValue(composition, object.type()).slot().symbol()).isPresent()) {
                found++;
            }
        }
        var links = mapping.linkFields(object.type());
        for (var association : links) {
            if (object.value(association.role().symbol()).isPresent()) found++;
        }
        if (found != object.data().values().size()) {
            throw new DbException("Object " + context + " contains a field without a stored mapping");
        }
        insertCompositions(object.data(), compositions, id, context, identity.currentBasket());
        for (var association : links) {
            var value = object.value(association.role().symbol()).orElse(null);
            if (value != null && value != Undefined.INSTANCE) {
                insertLink(association, id, context, identity.currentBasket(), value);
            }
        }
    }

    private int writeObjectRow(Table table, String concreteName, TransferObject object, long id, String context,
                               Optional<String> tid, boolean update) throws SQLException {
        boolean link = table.object().kind() == SymbolKind.ASSOCIATION;
        var statement = delivery.statements.row(table, update);
        int index = 1;
        if (!update) statement.setLong(index++, id);
        index = bindBasketAndMetadata(statement, index, update);
        if (table.hasDiscriminator()) {
            statement.setString(index++, concreteName);
        }
        if (table.hasTidColumn()) {
            if (table.uuidIdentity()) {
                db.values().bindUuid(statement, index++, uuid(tid.orElseThrow(), context));
            } else {
                statement.setString(index++, update || delivery.options.importTid() || table.oidDomain().isPresent()
                        || table.storesTransferTid() && !mapping.storesTransferTids()
                        || DbMapping.concreteOidDomain(mapping.plan(), mapping.plan().object(object.type()).orElseThrow()).isPresent()
                        ? tid.orElseThrow() : null);
            }
        }
        var found = new HashSet<SymbolRef>();
        var extendedFields = mapping.extendedFields(object.type());
        for (var column : table.columns()) {
            var slot = column.slot().symbol();
            var effective = extendedFields.getOrDefault(slot, slot);
            column = mapping.effectiveEnumeration(column, effective);
            var value = basketGeometry.active(column) && mapping.applies(column, object.type())
                    ? object.value(effective)
                    : Optional.<TransferValue>empty();
            if (value.isPresent()) found.add(slot);
            var payload = value.filter(val -> val != Undefined.INSTANCE).orElse(null);
            if (link && column.slot() instanceof RoleSlot && !(payload instanceof Reference)) {
                throw new DbException("Missing link endpoint at " + column.slot().name().declared());
            }
            if (!link && column.slot() instanceof RoleSlot role && payload instanceof Structured embedded) {
                var reference = embedded.value(role.symbol()).orElse(null);
                if (embedded.values().size() != 1 || !(reference instanceof Reference)
                        || role.role().owner().filter(embedded.type().symbol()::equals).isEmpty()) {
                    throw new DbException("Unsupported embedded association payload at " + role.name().declared());
                }
                payload = reference;
            }
            if (!effective.equals(slot) && column.enumText().isPresent()) {
                String label = column.enumText().orElseThrow().label(payload, mapping.extendedEnumLabels(effective));
                index = bindScalar(statement, index, column, payload, label);
            } else {
                index = bindColumn(statement, index, table, column, id, context, object.identity().currentBasket(), payload);
            }
        }
        if (update) {
            statement.setLong(index++, id);
            statement.setLong(index, basketId);
        }
        delivery.statements.write(statement, context + " in " + table.name());
        writeSecondaryGeometries(table, object.data(), id, context, update, found);
        writeDirectCollections(table, object.data(), id, context, object.identity().currentBasket(), found);
        return found.size();
    }

    private void writeDirectCollections(Table table, Structured owner, long id, String context, BasketId basket,
                                        Set<SymbolRef> found) throws SQLException {
        var extended = mapping.extendedFields(owner.type());
        for (var collection : table.directCollections()) {
            var element = collection.element();
            if (!mapping.applies(element, owner.type())) continue;
            var slot = element.slot().symbol();
            var value = owner.value(extended.getOrDefault(slot, slot)).orElse(null);
            if (value == null) continue;
            found.add(slot);
            if (value == Undefined.INSTANCE) continue;
            if (!(value instanceof Repeated repeated) || repeated.kind() != collection.kind()) {
                throw new DbException("Expected a " + collection.kind() + " at " + element.slot().name().declared());
            }
            var statement = delivery.statements.collection(collection);
            long sequence = 0;
            for (var item : repeated.values()) {
                token.throwIfCancellationRequested();
                long rowId = db.nextId();
                statement.setLong(1, rowId);
                int index = bindBasketAndMetadata(statement, 2, false);
                statement.setLong(index++, sequence++);
                statement.setLong(index++, id);
                for (var column : collection.columns()) {
                    if (column.kind() == DbMapping.Kind.REFERENCE) {
                        var source = new ReferenceColumn(collection.table(), column);
                        Long targetId = referenceId(source, rowId, context, basket,
                                (Reference) item, mapping.referenceBinding(column).forward(), column.external());
                        index = mapping.referenceBinding(column).bind(statement, index, targetId, Optional.empty());
                    } else {
                        index = bindScalar(statement, index, column, item);
                    }
                }
                statement.executeUpdate();
            }
        }
    }

    private void writeSecondaryGeometries(Table table, Structured data, long id, String context, boolean update,
                                          Set<SymbolRef> found) throws SQLException {
        for (var geometry : table.secondaryGeometries()) {
            token.throwIfCancellationRequested();
            var column = geometry.column();
            if (!mapping.applies(column, data.type())) continue;
            var slot = column.slot().symbol();
            var value = basketGeometry.active(column) ? data.value(slot) : Optional.<TransferValue>empty();
            if (value.isPresent()) found.add(slot);
            var item = unwrapSingleCollection(column, value.orElse(null), context);
            var stored = storedGeometry(column, item == Undefined.INSTANCE ? null : item, context);
            writeSecondaryGeometry(geometry, stored, id, context, update);
        }
    }

    private void writeSecondaryGeometry(SecondaryGeometry geometry, TransferGeometry value, long id,
                                        String context, boolean update) throws SQLException {
        var statement = delivery.statements.geometry(geometry, update);
        int index = db.geometry().bindGeometry(statement, 1, geometry.table(), geometry.column(), value);
        index = delivery.bindRowMetadata(statement, index, update);
        statement.setLong(index++, id);
        if (mapping.hasBasketColumn()) statement.setLong(index, basketId);
        if (statement.executeUpdate() != 1) {
            throw new DbException("Missing or basket-mismatched secondary geometry row for "
                    + geometry.column().slot().name().declared() + " of object " + context);
        }
    }

    private void insertLink(EmbeddedAssociation association, long ownerId, String ownerTid,
                            BasketId basket, TransferValue value) throws SQLException {
        String context = ownerTid + "." + association.role().name().declared();
        var role = association.role().symbol();
        var fields = switch (value) {
            case Reference reference -> Map.<SymbolRef, TransferValue>of(role, reference);
            case Structured link when mapping.isAssignableTo(link.type(), association.object().symbol()) -> link.values();
            default -> throw new DbException("Unsupported embedded association payload at " + context);
        };
        if (!(fields.get(role) instanceof Reference target)) {
            throw new DbException("Missing link endpoint at " + context);
        }
        long id = db.nextId();
        var type = value instanceof Structured payload ? payload.type() : association.object().symbol();
        var link = new Structured(type, fields);
        var actual = mapping.storage(type);
        var found = new HashSet<SymbolRef>();
        for (var table : actual.rows()) {
            var statement = delivery.statements.row(table, false);
            statement.setLong(1, id);
            int index = bindBasketAndMetadata(statement, 2, false);
            if (table.hasDiscriminator()) statement.setString(index++, actual.discriminator());
            for (var column : table.columns()) {
                var field = column.slot().symbol();
                if (field.equals(association.ownerRole().slot().symbol())) {
                    index = mapping.referenceBinding(column).bind(statement, index, ownerId, target.orderPosition());
                } else {
                    var payload = fields.get(field);
                    if (payload != null) found.add(field);
                    if (field.equals(role) && association.ordered() && target.orderPosition().isPresent()) {
                        payload = withOrderPosition(target, Optional.empty());
                    }
                    index = bindColumn(statement, index, table, column, id, context, basket,
                            payload == Undefined.INSTANCE ? null : payload);
                }
            }
            statement.executeUpdate();
            writeSecondaryGeometries(table, link, id, context, false, found);
            writeDirectCollections(table, link, id, context, basket, found);
        }
        var compositions = mapping.compositionsForObject(link.type());
        for (var composition : compositions) {
            var slot = mapping.compositionValue(composition, link.type()).slot().symbol();
            if (fields.containsKey(slot)) found.add(slot);
        }
        if (found.size() != fields.size()) {
            throw new DbException("Embedded association contains a field without a stored mapping at " + context);
        }
        insertCompositions(link, compositions, id, context, basket);
    }

    private void insertCompositions(Structured parent, List<Composition> compositions, long ownerId,
                                    String ownerTid, BasketId basket) throws SQLException {
        for (var composition : compositions) {
            var binding = mapping.compositionValue(composition, parent.type());
            var value = parent.value(binding.slot().symbol()).orElse(null);
            if (value != null && value != Undefined.INSTANCE) {
                insertStructures(composition, binding, ownerId, ownerTid, basket, value);
            }
        }
    }

    private void insertStructures(Composition composition, DbMapping.CompositionValue binding, long ownerId,
                                  String ownerTid, BasketId basket, TransferValue value) throws SQLException {
        var collectionKind = composition.collectionKind();
        if (collectionKind.isPresent()) {
            var kind = collectionKind.orElseThrow();
            if (!(value instanceof Repeated collection) || collection.kind() != kind) {
                throw new DbException("Expected a structure " + kind + " at " + binding.slot().name().declared());
            }
            int sequence = 0;
            for (var child : collection.values()) {
                insertStructure(composition, binding, ownerId, ownerTid, basket, sequence++, child);
            }
        } else {
            insertStructure(composition, binding, ownerId, ownerTid, basket, 0, value);
        }
    }

    private void insertStructure(Composition composition, DbMapping.CompositionValue binding, long ownerId,
                                 String ownerTid, BasketId basket, int sequence, TransferValue value) throws SQLException {
        token.throwIfCancellationRequested();
        if (!(value instanceof Structured structure)) {
            throw new DbException("Cannot encode structure type at " + binding.slot().name().declared());
        }
        var actual = mapping.storage(structure.type());
        var chain = actual.rows();
        if (actual.object().modifiers().contains(Modifier.ABSTRACT)
                || !mapping.acceptsStructure(binding, actual.object(), basketTopic)) {
            throw new DbException("Cannot encode structure type " + actual.discriminator() + " at "
                    + binding.slot().name().declared());
        }
        var table = actual.root();
        var column = mapping.compositionColumns(composition).stream()
                .filter(candidate -> candidate.childRoot().equals(table.object().symbol())).findFirst()
                .orElseThrow(() -> new DbException("Missing structure owner column in " + table.name() + " for "
                        + binding.slot().name().declared()));
        var statement = delivery.statements.structure(table, column);
        long id = db.nextId();
        statement.setLong(1, id);
        int index = bindBasketAndMetadata(statement, 2, false);
        if (table.hasDiscriminator()) statement.setString(index++, actual.discriminator());
        if (table.hasTidColumn()) statement.setNull(index++, table.uuidIdentity() ? Types.OTHER : Types.VARCHAR);
        statement.setInt(index++, sequence);
        statement.setLong(index++, ownerId);
        int found = writeStructureRow(statement, index, table, structure, id, ownerTid, basket);
        for (var part : chain) {
            if (!part.subtype()) continue;
            token.throwIfCancellationRequested();
            var fragment = delivery.statements.row(part, false);
            fragment.setLong(1, id);
            found += writeStructureRow(fragment, bindBasketAndMetadata(fragment, 2, false),
                    part, structure, id, ownerTid, basket);
        }
        var compositions = mapping.compositionsForObject(structure.type());
        for (var nested : compositions) {
            if (structure.value(nested.slot().symbol()).isPresent()) found++;
        }
        if (found != structure.values().size()) {
            throw new DbException("Structure contains a field without a stored mapping at "
                    + composition.slot().name().declared());
        }
        insertCompositions(structure, compositions, id, ownerTid, basket);
    }

    private int writeStructureRow(PreparedStatement statement, int index, Table table, Structured structure,
                                  long id, String ownerTid, BasketId basket) throws SQLException {
        var found = new HashSet<SymbolRef>();
        for (var column : table.columns()) {
            var slot = column.slot().symbol();
            var effective = mapping.extendedFields(structure.type()).getOrDefault(slot, slot);
            column = mapping.effectiveEnumeration(column, effective);
            var field = basketGeometry.active(column) && mapping.applies(column, structure.type())
                    ? structure.value(effective) : Optional.<TransferValue>empty();
            if (field.isPresent()) found.add(column.slot().symbol());
            var payload = field.filter(item -> item != Undefined.INSTANCE).orElse(null);
            index = bindColumn(statement, index, table, column, id, ownerTid, basket, payload);
        }
        statement.executeUpdate();
        writeSecondaryGeometries(table, structure, id, ownerTid, false, found);
        writeDirectCollections(table, structure, id, ownerTid, basket, found);
        return found.size();
    }

    private int bindBasketAndMetadata(PreparedStatement statement, int index, boolean update) throws SQLException {
        if (mapping.hasBasketColumn()) statement.setLong(index++, basketId);
        return delivery.bindRowMetadata(statement, index, update);
    }

    private int bindValue(PreparedStatement statement, int index, Table table, Column column, TransferValue value)
            throws SQLException {
        if (column.kind().geometry()) {
            return db.geometry().bindGeometry(statement, index, table.name(), column, (TransferGeometry) value);
        }
        return bindScalar(statement, index, column, value);
    }

    private int bindScalar(PreparedStatement statement, int index, Column column, TransferValue value)
            throws SQLException {
        return bindScalar(statement, index, column, value, column.enumText().map(text -> text.label(value)).orElse(null));
    }

    private int bindScalar(PreparedStatement statement, int index, Column column, TransferValue value, String label)
            throws SQLException {
        int next = index + 1;
        if (column.enumText().isPresent()) statement.setString(next++, label);
        if (value == null || value == Undefined.INSTANCE) {
            statement.setNull(index, Types.NULL);
            return next;
        }
        if (column.scalarText(mapping.schemaOptions())) {
            String text = DbScalarText.write(value);
            if (!delivery.options.rawScalarText()) DbScalarText.temporalLexeme(column.kind(), text, column.slot().name().declared().toString());
            statement.setString(index, text);
            return next;
        }
        switch (column.kind()) {
            case TEXT, FORMATTED -> statement.setString(index, ((Text) value).value());
            case OID_TEXT -> statement.setString(index, ((Oid) value).lexeme());
            case CLASS_NAME, ATTRIBUTE_PATH -> statement.setString(index, DbScalarText.write(value));
            case BINARY -> statement.setBytes(index, ((Binary) value).bytes());
            case XML -> db.values().bindXml(statement, index, (XmlFragment) value);
            case UUID -> db.values().bindUuid(statement, index,
                    uuid(((Oid) value).lexeme(), column.slot().name().declared().toString()));
            case BOOLEAN -> statement.setBoolean(index, ((BooleanValue) value).value());
            case ENUMERATION -> {
                var enumeration = (Enumeration) value;
                if (column.enumeration().isPresent()) {
                    statement.setLong(index, column.enumeration().orElseThrow().number(enumeration,
                            column.slot().name().declared().toString()));
                } else {
                    statement.setString(index, String.join(".", enumeration.path()));
                }
            }
            case INTEGER -> statement.setInt(index, integerValue((NumberValue) value, column.slot().name().declared().toString()));
            case BIGINT -> statement.setLong(index, bigIntValue((NumberValue) value, column.slot().name().declared().toString()));
            case DECIMAL -> db.values().bindDecimal(statement, index, (NumberValue) value, column.slot().name().declared().toString());
            case DATE -> db.values().bindDate(statement, index, (Text) value, column.slot().name().declared().toString());
            case TIME -> db.values().bindTime(statement, index, (Text) value, column.slot().name().declared().toString());
            case DATETIME -> db.values().bindTimestamp(statement, index, (Text) value,
                    column.slot().name().declared().toString(), delivery.options.legacyTimestamp());
            case REFERENCE_TEXT -> statement.setString(index, writeExternalTextReference(mapping,
                    column.target().orElseThrow(), (Reference) value, column.slot().name().declared().toString()));
            case POINT, POLYLINE, SURFACE, MULTIPOINT, MULTICURVE, MULTISURFACE, REFERENCE ->
                    throw new DbException("Unsupported value for " + column.slot().name().declared());
        }
        return next;
    }

    private TransferValue unwrapSingleCollection(Column column, TransferValue value, String context) {
        var single = mapping.singleCollection(column);
        if (single != null && value != null && value != Undefined.INSTANCE) {
            if (!(value instanceof Repeated repeated) || repeated.kind() != single || repeated.values().size() > 1) {
                throw new DbException("Expected at most one " + single + " element in " + context
                        + " at " + column.slot().name().declared());
            }
            value = repeated.values().isEmpty() ? null : repeated.values().getFirst();
        }
        return value;
    }

    private int bindColumn(PreparedStatement statement, int index, Table table, Column column, long id,
                           String context, BasketId basket, TransferValue value) throws SQLException {
        value = unwrapSingleCollection(column, value, context);
        if (column.kind().geometry()) value = storedGeometry(column, value, context);
        if (column.expandedStructure().isPresent()) {
            var expanded = column.expandedStructure().orElseThrow();
            String path = column.slot().name().declared() + " of object " + context;
            if (expanded.direct()) {
                var items = expanded.items(value, path);
                for (int position = 0; position < expanded.groups().size(); position++) {
                    var field = expanded.groups().get(position).fields().getFirst();
                    var element = position < items.size() ? items.get(position) : null;
                    index = bindColumn(statement, index, table, field, id, context, basket, element);
                }
                return index;
            }
            return bindExpanded(statement, index, expanded, value, path);
        }
        if (column.jsonValue().isPresent()) {
            statement.setString(index, column.jsonValue().orElseThrow().encode(value,
                    column.slot().name().declared() + " of object " + context));
            return index + 1;
        }
        if (column.array().isPresent()) {
            var array = column.array().orElseThrow();
            String path = column.slot().name().declared() + " of object " + context;
            var values = array.disassemble(value, path);
            if (!values.isEmpty() && array.directText(mapping.schemaOptions())) {
                statement.setString(index, array.singleText(values, db.profile(), path));
            } else if (array.idTarget().isPresent() && !values.isEmpty()) {
                var target = mapping.table(array.target().orElseThrow());
                var references = new ArrayList<Reference>(values.size());
                for (var item : values) {
                    token.throwIfCancellationRequested();
                    var reference = (Reference) item;
                    if (reference.external() != array.external() || reference.orderPosition().isPresent()
                            || (!array.external() && reference.targetBasket().filter(bid -> !bid.value().equals(basket.value())).isPresent())
                            || (reference.target() instanceof ObjectOid) != hasWireOid(mapping, target)) {
                        throw new DbException("Unsupported array reference at " + path);
                    }
                    references.add(reference);
                }
                var patches = array.external() ? externalArrays : pendingArrays;
                patches.add(new PendingArray(new ReferenceColumn(table.name(), column), id, path, references));
                db.values().bindArray(statement, index, array, List.of(), path);
            } else if (array.kind() == DbMapping.Kind.REFERENCE_TEXT) {
                var texts = new ArrayList<Object>(values.size());
                for (var item : values) {
                    token.throwIfCancellationRequested();
                    texts.add(writeExternalTextReference(mapping, array.target().orElseThrow(), (Reference) item, path));
                }
                db.values().bindArray(statement, index, array, texts, path);
            } else {
                db.values().bindArray(statement, index, array, values, path);
            }
            return index + 1;
        }
        if (column.textExpansion().isPresent()) {
            for (var text : column.textExpansion().orElseThrow().disassemble(value, column.slot().name().declared()
                    + " of object " + context)) {
                statement.setString(index++, text);
            }
            return index;
        }
        if (column.catalogueReference().isPresent() && value != null && value != Undefined.INSTANCE) {
            var binding = column.catalogueReference().orElseThrow();
            if (!(value instanceof Structured structure) || !binding.structure().equals(structure.type())
                    || structure.values().keySet().stream().anyMatch(field -> !binding.field().symbol().equals(field))) {
                throw new DbException("Unsupported catalogue reference in " + context + " at " + column.slot().name().declared());
            }
            value = structure.values().get(binding.field().symbol());
        }
        if (column.kind() != DbMapping.Kind.REFERENCE) return bindValue(statement, index, table, column, value);
        var binding = mapping.referenceBinding(column);
        if (value == null || value == Undefined.INSTANCE) return binding.bind(statement, index, null, Optional.empty());
        if (!(value instanceof Reference reference)) {
            throw new DbException("Unsupported value for " + column.slot().name().declared());
        }
        Long targetId = referenceId(table, column, id, context, basket, reference);
        return binding.bind(statement, index, targetId, reference.orderPosition());
    }

    private int bindExpanded(PreparedStatement statement, int index, DbExpandedStructure expanded,
                             TransferValue value, String context) throws SQLException {
        var items = expanded.items(value, context);
        for (int position = 0; position < expanded.groups().size(); position++) {
            var group = expanded.groups().get(position);
            var element = position < items.size() ? items.get(position) : null;
            var item = element == null ? null : expanded.checked(element, context);
            statement.setString(index++, item == null ? null : expanded.typeName());
            for (var field : group.fields()) {
                var fieldValue = item == null ? null : item.values().get(field.slot().symbol());
                index = field.expandedStructure().isPresent()
                        ? bindExpanded(statement, index, field.expandedStructure().orElseThrow(), fieldValue,
                                group.path() + "." + field.slot().name().declared().last())
                        : bindScalar(statement, index, field, fieldValue);
            }
        }
        return index;
    }

    private Long referenceId(Table table, Column column, long id, String tid, BasketId basket,
                             Reference reference) throws SQLException {
        if (column.slot() instanceof RoleSlot role && role.role().targets().size() > 1) {
            if (reference.external() || reference.orderPosition().isPresent()
                    || reference.targetBasket().filter(target -> !target.value().equals(basket.value())).isPresent()) {
                throw new DbException("Unsupported reference in " + tid + " at " + role.name().declared());
            }
            if (table.column(role.symbol()).equals(column)) {
                pendingRoles.add(new PendingRole(table, role, id, tid, reference));
            }
            return null;
        }
        boolean resolveFromFinalDatabase = column.external() && mapping.singleCollection(column) != null;
        return referenceId(new ReferenceColumn(table.name(), column), id, tid, basket, reference,
                mapping.referenceBinding(column).forward(), resolveFromFinalDatabase);
    }

    private Long referenceId(ReferenceColumn source, long id, String tid, BasketId basket, Reference reference,
                             ReferenceBinding.Forward forward, boolean resolveFromFinalDatabase) throws SQLException {
        var column = source.column();
        boolean external = column.external();
        var root = mapping.referenceRoot(column);
        if (reference.external() != external
                || (!external && reference.targetBasket().filter(target -> !target.value().equals(basket.value())).isPresent())
                || (reference.target() instanceof ObjectOid) != hasWireOid(mapping, root)) {
            throw new DbException("Unsupported reference in " + tid + " at " + column.slot().name().declared());
        }
        String targetTid = storedTid(root, reference.target().value());
        var patch = new Pending(source, id, tid, targetTid, reference.targetBasket(), resolveFromFinalDatabase);
        if (external && forward != ReferenceBinding.Forward.PATCH_NULL && forward != ReferenceBinding.Forward.REJECT) {
            return delivery.requiredExternal(patch, forward, reservations.get(targetTid));
        }
        var target = resolveFromFinalDatabase ? null
                : external ? delivery.externalTarget(targetTid) : objects.get(targetTid);
        if (target == null && forward != ReferenceBinding.Forward.PATCH_NULL) {
            if (forward == ReferenceBinding.Forward.REJECT) {
                throw new DbException("Cannot resolve required reference before insert at " + column.slot().name().declared());
            }
            return reserveReferenceTarget(patch, forward);
        }
        if (target == null) {
            if (external) {
                externalReferences.add(patch);
            } else {
                pending.add(patch);
            }
        } else {
            delivery.checkReference(patch, target);
        }
        return target != null && delivery.mappedInColumn(column, target) ? target.id() : null;
    }

    private long reserveReferenceTarget(Pending source, ReferenceBinding.Forward forward) throws SQLException {
        var family = mapping.identityFamily(source.column().targetRelation());
        var previous = existingObjects.get(new DbDatasetWrite.ObjectKey(family, source.targetTid()));
        if (forward == ReferenceBinding.Forward.EXISTING_KEY && previous == null) {
            throw new DbException("Immediate foreign key requires an existing target " + source.targetTid()
                    + " at " + source.column().slot().name().declared());
        }
        var reserved = reservations.get(source.targetTid());
        if (reserved == null) {
            reserved = delivery.reservation(source.targetTid());
            if (reserved == null) reserved = new ReferenceReservation(previous == null ? db.nextId() : previous.id(), new ArrayList<>());
            reservations.put(source.targetTid(), reserved);
        }
        reserved.references().add(source);
        return reserved.id();
    }

    private void patchAlternativeRoles() throws SQLException {
        for (var patch : pendingRoles) {
            token.throwIfCancellationRequested();
            var ref = patch.reference();
            String tid = ref.target().value();
            Column selected = null;
            StoredObject target = null;
            for (var column : patch.table().columns()) {
                if (!column.slot().symbol().equals(patch.role().symbol())) continue;
                var root = mapping.referenceRoot(column);
                var candidate = objects.get(alternativeKey(root, tid));
                if (candidate == null || (ref.target() instanceof ObjectOid) != hasWireOid(mapping, root)
                        || !mapping.isAssignableTo(candidate.type(), column.target().orElseThrow())
                        || !delivery.mappedInColumn(column, candidate)) continue;
                if (selected != null) throw ambiguousTarget(tid, patch.role().name().declared().toString());
                selected = column;
                target = candidate;
            }
            if (selected == null) {
                throw new DbException("Cannot encode reference from " + patch.objectTid() + " at "
                        + patch.role().name().declared() + " to " + tid + " as an ID in an alternative target table in this basket");
            }
            delivery.patchReference(new ReferenceColumn(patch.table().name(), selected), target, patch.objectId(), patch.objectTid());
        }
    }

    private TransferGeometry storedGeometry(Column column, TransferValue value, String context) {
        if (column.wrappedGeometry().isPresent()) {
            return column.wrappedGeometry().orElseThrow().unwrap(value, delivery.options.ili2db(), column.slot().name().declared() + " of object " + context);
        }
        return (TransferGeometry) value;
    }

    void finish(long importRunId) throws SQLException {
        for (var link : deferredLinks) {
            writeObject(mapping.storage(link.object().type()), link.object(), link.id(), Optional.empty(), false);
        }
        delivery.statements.flush();
        if (!reservations.isEmpty()) delivery.checkReference(reservations.values().iterator().next().references().getFirst(), null);
        delivery.patchReferences(pending, objects);
        patchAlternativeRoles();
        delivery.patchArrayReferences(pendingArrays, objects);
        delivery.completeBasket(basketId, basketObjectCount, importRunId, existingObjects, externalReferences, externalArrays);
    }
}
