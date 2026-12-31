package guru.interlis.db;

import guru.interlis.db.DbMapping.Composition;
import guru.interlis.db.DbMapping.CompositionColumn;
import guru.interlis.db.DbMapping.DirectCollection;
import guru.interlis.db.DbMapping.EmbeddedAssociation;
import guru.interlis.db.DbMapping.Table;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.ModelSymbol;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TopicDescriptor;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferEvent.BasketKind;
import guru.interlis.transfer.TransferEvent.Consistency;
import guru.interlis.transfer.TransferIdentity.BasketId;
import guru.interlis.transfer.TransferIdentity.IdOrigin;
import guru.interlis.transfer.TransferObject;
import guru.interlis.transfer.TransferValue;
import guru.interlis.transfer.TransferValue.Reference;
import guru.interlis.transfer.TransferValue.Repeated;
import guru.interlis.transfer.TransferValue.Structured;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static guru.interlis.db.Database.closeStatements;
import static guru.interlis.db.Database.quote;
import static guru.interlis.db.IdentityMapping.basketOid;
import static guru.interlis.db.IdentityMapping.hasStableBasketOid;
import static guru.interlis.db.IdentityMapping.identifier;
import static guru.interlis.db.IdentityMapping.objectIdentity;
import static guru.interlis.db.IdentityMapping.storedBid;
import static guru.interlis.db.IdentityMapping.withOrderPosition;
import static guru.interlis.db.Ili2dbLayout.BASKET;
import static guru.interlis.db.Ili2dbLayout.T_BASKET;
import static guru.interlis.db.Ili2dbLayout.T_ILI_TID;
import static guru.interlis.db.Ili2dbLayout.T_SEQ;
import static guru.interlis.db.Ili2dbLayout.T_TYPE;
import static guru.interlis.db.JdbcIdentity.basketField;
import static guru.interlis.db.JdbcIdentity.topicNames;

/** Stream the selected rows as SDK events under the caller's read transaction. No destination or file ownership. */
final class DbEventSource {
    private final Database db;
    private final DbMapping mapping;
    private final CancellationToken token;
    private final TransferReceiver receiver;
    private final ReadProjection layout;
    private final RowValues decoder;
    private final boolean compatibilityExport;

    DbEventSource(Database db, DbMapping mapping, TransferReceiver receiver, CancellationToken token) throws SQLException {
        this(db, mapping, receiver, token, DatabaseCommand.IdPolicy.NATIVE);
    }

    DbEventSource(Database db, DbMapping mapping, TransferReceiver receiver, CancellationToken token,
                  DatabaseCommand.IdPolicy ids) throws SQLException {
        token.throwIfCancellationRequested();
        this.db = db;
        this.mapping = mapping;
        this.receiver = receiver;
        compatibilityExport = ids != DatabaseCommand.IdPolicy.NATIVE;
        this.token = token;
        layout = ReadProjection.prepare(db, mapping, token, ids);
        decoder = new RowValues(db, mapping, layout, token);
    }

    // The object tag is at depth four. Each structure adds an attribute tag and its value tag.
    private static final int MAX_STRUCTURE_DEPTH = (128 - 4) / 2;

    void emit(List<String> requestedModels, List<String> datasets, List<String> bids,
              List<String> requestedTopics, List<String> outputModels) throws SQLException {
        emit(requestedModels, datasets, bids, requestedTopics, outputModels, null, null);
    }

    void emit(List<String> requestedModels, List<String> datasets, List<String> bids,
              List<String> requestedTopics, List<String> outputModels, String domains, String crsModel) throws SQLException {
        token.throwIfCancellationRequested();
        var plan = mapping.plan();
        if (crsModel != null) {
            if (mapping.crsPair().filter(pair -> pair.assignment().names().contains(crsModel)).isEmpty()) {
                throw new DbException("Unknown --exportCrsModels target: " + crsModel);
            }
            // 5.5.2 projects the basket, but keeps both selected 2.3 models in the transfer header.
            outputModels = List.of(crsModel);
        }
        if (domains != null && mapping.version() != LanguageVersion.ILI24) throw new DbException("--domains requires INTERLIS 2.4");
        var output = outputModels.stream().map(name -> plan.models().stream()
                .filter(model -> model.name().declared().last().equals(name)).findFirst().orElseThrow().symbol()).toList();
        if (!mapping.hasBasketColumn()) {
            checkStructureOwners(db, mapping, ExportBaskets.UNPARTITIONED, token);
            checkLinkOwners(db, mapping, ExportBaskets.UNPARTITIONED, token);
            var topics = plan.topics().stream().filter(topic -> mapping.models().contains(topic.model()))
                    .filter(topic -> !topic.abstractTopic()).map(topic -> exportTopic(mapping, topic, output, crsModel)).toList();
            var exported = topics.stream().map(topic -> topic.output().model()).collect(Collectors.toSet());
            startTransfer(crsModel == null ? output : List.of(), exported);
            for (var topic : topics) {
                var bid = new BasketId(layout.basket(topic.stored()), IdOrigin.SYNTHETIC);
                emitBasket(topic, 0, bid, DbDomains.read(plan, topic.stored(), domains, bid.value()));
            }
            receiver.accept(new TransferEvent.EndTransfer());
            return;
        }
        var topics = plan.topics().stream().filter(topic -> mapping.models().contains(topic.model()))
                .collect(Collectors.toMap(topic -> topic.name().declared().toString(), Function.identity()));
        ExportBaskets selection;
        if (!requestedTopics.isEmpty()) {
            for (var name : requestedTopics) {
                if (!topics.containsKey(name)) throw new DbException("Unknown topic in the selected models: " + name);
            }
            selection = ExportBaskets.byValues("topic", requestedTopics);
        } else if (!bids.isEmpty()) {
            selection = ExportBaskets.byValues(T_ILI_TID, bids);
        } else if (!datasets.isEmpty()) {
            var datasetIds = new ArrayList<Long>();
            for (String dataset : datasets) {
                token.throwIfCancellationRequested();
                datasetIds.add(DbDatasetWrite.findDataset(db, dataset)
                        .orElseThrow(() -> new DbException("Dataset does not exist: " + dataset)));
            }
            selection = ExportBaskets.byValues("dataset", datasetIds);
        } else {
            var modelNames = mapping.crsPair().isPresent() ? requestedModels : mapping.models().stream()
                    .map(ref -> plan.model(ref).orElseThrow().name().declared().last()).toList();
            selection = ExportBaskets.byModels(modelNames);
        }
        var selectedNames = requestedTopics.isEmpty() ? selectedBasketTopics(db, selection, bids, token) : requestedTopics;
        var selectedTopics = new HashMap<String, ExportTopic>();
        for (var name : selectedNames) {
            var stored = requestedTopics.isEmpty() ? selectedTopic(topics, name) : topics.get(name);
            selectedTopics.put(name, exportTopic(mapping, stored, output, crsModel));
        }
        if (selectedTopics.isEmpty()) {
            throw new DbException(!datasets.isEmpty() ? "Dataset has no baskets: " + String.join(", ", datasets)
                    : "No baskets in the selected models: " + String.join(", ", requestedModels));
        }
        var exported = selectedTopics.values().stream().map(topic -> topic.output().model()).collect(Collectors.toSet());
        checkStructureOwners(db, mapping, selection, token);
        checkLinkOwners(db, mapping, selection, token);
        checkHierarchyTopics(db, mapping, selection, token);
        ExternalExportReferences.check(db, mapping, selection, token);
        String sql = "SELECT " + db.rowId() + ", topic, " + T_ILI_TID + ", domains FROM export_baskets ORDER BY " + db.rowId();
        try (var statement = selection.prepare(db, sql)) {
            db.fetchInPages(statement);
            try (var rows = statement.executeQuery()) {
                startTransfer(crsModel == null ? output : List.of(), exported);
                var emittedBids = new HashSet<String>();
                while (rows.next()) {
                    token.throwIfCancellationRequested();
                    var topicName = rows.getString(2);
                    var stored = selectedTopic(topics, topicName);
                    var topic = selectedTopics.get(topicName);
                    String storedDomains = rows.getString(4);
                    long basketId = rows.getLong(1);
                    var storedBid = storedBid(rows.getString(3));
                    if (storedBid.isEmpty() && hasStableBasketOid(stored)) {
                        throw new DbException("Missing stable basket OID in " + topicName + " (SQL ID " + basketId + ")");
                    }
                    var bid = storedBid.map(value -> new BasketId(value, IdOrigin.SOURCE))
                            .orElseGet(() -> new BasketId(Long.toString(basketId), IdOrigin.SYNTHETIC));
                    // ili2db uses the decimal row ID for a missing BID. Reject collisions even without a writer.
                    if (!emittedBids.add(bid.value())) throw new DbException("Duplicate basket ID " + bid.value());
                    var bindings = DbDomains.read(plan, stored, domains == null ? storedDomains : domains, bid.value());
                    if (domains != null && storedDomains != null && !storedDomains.isBlank()) {
                        DbDomains.read(plan, stored, storedDomains, bid.value());
                    }
                    emitBasket(topic, basketId, bid, bindings);
                }
            }
        }
        receiver.accept(new TransferEvent.EndTransfer());
    }

    private static Set<String> selectedBasketTopics(Database db, ExportBaskets selection, List<String> bids,
                                                    CancellationToken token) throws SQLException {
        Set<String> selectedNames = new LinkedHashSet<>();
        var missing = new LinkedHashSet<>(bids);
        String modelQuery = bids.isEmpty() ? "SELECT DISTINCT topic FROM export_baskets"
                : "SELECT topic, " + T_ILI_TID + " FROM export_baskets ORDER BY " + db.rowId();
        try (var statement = selection.prepare(db, modelQuery)) {
            db.fetchInPages(statement);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    token.throwIfCancellationRequested();
                    if (!bids.isEmpty() && !missing.remove(rows.getString(2))) {
                        throw new DbException("Ambiguous basket BID: " + rows.getString(2));
                    }
                    selectedNames.add(rows.getString(1));
                }
            }
        }
        if (!missing.isEmpty()) throw new DbException("Basket does not exist: " + missing.getFirst());
        return selectedNames;
    }

    private void startTransfer(List<SymbolRef> output, Set<SymbolRef> exported) throws SQLException {
        var plan = mapping.plan();
        boolean ili23 = mapping.version() == LanguageVersion.ILI23;
        var header = output.isEmpty() ? mapping.models().stream()
                .filter(ref -> (ili23 && compatibilityExport) || exported.isEmpty() || exported.contains(ref)) : output.stream();
        receiver.accept(header(mapping, header));
    }

    static TransferEvent.StartTransfer header(DbMapping mapping, java.util.stream.Stream<SymbolRef> header) {
        var plan = mapping.plan();
        boolean ili23 = mapping.version() == LanguageVersion.ILI23;
        var declarations = header.map(ref -> {
            var model = plan.model(ref).orElseThrow();
            var symbol = (ModelSymbol) plan.symbol(ref).known().orElseThrow();
            return new TransferEvent.ModelDeclaration(ref, mapping.version(),
                    ili23 ? Optional.of(model.modelVersion()) : Optional.empty(),
                    ili23 ? Optional.of(symbol.issuer()) : Optional.empty());
        }).toList();
        return new TransferEvent.StartTransfer(Optional.empty(), Optional.of("interlis-db"), Optional.empty(), declarations);
    }

    private static TopicDescriptor selectedTopic(Map<String, TopicDescriptor> topics, String name) {
        var topic = topics.get(name);
        if (topic == null) throw new DbException("Basket topic is outside the selected model: " + name);
        if (topic.abstractTopic()) throw new DbException("Basket uses an abstract topic: " + name);
        return topic;
    }

    private record ExportTopic(TopicDescriptor stored, TopicDescriptor output, boolean projected) {
        SymbolRef rowTopic() { return (projected ? stored : output).symbol(); }
    }

    private static ExportTopic exportTopic(DbMapping mapping, TopicDescriptor stored, List<SymbolRef> outputModels, String crsModel) {
        if (outputModels.isEmpty() || outputModels.contains(stored.model())) return new ExportTopic(stored, stored, false);
        var plan = mapping.plan();
        if (crsModel != null) {
            // Select only an existing EPSG variant. RowValues rejects populated inactive columns.
            var target = plan.topics().stream().filter(topic -> outputModels.contains(topic.model())
                    && topic.name().declared().last().equals(stored.name().declared().last())).findFirst().orElseThrow();
            return new ExportTopic(stored, target, false);
        }
        var canonical = plan.model(stored.model()).orElseThrow().name().canonical();
        for (var model : outputModels) {
            if (plan.model(model).orElseThrow().name().canonical().equals(canonical)) {
                return new ExportTopic(stored, mapping.translations().outputTopic(stored, model), false);
            }
        }
        return new ExportTopic(stored, DbBaseProjection.topic(plan, stored, outputModels), true);
    }

    private void emitBasket(ExportTopic topic, long basketId,
                            BasketId bid, List<TransferEvent.DomainBinding> bindings) throws SQLException {
        var stableOid = basketOid(mapping, topic.output(), bid);
        if (topic.projected() && (!bindings.isEmpty() || mapping.crsPair().isPresent())) {
            throw DbMapping.unsupported("base-model export with CRS bindings in " + topic.stored().name().declared());
        }
        receiver.accept(new TransferEvent.StartBasket(bid, topic.output().symbol(), List.of(), BasketKind.FULL,
                Consistency.COMPLETE, Optional.empty(), Optional.empty(), stableOid,
                compatibilityExport ? DbDomains.transferBindings(topic.stored(), bindings) : bindings));
        var selection = new GeometrySelection(bindings,
                mapping.crsPair().map(pair -> pair.epsgCodes(topic.rowTopic())).orElse(Map.of()));
        var projection = topic.projected() ? new DbBaseProjection(mapping, topic.output()) : null;
        for (var table : mapping.tables()) {
            if (table.object().kind() == SymbolKind.STRUCTURE) {
                DbDatasetWrite.checkDirectCollectionOwners(db, mapping, table, "= ?", basketId, token);
                if (table.hasDiscriminator() && !mapping.hasClassRows(table)) checkStructureHierarchy(table, basketId);
            }
            if (table.subtype() || table.object().topic().filter(declared -> mapping.includesTopic(topic.rowTopic(), declared)).isEmpty()) {
                continue;
            }
            if (table.hasDiscriminator() && (table.object().kind() != SymbolKind.STRUCTURE || mapping.hasClassRows(table)) && !mapping.isEmbeddedLink(table)) {
                emitHierarchyObjects(table, basketId, bid, topic, selection, projection);
            } else if (table.object().transferable() && !mapping.isEmbeddedLink(table)) {
                emitObjects(table, basketId, bid, topic, selection, projection);
            }
        }
        if (projection != null) projection.requireReferenceTargets(bid, token);
        receiver.accept(new TransferEvent.EndBasket(bid));
    }

    private void emitObjects(Table table, long basketId, BasketId bid,
                             ExportTopic topic, GeometrySelection selection, DbBaseProjection projection) throws SQLException {
        var alternate = mapping.crsPair().flatMap(pair -> pair.alternateClass(topic.rowTopic(), table.object().symbol()));
        var projections = new StringJoiner(", ").add("obj." + db.rowId());
        if (table.carriesObjectId()) {
            projections.add(layout.tid(table, "obj"));
        }
        var from = new StringBuilder(db.table(table.name())).append(" obj");
        String basketField = basketField(mapping, "obj");
        layout.append(table, "obj", projections, from);
        var links = mapping.linkFields(table.object().symbol());
        appendEmbeddedLinks(links, "obj", projections, from);
        String sql = "SELECT " + projections + " FROM " + from
                + " WHERE " + basketField + " = ? ORDER BY obj." + db.rowId();
        try (var collections = new DirectCollectionRows();
             var structures = new StructureRows(basketId, topic.rowTopic(), collections, selection);
             var statement = db.connection().prepareStatement(sql)) {
            collections.open(table, basketId);
            for (var composition : mapping.compositionsForParent(table.object().symbol())) {
                structures.open(composition);
            }
            db.fetchInPages(statement);
            statement.setLong(1, basketId);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    token.throwIfCancellationRequested();
                    String ownerTid = table.carriesObjectId() ? identifier(rows.getString(2), "TID", table.name()) : null;
                    int start = table.carriesObjectId() ? 3 : 2;
                    var values = decoder.readFields(rows, start, table, ownerTid, selection);
                    readEmbeddedLinks(rows, start + layout.width(table), links, ownerTid, values, structures);
                    structures.readFor(rows.getLong(1), ownerTid, values, table.object().symbol());
                    collections.readFor(rows.getLong(1), ownerTid, table.object().symbol(), values);
                    var identity = objectIdentity(mapping, layout.origin(ownerTid), table, bid, ownerTid);
                    var data = alternate.isPresent()
                            ? new Structured(alternate.orElseThrow().symbol(),
                                    mapping.crsPair().orElseThrow().alternateValues(table.object().symbol(), values))
                            : new Structured(table.object().symbol(), values);
                    var object = new TransferObject(identity, data);
                    emitObject(topic, projection, object, ownerTid, rows.getLong(1));
                }
                structures.requireExhausted();
                collections.requireExhausted();
            }
        }
    }

    private void appendEmbeddedLinks(List<EmbeddedAssociation> links,
                                     String owner, StringJoiner projections, StringBuilder from) {
        for (int index = 0; index < links.size(); index++) {
            var association = links.get(index);
            var link = mapping.table(association.object().symbol());
            String alias = "link" + index;
            from.append(" LEFT JOIN ").append(db.table(link.name())).append(' ').append(alias)
                    .append(" ON ").append(alias).append('.').append(linkOwnerColumn(link, association))
                    .append(" = ").append(owner).append('.').append(db.rowId())
                    .append(" AND ").append(basketField(mapping, alias))
                    .append(" = ").append(basketField(mapping, owner));
            projections.add(alias + "." + db.rowId());
            if (link.hasDiscriminator()) projections.add(alias + "." + T_TYPE);
            layout.append(link, alias, projections, from);
            int branch = 0;
            for (var part : mapping.hierarchy(link)) {
                if (!part.subtype()) continue;
                String fragment = alias + "_" + ++branch;
                from.append(" LEFT JOIN ").append(db.table(part.name())).append(' ').append(fragment)
                        .append(" ON ").append(fragment).append('.').append(db.rowId())
                        .append(" = ").append(alias).append('.').append(db.rowId())
                        .append(" AND ").append(basketField(mapping, fragment)).append(" = ").append(basketField(mapping, alias));
                projections.add(fragment + "." + db.rowId());
                layout.append(part, fragment, projections, from);
            }
        }
    }

    private void readEmbeddedLinks(ResultSet rows, int next,
                                   List<EmbeddedAssociation> links, String ownerTid,
                                   Map<SymbolRef, TransferValue> values, StructureRows structures)
            throws SQLException {
        for (var association : links) {
            var link = mapping.table(association.object().symbol());
            long linkId = rows.getLong(next++);
            boolean present = !rows.wasNull();
            String discriminator = link.hasDiscriminator() ? rows.getString(next++) : link.name();
            var actual = present ? mapping.concreteType(link, discriminator, linkId) : null;
            var fields = present ? decoder.readFields(rows, next, link, ownerTid, GeometrySelection.ALL, actual.object().symbol()) : null;
            next += layout.width(link);
            for (var part : mapping.hierarchy(link)) {
                if (!part.subtype()) continue;
                boolean expected = present && actual.rows().contains(part);
                if ((rows.getObject(next++) != null) != expected) {
                    throw new DbException("Inconsistent embedded association fragment in " + part.name() + " for T_Id " + linkId);
                }
                if (expected) fields.putAll(decoder.readFields(rows, next, part, ownerTid, GeometrySelection.ALL, actual.object().symbol()));
                next += layout.width(part);
            }
            if (present) {
                var linkType = actual.object().symbol();
                for (var part : actual.rows()) structures.collections.readByOwner(part, linkId, ownerTid, linkType, fields);
                structures.readNested(linkType, linkId, ownerTid, 1, fields);
                var owner = (Reference) fields.remove(association.ownerRole().slot().symbol());
                var role = association.role().symbol();
                if (owner.orderPosition().isPresent()) {
                    fields.put(role, withOrderPosition((Reference) fields.get(role), owner.orderPosition()));
                }
                values.put(role, fields.size() == 1 && !link.hasDiscriminator()
                        ? fields.get(role) : new Structured(linkType, fields));
            }
        }
    }

    private void emitHierarchyObjects(Table root, long basketId,
                                      BasketId bid, ExportTopic topic, GeometrySelection selection,
                                      DbBaseProjection projection)
            throws SQLException {
        boolean hasTid = root.carriesObjectId() || mapping.hasClassRows(root);
        var fields = new StringJoiner(", ").add("obj." + db.rowId());
        if (hasTid) fields.add(layout.tid(root, "obj"));
        fields.add("obj." + T_TYPE);
        var from = new StringBuilder(db.table(root.name())).append(" obj");
        layout.append(root, "obj", fields, from);
        var links = mapping.linkFields(root.object().symbol());
        appendEmbeddedLinks(links, "obj", fields, from);
        String sql = "SELECT " + fields + " FROM " + from + " WHERE " + basketField(mapping, "obj")
                + " = ? ORDER BY obj." + db.rowId();
        try (var fragments = new HierarchyRows(basketId);
             var collections = new DirectCollectionRows();
             var structures = new StructureRows(basketId, topic.rowTopic(), collections, selection);
             var statement = db.connection().prepareStatement(sql)) {
            fragments.open(root, true);
            for (var part : mapping.hierarchy(root)) {
                collections.open(part, basketId);
                for (var composition : mapping.compositionsForParent(part.object().symbol())) {
                    structures.open(composition);
                }
            }
            db.fetchInPages(statement);
            statement.setLong(1, basketId);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    token.throwIfCancellationRequested();
                    long id = rows.getLong(1);
                    int field = 2;
                    String rawTid = hasTid ? rows.getString(field++) : null;
                    var actual = mapping.concreteType(root, rows.getString(field++), id, topic.rowTopic());
                    if (actual.object().kind() == SymbolKind.STRUCTURE) {
                        // Structure values are emitted through their owner, even in a mixed root table.
                        fragments.verifyFor(actual, id);
                        continue;
                    }
                    String tid = hasTid ? identifier(rawTid, "TID", root.name()) : null;
                    var values = decoder.readFields(rows, field, root, tid, selection, actual.object().symbol());
                    readEmbeddedLinks(rows, field + layout.width(root), links, tid, values, structures);
                    fragments.readFor(actual, id, tid, values, selection, structures);
                    structures.readFor(id, tid, values, actual.object().symbol());
                    collections.readFor(id, tid, actual.object().symbol(), values);
                    applyOverrides(actual.object().symbol(), values);
                    var identity = objectIdentity(mapping, layout.origin(tid), root, bid, tid);
                    var alternate = mapping.crsPair().flatMap(pair -> pair.alternateClass(topic.rowTopic(), actual.object().symbol()));
                    var data = alternate.isPresent()
                            ? new Structured(alternate.orElseThrow().symbol(),
                                    mapping.crsPair().orElseThrow().alternateValues(actual.object().symbol(), values))
                            : new Structured(actual.object().symbol(), values);
                    var object = new TransferObject(identity, data);
                    emitObject(topic, projection, object, tid, id);
                }
                fragments.requireExhausted();
                structures.requireExhausted();
                collections.requireExhausted();
            }
        }
    }

    private void checkStructureHierarchy(Table root, long basketId) throws SQLException {
        // Composition cursors visit structures in owner and sequence order. Check the complete
        // hierarchy in ID order first, including subtype fragments without reachable owners.
        String sql = "SELECT " + db.rowId() + ", " + T_TYPE + " FROM " + db.table(root.name()) + " obj"
                + " WHERE " + basketField(mapping, "obj") + " = ? ORDER BY " + db.rowId();
        try (var fragments = new HierarchyRows(basketId);
             var statement = db.connection().prepareStatement(sql)) {
            fragments.open(root, false);
            db.fetchInPages(statement);
            statement.setLong(1, basketId);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    token.throwIfCancellationRequested();
                    long id = rows.getLong(1);
                    fragments.verifyFor(mapping.concreteType(root, rows.getString(2), id), id);
                }
                fragments.requireExhausted();
            }
        }
    }

    /** Moves each fragment cursor forward in the root's T_Id order and validates its membership. */
    private final class HierarchyRows implements AutoCloseable {
        private final long basketId;
        private final List<PreparedStatement> statements = new ArrayList<>();
        private final Map<Table, Fragment> fragments = new LinkedHashMap<>();

        HierarchyRows(long basketId) {
            this.basketId = basketId;
        }

        void open(Table root, boolean includeFields) throws SQLException {
            // A separate ordered query per subtype avoids a join of unbounded width for deep hierarchies.
            for (var part : mapping.hierarchy(root)) {
                if (!part.subtype()) continue;
                token.throwIfCancellationRequested();
                var fields = new StringJoiner(", ").add("part." + db.rowId()).add(basketField(mapping, "part"));
                var from = new StringBuilder(db.table(part.name())).append(" part LEFT JOIN ")
                        .append(db.table(root.name())).append(" root ON root.").append(db.rowId())
                        .append(" = part.").append(db.rowId());
                var links = includeFields ? mapping.linkFields(part.object().symbol()) : List.<EmbeddedAssociation>of();
                if (includeFields) {
                    layout.append(part, "part", fields, from);
                    appendEmbeddedLinks(links, "part", fields, from);
                }
                String sql = "SELECT " + fields + " FROM " + from + " WHERE " + basketField(mapping, "part")
                        + " = ? OR " + basketField(mapping, "root") + " = ? ORDER BY part." + db.rowId();
                var statement = db.connection().prepareStatement(sql);
                statements.add(statement);
                db.fetchInPages(statement);
                statement.setLong(1, basketId);
                statement.setLong(2, basketId);
                fragments.put(part, new Fragment(part, links, statement.executeQuery()));
            }
        }

        void readFor(DbMapping.ObjectStorage actual, long id, String tid, Map<SymbolRef, TransferValue> values,
                     GeometrySelection selection, StructureRows structures) throws SQLException {
            for (var part : actual.rows()) {
                if (part.subtype()) fragments.get(part).readFor(id, tid, values, actual.object().symbol(), selection, structures);
            }
        }

        void verifyFor(DbMapping.ObjectStorage actual, long id) throws SQLException {
            for (var part : actual.rows()) {
                if (!part.subtype()) continue;
                var fragment = fragments.get(part);
                fragment.requireRow(id);
                fragment.advance();
            }
        }

        void requireExhausted() {
            for (var fragment : fragments.values()) {
                if (fragment.available) throw fragment.unexpected();
            }
        }

        @Override
        public void close() throws SQLException {
            closeStatements(statements);
        }

        private final class Fragment {
            private final Table table;
            private final List<EmbeddedAssociation> links;
            private final ResultSet rows;
            private boolean available;
            private long id;

            Fragment(Table table, List<EmbeddedAssociation> links, ResultSet rows) throws SQLException {
                this.table = table;
                this.links = links;
                this.rows = rows;
                advance();
            }

            void readFor(long rootId, String tid, Map<SymbolRef, TransferValue> values, SymbolRef actual,
                         GeometrySelection selection, StructureRows structures) throws SQLException {
                requireRow(rootId);
                values.putAll(decoder.readFields(rows, 3, table, tid, selection, actual));
                if (!links.isEmpty()) {
                    readEmbeddedLinks(rows, 3 + layout.width(table), links, tid, values, structures);
                }
                advance();
            }

            private void requireRow(long rootId) throws SQLException {
                if (available && id < rootId) throw unexpected();
                if (!available || id != rootId) {
                    throw new DbException("Missing inheritance fragment in " + table.name() + " for T_Id " + rootId);
                }
                if (rows.getLong(2) != basketId) {
                    throw new DbException("Inheritance fragment in " + table.name() + " belongs to a different basket"
                            + " for T_Id " + rootId);
                }
            }

            private void advance() throws SQLException {
                token.throwIfCancellationRequested();
                available = rows.next();
                if (available) id = rows.getLong(1);
            }

            private DbException unexpected() {
                return new DbException("Unexpected or orphan inheritance fragment in " + table.name() + " for T_Id " + id);
            }
        }
    }

    private static void checkHierarchyTopics(Database db, DbMapping mapping, ExportBaskets selection, CancellationToken token)
            throws SQLException {
        for (var table : mapping.tables()) {
            if (table.object().kind() == SymbolKind.STRUCTURE || (!table.hasDiscriminator() && !table.subtype())) continue;
            token.throwIfCancellationRequested();
            String sql = "SELECT obj." + db.rowId() + " FROM " + db.table(table.name())
                    + " obj JOIN export_baskets basket ON basket." + db.rowId() + " = obj." + T_BASKET
                    + " WHERE basket.topic NOT IN " + topicNames(mapping, table) + db.sql().limitOne();
            try (var statement = selection.prepare(db, sql)) {
                try (var rows = statement.executeQuery()) {
                    if (rows.next()) {
                        throw new DbException("Inheritance row in " + table.name()
                                + " belongs to a different topic for T_Id " + rows.getLong(1));
                    }
                }
            }
        }
    }

    private static String linkOwnerColumn(Table table, EmbeddedAssociation association) {
        return quote(table.column(association.ownerRole().slot().symbol()).name());
    }

    private static void checkLinkOwners(Database db, DbMapping mapping, ExportBaskets selection,
                                        CancellationToken token) throws SQLException {
        for (var association : mapping.associations()) {
            if (!association.linkTable()) continue;
            token.throwIfCancellationRequested();
            var link = mapping.table(association.object().symbol());
            var parent = mapping.table(association.owner());
            String owner = "link." + linkOwnerColumn(link, association);
            String basket = db.technicalTable(BASKET);
            String basketJoins = mapping.hasBasketColumn()
                    ? " LEFT JOIN " + basket + " lb ON lb." + db.rowId() + " = link." + T_BASKET
                            + " WHERE " + inExportBaskets(db, "lb") + " OR parent." + T_BASKET
                            + " IN (SELECT " + db.rowId() + " FROM export_baskets)" : "";
            String wrongBasket = mapping.hasBasketColumn() ? " OR lb." + db.rowId() + " IS NULL OR parent." + T_BASKET + " <> link."
                    + T_BASKET + " OR lb.topic NOT IN " + topicNames(mapping, parent) : "";
            String sql = "SELECT COUNT(*) FROM " + db.table(link.name()) + " link LEFT JOIN "
                    + db.table(parent.name()) + " parent ON parent." + db.rowId() + " = " + owner
                    + basketJoins + " GROUP BY " + owner
                    + " HAVING COUNT(*) > 1 OR MAX(CASE WHEN parent." + db.rowId() + " IS NULL"
                    + wrongBasket + " THEN 1 ELSE 0 END) > 0" + db.sql().limitOne();
            try (var statement = selection.prepare(db, sql)) {
                try (var rows = statement.executeQuery()) {
                    if (rows.next()) {
                        String problem = rows.getLong(1) > 1 ? "Multiple link rows" : "Missing or inconsistent link owner";
                        throw new DbException(problem + " at " + association.role().name().declared());
                    }
                }
            }
        }
    }

    private static void checkStructureOwners(Database db, DbMapping mapping, ExportBaskets selection,
                                             CancellationToken token) throws SQLException {
        for (var table : mapping.tables()) {
            if (!table.hasSequenceColumn()) continue;
            token.throwIfCancellationRequested();
            var ownerCount = new StringJoiner(" + ").setEmptyValue("0");
            for (var composition : mapping.compositionsForChild(table.object().symbol())) {
                String scope = "";
                if (mapping.hasBasketColumn() && DbCatalogueReference.isWrapper(mapping.plan(), table.object())) {
                    scope = " OR basket.topic NOT IN " + topicNames(mapping, composition.composition().parent());
                }
                ownerCount.add("CASE WHEN child." + quote(composition.ownerColumn()) + " IS NULL" + scope + " THEN 0 ELSE 1 END");
            }
            if (mapping.hasClassRows(table)) {
                ownerCount.add("CASE WHEN child." + T_TYPE + " IN " + JdbcIdentity.classDiscriminators(mapping, table)
                        + " THEN 1 ELSE 0 END");
            }
            String wrongTopic = mapping.hasBasketColumn() && table.object().topic().isPresent()
                    && !DbCatalogueReference.isWrapper(mapping.plan(), table.object())
                    ? " OR basket.topic NOT IN " + topicNames(mapping, table) : "";
            String basketScope = mapping.hasBasketColumn() ? " JOIN export_baskets"
                    + " basket ON basket." + db.rowId() + " = child." + T_BASKET + " WHERE " : " WHERE ";
            String sql = "SELECT child." + db.rowId() + " FROM " + db.table(table.name()) + " child" + basketScope
                    + "((" + ownerCount + ") <> 1" + wrongTopic + ")" + db.sql().limitOne();
            try (var statement = selection.prepare(db, sql)) {
                try (var rows = statement.executeQuery()) {
                    if (rows.next()) {
                        throw new DbException("Expected exactly one structure owner in the correct topic for "
                                + table.name() + " T_Id " + rows.getLong(1));
                    }
                }
            }
        }
        // Nested lookups cannot reach orphans. Check the actual SQL owner, including inherited fields.
        for (var column : mapping.compositionColumns()) {
            var composition = column.composition();
            var parent = mapping.table(composition.parent());
            if (mapping.hasBasketColumn() && mapping.profile() == DbInheritance.Profile.NEW_CLASS && parent.object().kind() == SymbolKind.CLASS
                    && !parent.hasDiscriminator() && !parent.subtype()) continue;
            token.throwIfCancellationRequested();
            var child = mapping.table(column.childRoot());
            String owner = "child." + quote(column.ownerColumn());
            String basket = db.technicalTable(BASKET);
            boolean withBasket = mapping.hasBasketColumn();
            String basketJoins = withBasket ? " LEFT JOIN " + basket + " cb ON cb." + db.rowId() + " = child." + T_BASKET
                    + " LEFT JOIN " + basket + " pb ON pb." + db.rowId() + " = parent." + T_BASKET : "";
            String basketScope = withBasket ? " AND (" + inExportBaskets(db, "cb") + " OR " + inExportBaskets(db, "pb") + ")" : "";
            String wrongBasket = withBasket ? " OR pb." + db.rowId() + " IS NULL OR cb." + db.rowId()
                    + " IS NULL OR parent." + T_BASKET + " <> child." + T_BASKET : "";
            String sql = "SELECT parent." + db.rowId() + " FROM " + db.table(child.name()) + " child LEFT JOIN "
                    + db.table(parent.name()) + " parent ON parent." + db.rowId() + " = " + owner
                    + basketJoins + " WHERE " + owner + " IS NOT NULL" + basketScope
                    + " AND (parent." + db.rowId() + " IS NULL" + wrongBasket + ")" + db.sql().limitOne();
            try (var statement = selection.prepare(db, sql)) {
                try (var rows = statement.executeQuery()) {
                    if (rows.next()) {
                        String problem = rows.getObject(1) == null ? "Orphan structure row"
                                : "Structure row and owner are in different baskets";
                        throw new DbException(problem + " at " + composition.slot().name().declared());
                    }
                }
            }
        }
    }

    private static String inExportBaskets(Database db, String basketAlias) {
        return basketAlias + "." + db.rowId() + " IN (SELECT " + db.rowId() + " FROM export_baskets)";
    }

    private void applyOverrides(SymbolRef type, Map<SymbolRef, TransferValue> values) {
        mapping.extendedFields(type).forEach((base, effective) -> {
            var value = values.remove(base);
            if (value != null) values.put(effective, value);
        });
    }

    private final class DirectCollectionRows implements AutoCloseable {
        private final List<PreparedStatement> statements = new ArrayList<>();
        private final List<Cursor> cursors = new ArrayList<>();
        private final Map<DirectCollection, PreparedStatement> ownerStatements = new HashMap<>();

        void open(Table owner, long basketId) throws SQLException {
            for (var collection : owner.directCollections()) {
                token.throwIfCancellationRequested();
                var statement = prepare(owner, collection,
                        basketField(mapping, "item") + " = ? OR " + basketField(mapping, "obj") + " = ?");
                statement.setLong(1, basketId);
                statement.setLong(2, basketId);
                cursors.add(new Cursor(collection, statement.executeQuery()));
            }
        }

        private PreparedStatement prepare(Table owner, DirectCollection collection, String filter) throws SQLException {
            String parent = "item." + quote(collection.ownerColumn());
            String matchesOwner = "obj." + db.rowId() + " IS NOT NULL AND "
                    + basketField(mapping, "obj") + " = " + basketField(mapping, "item");
            var fields = new StringJoiner(", ").add(parent).add("item." + T_SEQ).add(matchesOwner);
            var from = new StringBuilder(DbDatasetWrite.directCollectionOwnerJoin(db, owner, collection));
            layout.append(collection, fields, from);
            String sql = "SELECT " + fields + " FROM " + from + " WHERE " + filter
                    + " ORDER BY " + parent + ", item." + T_SEQ + ", item." + db.rowId();
            var statement = db.connection().prepareStatement(sql);
            statements.add(statement);
            db.fetchInPages(statement);
            return statement;
        }

        void readByOwner(Table table, long id, String tid, SymbolRef actual, Map<SymbolRef, TransferValue> values)
                throws SQLException {
            // Nested structures and embedded links can be visited out of SQL ID order.
            for (var collection : table.directCollections()) {
                token.throwIfCancellationRequested();
                var statement = ownerStatements.get(collection);
                if (statement == null) {
                    statement = prepare(table, collection, "item." + quote(collection.ownerColumn()) + " = ?");
                    ownerStatements.put(collection, statement);
                }
                statement.setLong(1, id);
                try (var rows = statement.executeQuery()) {
                    new Cursor(collection, rows).readFor(id, tid, actual, values);
                }
            }
        }

        void readFor(long owner, String tid, SymbolRef actual, Map<SymbolRef, TransferValue> values) throws SQLException {
            for (var cursor : cursors) {
                cursor.readFor(owner, tid, actual, values);
            }
        }

        void requireExhausted() {
            for (var cursor : cursors) {
                if (cursor.available) throw DbDatasetWrite.inconsistentDirectCollectionOwner(cursor.collection);
            }
        }

        @Override
        public void close() throws SQLException {
            closeStatements(statements);
        }

        private final class Cursor {
            private final DirectCollection collection;
            private final ResultSet rows;
            private boolean available;
            private long owner;

            Cursor(DirectCollection collection, ResultSet rows) throws SQLException {
                this.collection = collection;
                this.rows = rows;
                advance();
            }

            void readFor(long id, String tid, SymbolRef actual, Map<SymbolRef, TransferValue> values) throws SQLException {
                if (!available || owner > id) return;
                if (owner < id) throw DbDatasetWrite.inconsistentDirectCollectionOwner(collection);
                var element = collection.element();
                if (!mapping.applies(element, actual)) {
                    throw new DbException("Unexpected direct collection row for " + element.slot().name().declared()
                            + " of object " + tid);
                }
                var items = new ArrayList<TransferValue>();
                Long previous = null;
                do {
                    long position = switch (rows.getObject(2)) {
                        case Long sequence -> sequence;
                        case Integer sequence -> sequence;
                        case Short sequence -> sequence;
                        case null -> throw positionProblem("Missing");
                        default -> throw positionProblem("Invalid");
                    };
                    if (previous != null && position == previous) throw positionProblem("Duplicate");
                    previous = position;
                    TransferValue value = null;
                    int index = 4;
                    for (var column : collection.columns()) {
                        var part = decoder.readValue(rows, index, column, tid);
                        if (part != null) {
                            if (value != null) throw new DbException("Multiple stored values for "
                                    + element.slot().name().declared() + " of object " + tid);
                            value = part;
                        }
                        index += layout.width(column);
                    }
                    if (value != null) items.add(value);
                    advance();
                } while (available && owner == id);
                if (!items.isEmpty()) {
                    values.put(element.slot().symbol(), new Repeated(collection.kind(), items));
                }
            }

            private void advance() throws SQLException {
                token.throwIfCancellationRequested();
                available = rows.next();
                if (available) {
                    if (!rows.getBoolean(3)) throw DbDatasetWrite.inconsistentDirectCollectionOwner(collection);
                    owner = rows.getLong(1);
                }
            }

            private DbException positionProblem(String problem) {
                return new DbException(problem + " direct collection position at " + collection.element().slot().name().declared());
            }
        }
    }

    private final class StructureRows implements AutoCloseable {
        private final long basketId;
        private final SymbolRef topic;
        private final List<PreparedStatement> statements = new ArrayList<>();
        private final Map<Composition, List<StructureCursor>> cursors = new LinkedHashMap<>();
        private final Map<CompositionColumn, PreparedStatement> nestedStatements = new HashMap<>();
        private final Map<Table, PreparedStatement> subtypeStatements = new HashMap<>();
        private final DirectCollectionRows collections;

        private record PositionedStructure(long sequence, Structured value) { }

        private final GeometrySelection selection;

        StructureRows(long basketId, SymbolRef topic,
                      DirectCollectionRows collections, GeometrySelection selection) {
            this.selection = selection;
            this.basketId = basketId;
            this.topic = topic;
            this.collections = collections;
        }

        void open(Composition composition) throws SQLException {
            var sources = new ArrayList<StructureCursor>();
            for (var column : mapping.compositionColumns(composition)) {
                token.throwIfCancellationRequested();
                var statement = prepare(column, true);
                statement.setLong(1, basketId);
                statement.setLong(2, basketId);
                sources.add(new StructureCursor(column, statement.executeQuery()));
            }
            cursors.put(composition, sources);
        }

        private PreparedStatement prepare(CompositionColumn column, boolean streaming) throws SQLException {
            var child = mapping.table(column.childRoot());
            String owner = "child." + quote(column.ownerColumn());
            String sequence = "child." + T_SEQ;
            String basket = basketField(mapping, "child");
            String id = "child." + db.rowId();
            var fields = new StringJoiner(", ").add(owner).add(sequence).add(basket).add(id);
            if (child.hasDiscriminator()) fields.add("child." + T_TYPE);
            var from = new StringBuilder(db.table(child.name())).append(" child");
            String where;
            if (streaming) {
                var parent = mapping.table(column.composition().parent());
                from.append(" LEFT JOIN ").append(db.table(parent.name())).append(" parent ON parent.")
                        .append(db.rowId()).append(" = ").append(owner);
                where = owner + " IS NOT NULL AND (" + basket + " = ? OR " + basketField(mapping, "parent") + " = ?)";
            } else {
                where = owner + " = ? AND " + basket + " = ?";
            }
            layout.append(child, "child", fields, from);
            String sql = "SELECT " + fields + " FROM " + from + " WHERE " + where
                    + " ORDER BY " + owner + ", " + sequence + ", " + id;
            var statement = db.connection().prepareStatement(sql);
            statements.add(statement);
            db.fetchInPages(statement);
            return statement;
        }

        void readFor(long parentId, String parentTid, Map<SymbolRef, TransferValue> values, SymbolRef actual) throws SQLException {
            for (var entry : cursors.entrySet()) {
                var items = new ArrayList<PositionedStructure>();
                for (var cursor : entry.getValue()) {
                    cursor.readFor(actual, parentId, parentTid, 1, items);
                }
                putValue(entry.getKey(), items, parentTid, values);
            }
        }

        private void readNested(SymbolRef parent, long parentId, String parentTid, int depth,
                                Map<SymbolRef, TransferValue> values) throws SQLException {
            for (var composition : mapping.compositionsForObject(parent)) {
                var items = new ArrayList<PositionedStructure>();
                for (var column : mapping.compositionColumns(composition)) {
                    token.throwIfCancellationRequested();
                    var statement = nestedStatements.get(column);
                    if (statement == null) {
                        statement = prepare(column, false);
                        nestedStatements.put(column, statement);
                    }
                    statement.setLong(1, parentId);
                    statement.setLong(2, basketId);
                    try (var rows = statement.executeQuery()) {
                        new StructureCursor(column, rows).readFor(parent, parentId, parentTid, depth, items);
                    }
                }
                putValue(composition, items, parentTid, values);
            }
        }

        private void putValue(Composition composition, List<PositionedStructure> items, String parentTid,
                              Map<SymbolRef, TransferValue> values) {
            if (items.isEmpty()) return;
            TransferValue value = items.getFirst().value();
            if (composition.collectionKind().isPresent()) {
                items.sort(Comparator.comparingLong(PositionedStructure::sequence));
                var ordered = new ArrayList<TransferValue>(items.size());
                Long previous = null;
                for (var item : items) {
                    if (previous != null && item.sequence() == previous) {
                        throw problem(composition, "Duplicate or out-of-order T_Seq");
                    }
                    previous = item.sequence();
                    ordered.add(item.value());
                }
                value = new Repeated(composition.collectionKind().orElseThrow(), ordered);
            }
            if (values.putIfAbsent(composition.slot().symbol(), value) != null) {
                throw problem(composition, "Multiple stored structure values for object " + parentTid);
            }
        }

        private void readSubtype(Table table, long id, String parentTid, Map<SymbolRef, TransferValue> values, SymbolRef actual)
                throws SQLException {
            token.throwIfCancellationRequested();
            var statement = subtypeStatements.get(table);
            if (statement == null) {
                var fields = new StringJoiner(", ").add("part." + db.rowId());
                var from = new StringBuilder(db.table(table.name())).append(" part");
                layout.append(table, "part", fields, from);
                statement = db.connection().prepareStatement("SELECT " + fields + " FROM " + from
                        + " WHERE part." + db.rowId() + " = ? AND " + basketField(mapping, "part") + " = ?");
                statements.add(statement);
                subtypeStatements.put(table, statement);
            }
            statement.setLong(1, id);
            statement.setLong(2, basketId);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new DbException("Missing inheritance fragment in " + table.name() + " for T_Id " + id);
                }
                values.putAll(decoder.readFields(rows, 2, table, parentTid, selection, actual));
            }
        }

        void requireExhausted() {
            for (var entry : cursors.entrySet()) {
                for (var cursor : entry.getValue()) {
                    if (cursor.available) throw problem(entry.getKey(), "Orphan structure row");
                }
            }
        }

        private static DbException problem(Composition composition, String message) {
            return new DbException(message + " at " + composition.slot().name().declared());
        }

        @Override
        public void close() throws SQLException {
            closeStatements(statements);
        }

        private final class StructureCursor {
            private final Table child;
            private final Composition composition;
            private final ResultSet rows;
            private boolean available;
            private long ownerId;

            StructureCursor(CompositionColumn column, ResultSet rows) throws SQLException {
                this.child = mapping.table(column.childRoot());
                this.composition = column.composition();
                this.rows = rows;
                advance();
            }

            void readFor(SymbolRef parent, long parentId, String parentTid, int depth,
                         List<PositionedStructure> items) throws SQLException {
                if (!available || ownerId > parentId) {
                    return;
                }
                if (ownerId < parentId) {
                    throw problem("Orphan structure row");
                }
                if (depth > MAX_STRUCTURE_DEPTH) {
                    throw problem("Structure exceeds the supported XTF depth");
                }
                if (!mapping.applies(composition, parent)) {
                    throw problem("Structure field does not apply to object " + parentTid);
                }
                var binding = mapping.compositionValue(composition, parent);
                boolean single = composition.collectionKind().isEmpty();
                do {
                    if (single && !items.isEmpty()) {
                        throw problem("Multiple rows for a single structure value");
                    }
                    long sequence = single ? 0 : integer(2, "T_Seq");
                    items.add(new PositionedStructure(sequence, readChild(binding, parentTid, depth)));
                } while (available && ownerId == parentId);
            }

            private Structured readChild(DbMapping.CompositionValue binding, String parentTid, int depth) throws SQLException {
                long id = integer(4, db.rowIdColumn());
                var actual = child.hasDiscriminator() ? mapping.concreteType(child, rows.getString(5), id)
                        : mapping.storage(child.object().symbol());
                if (!mapping.acceptsStructure(binding, actual.object(), topic)) {
                    throw new DbException("Unexpected structure type " + actual.discriminator() + " at "
                            + binding.slot().name().declared() + " of object " + parentTid);
                }
                var values = decoder.readFields(rows, child.hasDiscriminator() ? 6 : 5, child, parentTid,
                        selection, actual.object().symbol());
                for (var part : actual.rows()) {
                    if (part.subtype()) readSubtype(part, id, parentTid, values, actual.object().symbol());
                    collections.readByOwner(part, id, parentTid, actual.object().symbol(), values);
                }
                readNested(actual.object().symbol(), id, parentTid, depth + 1, values);
                applyOverrides(actual.object().symbol(), values);
                advance();
                return new Structured(actual.object().symbol(), values);
            }

            private void advance() throws SQLException {
                token.throwIfCancellationRequested();
                available = rows.next();
                if (available) {
                    ownerId = integer(1, "structure owner ID");
                    if (integer(3, "T_Basket") != basketId) {
                        throw problem("Structure row and owner are in different baskets");
                    }
                }
            }

            private long integer(int index, String column) throws SQLException {
                return switch (rows.getObject(index)) {
                    case Long value -> value;
                    case Integer value -> value;
                    case Short value -> value;
                    case null, default -> throw problem("Expected an integer " + column);
                };
            }

            private DbException problem(String message) {
                return StructureRows.problem(composition, message);
            }
        }
    }

    private void emitObject(ExportTopic topic, DbBaseProjection projection,
                            TransferObject object, String tid, long id) throws SQLException {
        if (projection != null) {
            var projected = projection.object(object);
            if (projected.isEmpty()) return;
            object = projected.orElseThrow();
        } else {
            object = mapping.translations().inTopic(object, topic.output().symbol());
        }
        try {
            receiver.accept(new TransferEvent.ObjectEvent(object, Optional.empty(), Consistency.COMPLETE));
        } catch (DbException failure) {
            throw new DbException("Object " + (tid == null ? "T_Id " + id : tid) + ": " + failure.getMessage(), failure);
        }
    }
}
