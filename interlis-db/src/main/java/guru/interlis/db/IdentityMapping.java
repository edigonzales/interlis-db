package guru.interlis.db;

import guru.interlis.db.DbMapping.Table;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.OidRule;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TopicDescriptor;
import guru.interlis.transfer.TransferIdentity;
import guru.interlis.transfer.TransferIdentity.BasketId;
import guru.interlis.transfer.TransferIdentity.IdOrigin;
import guru.interlis.transfer.TransferIdentity.ObjectOid;
import guru.interlis.transfer.TransferIdentity.TransferId;
import guru.interlis.transfer.TransferValue.Reference;

import java.math.BigInteger;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** Identity rules shared by import, export and dataset mutation. No SQL or file state. */
final class IdentityMapping {
    private IdentityMapping() { }

    static Reference withOrderPosition(Reference reference, Optional<BigInteger> position) {
        return new Reference(reference.target(), reference.targetBasket(), reference.external(), position);
    }

    static TransferIdentity objectIdentity(DbMapping mapping, IdOrigin origin, Table root, BasketId bid, String tid) {
        var value = Optional.ofNullable(tid).map(id -> storedTid(root, id));
        return new TransferIdentity(bid, Optional.empty(), value.map(id -> new TransferId(id, origin)),
                hasWireOid(mapping, root) ? value.map(ObjectOid::new) : Optional.empty(), Optional.empty());
    }

    static boolean hasWireOid(DbMapping mapping, Table root) {
        return mapping.version() == LanguageVersion.ILI24 && root.oidDomain().isPresent();
    }

    static Reference readExternalTextReference(DbMapping mapping, SymbolRef target, String tid) {
        TransferIdentity.ObjectKey key = externalTextOid(mapping, target, tid)
                ? new ObjectOid(tid) : new TransferId(tid, IdOrigin.SOURCE);
        return new Reference(key, Optional.empty(), true, Optional.empty());
    }

    static String writeExternalTextReference(DbMapping mapping, SymbolRef target, Reference reference, String context) {
        String tid = reference.target().value();
        if (!reference.external() || reference.orderPosition().isPresent()
                || (reference.target() instanceof ObjectOid) != externalTextOid(mapping, target, tid)) {
            throw new DbException("Unsupported external text reference at " + context);
        }
        return tid;
    }

    private static boolean externalTextOid(DbMapping mapping, SymbolRef target, String tid) {
        // XTF 2.3 distinguishes an OID by its wire spelling. XTF 2.4 uses the model.
        return mapping.version() == LanguageVersion.ILI23 ? tid.indexOf(':') >= 0
                : DbMapping.oidDomain(mapping.plan(),
                        mapping.plan().object(target).orElseThrow()).isPresent();
    }

    static Optional<String> storedBid(String value) {
        return Optional.ofNullable(value).filter(bid -> !bid.isEmpty());
    }

    static boolean hasStableBasketOid(TopicDescriptor topic) {
        return topic.oidRules().stream().anyMatch(OidRule::basket);
    }

    static Optional<String> basketOid(DbMapping mapping, TopicDescriptor topic, BasketId bid) {
        var rule = topic.oidRules().stream().filter(ruleCandidate -> ruleCandidate.basket()).findFirst();
        if (rule.isEmpty()) return Optional.empty();
        if (Ili2dbLayout.UUID_OID.equals(DbMapping.oidDomain(mapping.plan(), rule.orElseThrow()))) {
            canonicalUuid(bid.value(), topic.name().declared().toString());
        }
        return mapping.version() == LanguageVersion.ILI24 ? Optional.of(bid.value()) : Optional.empty();
    }

    static String storedTid(Table table, String tid) {
        return table.uuidIdentity() ? canonicalUuid(tid, table.object().name().declared().toString()) : tid;
    }

    static String canonicalUuid(String tid, String context) {
        return uuid(tid, context).toString();
    }

    static UUID uuid(String tid, String context) {
        try {
            var parsed = UUID.fromString(tid);
            if (parsed.toString().equalsIgnoreCase(tid)) return parsed;
        } catch (IllegalArgumentException ignored) {
            // UUID.fromString also accepts abbreviated segments, which are not the ili2db wire form.
        }
        throw new DbException("Invalid UUID " + tid + " for " + context);
    }

    static String identifier(String value, String kind, String context) {
        if (value == null || value.isEmpty()) {
            throw new DbException("Missing " + kind + " in " + context);
        }
        return value;
    }

    // An alternative may use text even if another branch requires a UUID.
    static String alternativeKey(Table root, String tid) {
        return root.uuidIdentity() ? tid.toLowerCase(Locale.ROOT) : tid;
    }
}
