package guru.interlis.db;

import guru.interlis.db.DbMapping.AssociationRole;
import guru.interlis.db.DbMapping.EmbeddedAssociation;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.ObjectDescriptor;
import guru.interlis.transfer.TransferPlan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Classifies roles before choosing new inheritance strategies or binding the recorded ones. */
record MappingRules(Map<SymbolRef, String> names, List<EmbeddedAssociation> associations,
                    Map<SymbolRef, List<AssociationRole>> linkRoles) {
    static MappingRules describe(TransferPlan plan, List<ObjectDescriptor> objects, DbInheritance.Profile profile,
                                 Function<ObjectDescriptor, String> sqlName) {
        var names = new HashMap<SymbolRef, String>();
        var associations = new ArrayList<EmbeddedAssociation>();
        var links = new HashMap<SymbolRef, List<AssociationRole>>();
        for (var object : objects) {
            String name = sqlName.apply(object);
            if (object.kind() == SymbolKind.ASSOCIATION) {
                var roles = DbMapping.describeRoles(plan, object);
                var embedded = DbMapping.embeddedAssociation(plan, object, name, roles, profile);
                if (embedded.isPresent()) {
                    associations.add(embedded.orElseThrow());
                    if (!embedded.orElseThrow().linkTable()) continue;
                }
                if (object.baseType().isEmpty()) links.put(object.symbol(), roles);
            }
            names.put(object.symbol(), name);
        }
        return new MappingRules(Map.copyOf(names), List.copyOf(associations), Map.copyOf(links));
    }

    Set<SymbolRef> referencedTypes() {
        var referenced = new HashSet<SymbolRef>();
        linkRoles.values().forEach(roles -> roles.forEach(role -> referenced.addAll(role.targets())));
        associations.forEach(association -> referenced.addAll(association.targetRole().targets()));
        return referenced;
    }

    DbInheritance bind(TransferPlan plan, List<ObjectDescriptor> objects, DbInheritance.Profile profile,
                       boolean discriminator, Map<String, String> strategies, Set<SymbolRef> reservedBases) {
        var declarations = new ArrayList<DbInheritance.Declaration>();
        for (var object : objects) {
            String path = object.name().declared().toString();
            String strategy = strategies.remove(path);
            String table = names.get(object.symbol());
            if (table == null ? !Ili2dbLayout.EMBEDDED.equals(strategy)
                    : profile == DbInheritance.Profile.NEW_CLASS && !Ili2dbLayout.NEW_CLASS.equals(strategy)) {
                throw new DbException("Missing or inconsistent CLASSNAME/TRAFO mapping for " + path);
            }
            if (table != null) {
                declarations.add(new DbInheritance.Declaration(object, table, DbInheritance.storedStrategy(object, strategy)));
            }
        }
        return new DbInheritance(plan, declarations, profile, discriminator, reservedBases);
    }
}
