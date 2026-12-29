package guru.interlis.db;

import guru.interlis.db.DbMapping.Table;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;

import java.util.stream.Collectors;

import static guru.interlis.db.Ili2dbLayout.T_BASKET;
import static guru.interlis.db.Ili2dbLayout.T_ILI_TID;

/** SQL counterparts of the identity and basket rules. */
final class JdbcIdentity {
    private JdbcIdentity() { }

    static String basketField(DbMapping mapping, String alias) {
        // Keep the row cursor shape for schemas with no physical basket partition.
        return mapping.hasBasketColumn() ? alias + "." + T_BASKET : "0";
    }

    static String topicNames(DbMapping mapping, Table table) {
        return topicNames(mapping, table.object().symbol());
    }

    static String topicNames(DbMapping mapping, SymbolRef type) {
        var object = mapping.plan().object(type).orElseThrow();
        return mapping.storedTopicNames(object.topic().orElseThrow()).stream()
                .map(name -> "'" + name.replace("'", "''") + "'").collect(Collectors.joining(", ", "(", ")"));
    }

    /** Class rows in a shared structure root have their own identity instead of a structure owner. */
    static String classDiscriminators(DbMapping mapping, Table root) {
        return mapping.objectStorage().stream().filter(type -> type.root().equals(root)
                        && type.object().kind() == SymbolKind.CLASS)
                .map(type -> SchemaSql.literal(type.discriminator())).collect(Collectors.joining(", ", "(", ")"));
    }

    static String tidExpression(Table table, String alias) {
        String column = alias + "." + T_ILI_TID;
        return table.uuidIdentity() ? "lower(CAST(" + column + " AS text))" : column;
    }
}
