package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.DbMapping.Table;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TransferIdentity.BasketId;
import guru.interlis.transfer.TransferIdentity.IdOrigin;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.StringJoiner;

import static guru.interlis.db.IdentityMapping.hasStableBasketOid;
import static guru.interlis.db.IdentityMapping.storedBid;
import static guru.interlis.db.Ili2dbLayout.BASKET;
import static guru.interlis.db.Ili2dbLayout.T_BASKET;
import static guru.interlis.db.Ili2dbLayout.T_ILI_TID;
import static guru.interlis.db.Ili2dbLayout.T_TYPE;
import static guru.interlis.db.JdbcIdentity.basketField;
import static guru.interlis.db.JdbcIdentity.tidExpression;
import static guru.interlis.db.JdbcIdentity.topicNames;

/** Resolve stored targets across all assignable type branches for both import and export. */
final class ReferenceLookup {
    private ReferenceLookup() { }

    record StoredObject(long id, SymbolRef type, Optional<BasketId> basket, Optional<String> storedTopic) {
        StoredObject(long id, SymbolRef type, Optional<BasketId> basket) {
            this(id, type, basket, Optional.empty());
        }
    }

    record Key(String tid, Optional<String> bid) { }

    static StoredObject findReference(Database db, DbMapping mapping, Column column,
                                      String tid, Optional<String> bid, CancellationToken token) throws SQLException {
        var declared = column.target().orElseThrow();
        return resolve(db, mapping, declared, mapping.referenceTables(declared), List.of(new Key(tid, bid)),
                column.slot().name().declared().toString(), token)[0];
    }

    static StoredObject findReference(Database db, DbMapping mapping, SymbolRef declared, Table target,
                                      String tid, Optional<String> bid, String context, CancellationToken token) throws SQLException {
        return resolve(db, mapping, declared, List.of(target), List.of(new Key(tid, bid)), context, token)[0];
    }

    /** Each request has its own slot, even for the same TID in two different XTF 2.3 baskets. */
    static StoredObject[] resolve(Database db, DbMapping mapping, SymbolRef declared, List<Table> targets,
                                  List<Key> keys, String context, CancellationToken token) throws SQLException {
        var results = new StoredObject[keys.size()];
        for (var target : targets) {
            token.throwIfCancellationRequested();
            resolveBranch(db, mapping, declared, target, keys, results, context, token);
        }
        return results;
    }

    private static void resolveBranch(Database db, DbMapping mapping, SymbolRef declared, Table target,
                                      List<Key> keys, StoredObject[] results, String context, CancellationToken token)
            throws SQLException {
        var root = mapping.rootTable(target.object().symbol());
        if (!root.hasTidColumn()) return;
        String discriminator = root.hasDiscriminator() ? ", ref." + T_TYPE : "";
        String fragment = target.equals(root) ? "" : " AND EXISTS (SELECT 1 FROM " + db.table(target.name())
                + " leaf WHERE leaf." + db.rowId() + " = ref." + db.rowId()
                + " AND " + basketField(mapping, "leaf") + " = " + basketField(mapping, "ref") + ")";
        String baskets = mapping.hasBasketColumn() ? " JOIN " + db.technicalTable(BASKET)
                + " basket ON basket." + db.rowId() + " = ref." + T_BASKET : "";
        String topic = mapping.hasBasketColumn() ? "basket.topic IN " + topicNames(mapping, declared) + " AND " : "";
        String basketTopic = mapping.hasBasketColumn() ? ", basket.topic" : "";
        var requests = new StringJoiner(", ");
        for (int i = 0; i < keys.size(); i++) {
            requests.add("(" + i + ", CAST(? AS text), CAST(? AS text))");
        }
        String scope = mapping.hasBasketColumn() ? "(req.bid IS NULL OR basket." + T_ILI_TID + " = req.bid)"
                : "req.bid IS NULL";
        // Scope the CTE to the derived table so it cannot shadow a GeoPackage class named Requested.
        String sql = "SELECT ref." + db.rowId() + ", " + (mapping.hasBasketColumn() ? "basket." + T_ILI_TID : "NULL")
                + discriminator + basketTopic + ", req.slot FROM " + db.table(root.name()) + " ref" + baskets
                + " JOIN (WITH requested(slot, tid, bid) AS (VALUES " + requests + ") SELECT * FROM requested) req"
                + " ON " + tidExpression(root, "ref") + " = req.tid"
                + " WHERE " + topic + scope + fragment;
        int slotIndex = 3 + (root.hasDiscriminator() ? 1 : 0) + (mapping.hasBasketColumn() ? 1 : 0);
        try (var statement = db.connection().prepareStatement(sql)) {
            int parameter = 1;
            for (var key : keys) {
                statement.setString(parameter++, key.tid());
                statement.setString(parameter++, key.bid().orElse(null));
            }
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    token.throwIfCancellationRequested();
                    int slot = rows.getInt(slotIndex);
                    long id = rows.getLong(1);
                    var type = root.hasDiscriminator() ? mapping.concreteType(root, rows.getString(3), id).object().symbol()
                            : root.object().symbol();
                    if (!mapping.isAssignableTo(type, declared)) continue;
                    if (results[slot] != null) throw ambiguousTarget(keys.get(slot).tid(), context);
                    Optional<BasketId> basket;
                    if (mapping.hasBasketColumn()) {
                        basket = storedBid(rows.getString(2)).map(value -> new BasketId(value, IdOrigin.SOURCE));
                        if (basket.isEmpty()) {
                            String storedTopic = rows.getString(root.hasDiscriminator() ? 4 : 3);
                            if (mapping.plan().topics().stream().anyMatch(topicDescriptor ->
                                    topicDescriptor.name().declared().toString().equals(storedTopic)
                                            && hasStableBasketOid(topicDescriptor))) {
                                throw new DbException("Missing stable basket OID of reference target in " + context);
                            }
                        }
                    } else {
                        var name = root.object().topic().flatMap(mapping.plan()::topic).orElseThrow().name().declared();
                        basket = Optional.of(new BasketId(name.toString(), IdOrigin.SYNTHETIC));
                    }
                    results[slot] = new StoredObject(id, type, basket, mapping.hasBasketColumn()
                            ? Optional.of(rows.getString(root.hasDiscriminator() ? 4 : 3)) : Optional.empty());
                }
            }
        }
    }

    static DbException ambiguousTarget(String tid, String context) {
        return new DbException("Ambiguous stored reference target " + tid + " at " + context);
    }
}
