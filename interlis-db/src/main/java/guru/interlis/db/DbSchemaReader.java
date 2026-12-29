package guru.interlis.db;

import guru.interlis.db.CatalogFacts.CatalogTable;
import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.DbMapping.Composition;
import guru.interlis.db.DbMapping.CompositionColumn;
import guru.interlis.db.DbMapping.DirectCollection;
import guru.interlis.db.DbMapping.DirectCollectionValue;
import guru.interlis.db.DbMapping.Kind;
import guru.interlis.db.DbMapping.SecondaryGeometry;
import guru.interlis.db.DbMapping.Table;
import guru.interlis.db.LayoutSettingsCodec.Settings;
import guru.interlis.db.StoredLayout.AttributeName;
import guru.interlis.db.StoredLayout.AttributeNames;
import guru.interlis.db.StoredLayout.MetadataScope;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.AlignmentType;
import guru.interlis.model.EnumerationType;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.model.TextType;
import guru.interlis.transfer.AttributeSlot;
import guru.interlis.transfer.TransferPlan;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static guru.interlis.db.CatalogFacts.bindAdditionalColumns;
import static guru.interlis.db.CatalogFacts.bindGeometry;
import static guru.interlis.db.CatalogFacts.bindPosition;
import static guru.interlis.db.CatalogFacts.bindRowIdentity;
import static guru.interlis.db.CatalogFacts.checkApplicationColumns;
import static guru.interlis.db.CatalogFacts.checkImportTables;
import static guru.interlis.db.CatalogFacts.checkSystemTables;
import static guru.interlis.db.CatalogFacts.enumeration;
import static guru.interlis.db.CatalogFacts.key;
import static guru.interlis.db.CatalogFacts.physicalColumns;
import static guru.interlis.db.CatalogFacts.readCatalog;
import static guru.interlis.db.CatalogFacts.readEnumTables;
import static guru.interlis.db.CatalogFacts.readPhysicalColumns;
import static guru.interlis.db.CatalogFacts.requireColumns;
import static guru.interlis.db.CatalogFacts.requireForeignKey;
import static guru.interlis.db.CatalogFacts.requireGeometryColumn;
import static guru.interlis.db.CatalogFacts.requireIdPrimaryKey;
import static guru.interlis.db.CatalogFacts.requireSecondaryOwner;
import static guru.interlis.db.DbMapping.unsupported;
import static guru.interlis.db.Ili2dbLayout.T_BASKET;
import static guru.interlis.db.Ili2dbLayout.T_SEQ;
import static guru.interlis.db.Ili2dbLayout.foldedName;
import static guru.interlis.db.StoredLayout.bindOtherStructureOwners;
import static guru.interlis.db.StoredLayout.ignoreOtherModelCopies;
import static guru.interlis.db.StoredLayout.readModelPlan;
import static guru.interlis.db.StoredLayout.readSettings;
import static guru.interlis.db.StoredLayout.smart1Subtypes;
import static guru.interlis.db.StoredLayout.storedReferenceSubtypes;

/** Binds a checked model to the mappings and physical catalog of an existing ili2db schema. */
final class DbSchemaReader {
    private DbSchemaReader() { }

    static DbMapping read(Database db, List<String> selectedModels, CancellationToken token) throws SQLException {
        return read(db, selectedModels, List.of(), token);
    }

    static DbMapping read(Database db, List<String> selectedModels, List<String> outputModels, CancellationToken token)
            throws SQLException {
        token.throwIfCancellationRequested();
        String modelName = String.join(", ", selectedModels);
        var settings = readSettings(db, selectedModels);
        db.setRowIdColumn(settings.rowIdColumn());
        var models = new LinkedHashSet<>(settings.srsModels().map(DbCrsPair.Models::names).orElse(selectedModels));
        var compiledModels = new LinkedHashSet<>(models);
        compiledModels.addAll(outputModels);
        var initialPlan = readModelPlan(db, List.copyOf(compiledModels), token);
        var additionalTypes = switch (settings.inheritance()) {
            case SMART1 -> smart1Subtypes(db, initialPlan, token);
            case SMART2 -> storedReferenceSubtypes(db, initialPlan, token);
            case NEW_CLASS -> Set.<String>of();
        };
        var expandedModels = new LinkedHashSet<>(compiledModels);
        additionalTypes.stream().sorted().map(MetadataScope::modelName).forEach(expandedModels::add);
        TransferPlan plan = expandedModels.equals(compiledModels)
                ? initialPlan : readModelPlan(db, List.copyOf(expandedModels), token);
        var version = plan.model(plan.rootModels().getFirst()).orElseThrow().languageVersion();
        if (plan.rootModels().stream().map(ref -> plan.model(ref).orElseThrow().languageVersion())
                .anyMatch(language -> language != version)) {
            throw new DbException("Selected transfer models must use the same INTERLIS language version: " + modelName);
        }

        var crsPair = settings.srsModels().map(pair -> new DbCrsPair(plan, pair, settings.crs(pair.original()),
                settings.crs(pair.alternate())));
        var requestedRoots = plan.rootModels().stream().filter(ref ->
                selectedModels.contains(plan.model(ref).orElseThrow().name().declared().last())).toList();
        if (version == LanguageVersion.ILI24) {
            for (var target : plan.models()) {
                String name = target.name().declared().last();
                if (outputModels.contains(name) && !target.symbol().equals(target.name().canonical())) {
                    throw unsupported("XTF 2.4 exports require the original model instead of " + name);
                }
            }
        }
        var roots = DbMapping.storageRoots(plan, crsPair).stream().filter(ref -> plan.models().stream().anyMatch(model ->
                model.name().canonical().equals(ref) && models.contains(model.name().declared().last()))).toList();
        var candidates = DbMapping.storageObjects(plan, roots, additionalTypes, token);
        if (!settings.multiSrs() && plan.topics().stream()
                .anyMatch(topic -> plan.rootModels().contains(topic.model()) && DbDomains.deferred(topic))) {
            throw unsupported("deferred generic domains require SETTINGS.useEpsgInNames");
        }
        var mappedModels = new HashSet<>(selectedModels);
        roots.stream().map(ref -> plan.model(ref).orElseThrow().name().declared().last()).forEach(mappedModels::add);
        var enumDefinitions = new LinkedHashMap<String, String>();
        var enumLookup = settings.enumOptions().lookup();
        List<String> alignments = List.of();
        List<DbEnumLookup.Definition> definitions = List.of();
        if (enumLookup == DbEnumOptions.Lookup.PER_DEFINITION || enumLookup == DbEnumOptions.Lookup.WITH_ID) {
            definitions = DbEnumLookup.definitions(plan, roots, candidates, token);
            for (var definition : definitions) {
                var declaration = definition.declaration();
                var storedDefinition = enumLookup == DbEnumOptions.Lookup.WITH_ID
                        ? DbEnumLookup.root(plan, declaration) : declaration;
                enumDefinitions.put(DbEnumLookup.name(plan, declaration), DbEnumLookup.name(plan, storedDefinition));
            }
            alignments = DbEnumLookup.alignmentKinds(plan, candidates).stream().map(DbEnumeration::alignmentName).toList();
            for (var name : alignments) enumDefinitions.put(name, name);
            if (enumLookup == DbEnumOptions.Lookup.PER_DEFINITION && DbEnumLookup.hasBoolean(plan, candidates)) {
                enumDefinitions.put(DbEnumLookup.BOOLEAN_DEFINITION, DbEnumLookup.BOOLEAN_DEFINITION);
            }
        }
        var enumTableNames = new HashSet<>(enumDefinitions.values());
        var scope = new MetadataScope(mappedModels, candidates.stream()
                .map(object -> object.name().declared().toString()).collect(Collectors.toSet()), enumTableNames);
        var storedLayout = StoredLayout.read(db, scope);
        var classNames = storedLayout.classNames();
        var unselectedOwners = storedLayout.unselectedOwners();
        var attrNames = storedLayout.attributes();
        var transformations = storedLayout.transformations();
        // 5.5.2 may reserve a name for an unused imported structure subtype without installing it.
        // Never omit a selected or directly referenced type, or accept partial metadata for an existing table.
        var omitted = new HashSet<SymbolRef>();
        for (var type : candidates) {
            String path = type.name().declared().toString();
            if (type.kind() == SymbolKind.STRUCTURE && type.baseType().isPresent() && !roots.contains(type.model())
                    && classNames.containsKey(path) && !transformations.classes().containsKey(path)
                    && !storedLayout.inheritance().containsKey(path)
                    && !CatalogFacts.hasPhysicalTable(db, classNames.get(path))) omitted.add(type.symbol());
        }
        var selected = omitted.isEmpty() ? candidates : DbMapping.storageObjects(plan, roots, additionalTypes, omitted, token);
        if (!omitted.isEmpty()) {
            selected.forEach(type -> omitted.remove(type.symbol()));
            for (var ref : omitted) classNames.remove(plan.object(ref).orElseThrow().name().declared().toString());
        }
        DbMapping.checkBasketLayout(plan, selected, settings.schemaOptions());
        DbMapping.checkLayout(plan, selected, settings.inheritance(), settings.enumOptions(), settings.sqlEnableNull());
        var usedAttributeTransformations = new HashSet<String>();
        var wrappedGeometries = DbWrappedGeometry.discover(plan, selected,
                field -> transformations.attributes().get(field.name().declared().toString()));
        var geometryComponents = wrappedGeometries.values().stream().map(binding -> binding.component().symbol())
                .collect(Collectors.toSet());
        var inheritance = storedLayout.inheritance();
        var usedNames = new HashSet<String>();
        var rules = MappingRules.describe(plan, selected, settings.inheritance(), object -> {
            String path = object.name().declared().toString();
            String name = classNames.remove(path);
            if (name == null || !usedNames.add(key(db, name))) {
                throw new DbException("Missing or inconsistent CLASSNAME/TRAFO mapping for " + path);
            }
            String expectedBase = object.baseType().flatMap(plan::object)
                    .map(base -> base.name().declared().toString()).orElse(null);
            if (!inheritance.containsKey(path) || !Objects.equals(expectedBase, inheritance.remove(path))) {
                throw new DbException("Missing or inconsistent INHERITANCE mapping for " + path);
            }
            return name;
        });
        var names = new HashMap<>(rules.names());
        var linkRoles = rules.linkRoles();
        var associations = rules.associations();
        var layout = rules.bind(plan, selected, settings.inheritance(),
                settings.schemaOptions().contains(Ili2dbLayout.SchemaOption.TYPE_DISCRIMINATOR), transformations.classes(),
                omitted.stream().map(ref -> plan.object(ref).orElseThrow().baseType().orElseThrow()).collect(Collectors.toSet()));
        for (var view : DbViews.declarations(plan, new SqlNames()).keySet()) {
            if (!classNames.containsKey(view)) continue; // Older interlis-db schemas omit virtual views.
            if (!DbInheritance.Strategy.NEW_CLASS.value.equals(transformations.classes().remove(view))
                    || !usedNames.add(key(db, classNames.remove(view)))) {
                throw new DbException("Inconsistent view mapping for " + view);
            }
        }
        if (!transformations.classes().isEmpty() || !inheritance.isEmpty()) {
            throw new DbException("Extra CLASSNAME/TRAFO/INHERITANCE mappings for " + modelName);
        }
        checkSystemTables(db);
        if (settings.schemaOptions().contains(Ili2dbLayout.SchemaOption.IMPORT_TABS)) checkImportTables(db);
        if (enumLookup == DbEnumOptions.Lookup.WITH_ID) {
            var stored = DbEnumLookup.storedDefinitions(plan, definitions, layout).stream()
                    .map(definition -> DbEnumLookup.name(plan, definition.declaration())).collect(Collectors.toSet());
            stored.addAll(alignments);
            enumDefinitions.keySet().retainAll(stored);
        }
        var enumerations = readEnumTables(db, classNames, usedNames, enumDefinitions, enumLookup, token);
        for (var alias : layout.aliases()) {
            names.put(alias.object().symbol(), names.get(alias.owner()));
        }
        for (var association : associations) {
            if (association.linkTable() && layout.referenceTables(association.owner()).size() != 1) {
                throw unsupported("embedded link table with multiple owner tables at " + association.object().name().declared());
            }
        }
        var catalog = readCatalog(db, plan, layout.relations(), settings, token);
        var tables = new ArrayList<Table>();
        var compositions = new ArrayList<CompositionColumn>();
        for (var relation : layout.relations()) {
            token.throwIfCancellationRequested();
            var object = relation.object();
            var parent = catalog.get(object.symbol());
            var columns = new ArrayList<Column>();
            var secondary = new ArrayList<SecondaryGeometry>();
            var directCollections = new ArrayList<DirectCollection>();
            var roles = linkRoles.get(object.symbol());
            if (roles != null) {
                for (var role : roles) {
                    columns.addAll(bindReferences(db, parent, attrNames, layout, names,
                            role.columns(), role.slot().role().ordered(), settings));
                }
            }
            for (var contributor : relation.contributors()) {
                var defaults = settings.crs(plan.model(contributor.model()).orElseThrow().name().declared().last());
                for (var attr : DbMapping.storageAttributes(plan, settings.inheritance(), relation, contributor)) {
                    String storedPath = attr.name().declared().toString();
                    // Earlier interlis-db versions recorded a copied text field under its base path.
                    if (attr.member().overridden() && !attrNames.hasOwner(storedPath, parent.name())
                            && DbStructureShape.type(plan, attr) instanceof TextType) {
                        var base = DbMapping.baseAttribute(plan, attr.attribute());
                        var basePath = DbDomains.name(plan, new SymbolRef(plan.snapshotId(), base.id()));
                        if (attrNames.hasOwner(basePath, parent.name())) storedPath = basePath;
                    }
                    String path = storedPath;
                    var transformation = transformations.attributes().get(path);
                    if (transformation == Ili2dbLayout.AttributeTransformation.CATALOGUE_REFERENCE) {
                        var binding = DbCatalogueReference.describe(plan, attr)
                                .orElseThrow(() -> unsupported("catalogue reference at " + path));
                        if (settings.inheritance() == DbInheritance.Profile.SMART1) {
                            throw unsupported("catalogue reference inheritance at " + path);
                        }
                        columns.addAll(bindReferences(db, parent, attrNames, layout, names,
                                DbMapping.catalogueColumn(plan, contributor, attr, binding), false, settings));
                        usedAttributeTransformations.add(path);
                        continue;
                    }
                    if (transformation == Ili2dbLayout.AttributeTransformation.MULTILINGUAL
                            || transformation == Ili2dbLayout.AttributeTransformation.LOCALISED) {
                        var binding = DbTextExpansion.describe(plan, attr, transformation)
                                .orElseThrow(() -> unsupported("text expansion at " + path));
                        var mapping = attrNames.take(path, parent.name(), null);
                        var column = DbMapping.textColumn(attr, mapping.name(), binding);
                        columns.add(bindColumn(db, parent, names, layout, column, mapping, path, settings));
                        usedAttributeTransformations.add(path);
                        continue;
                    }
                    if (transformation == Ili2dbLayout.AttributeTransformation.EXPANDED_STRUCTURE
                            || transformation == Ili2dbLayout.AttributeTransformation.EXPANDED_ARRAY) {
                        var binding = DbExpandedStructure.bind(plan, attr, names, layout,
                                field -> transformations.attributes().get(field.name().declared().toString())
                                        == Ili2dbLayout.AttributeTransformation.EXPANDED_STRUCTURE, (field, kind, target) -> {
                                    settings.enumOptions().checkExpandedField(kind, field);
                                    String targetName = target.map(names::get).orElse(null);
                                    var stored = attrNames.take(field, parent.name(), targetName);
                                    useColumn(db, parent, stored, field);
                                    if (target.isPresent()) {
                                        requireTarget(db, targetName, stored, field);
                                    } else if (stored.target() != null) {
                                        throw new DbException("Unexpected ATTRNAME.target for " + field);
                                    }
                                    requireColumns(db, parent.name(), parent.columns(), Map.of(stored.name(), kind));
                                    return stored.name();
                                });
                        var column = DbMapping.expandedColumn(plan, attr, binding);
                        if (transformation != column.transformation()) throw unsupported("expanded TRAFO at " + path);
                        if (binding.direct()) {
                            for (var group : binding.groups()) {
                                var field = group.fields().getFirst();
                                if (field.kind() == Kind.REFERENCE) {
                                    requireForeignKey(db, parent.name(), field.name(), names.get(field.targetRelation()), group.path());
                                }
                            }
                        }
                        columns.add(column);
                        usedAttributeTransformations.add(path);
                        continue;
                    }
                    if (transformation == Ili2dbLayout.AttributeTransformation.JSON_STRUCTURE) {
                        var stored = attrNames.take(path, parent.name(), null);
                        useColumn(db, parent, stored, path);
                        if (stored.target() != null) throw new DbException("Unexpected ATTRNAME.target for " + path);
                        String expected = db.catalog().jsonType();
                        if (!expected.equals(parent.columns().get(key(db, stored.name())))) {
                            throw new DbException("Expected " + expected + " for JSON column " + parent.name() + "." + stored.name());
                        }
                        columns.add(DbMapping.jsonColumn(plan, attr, stored.name(), DbJsonValue.describe(plan, attr)));
                        usedAttributeTransformations.add(path);
                        continue;
                    }
                    if (transformation == Ili2dbLayout.AttributeTransformation.ARRAY) {
                        var binding = DbArray.describe(plan, layout, object, attr, db.profile(), settings.schemaOptions());
                        if (settings.enumOptions().numeric() && binding.type() instanceof AlignmentType) {
                            throw unsupported("numeric enumeration options for alignment array at " + path);
                        }
                        if (binding.kind() == Kind.ENUMERATION && settings.enumOptions().numeric()) {
                            var encoding = settings.enumOptions().itfCodes()
                                    ? DbEnumeration.itfCodes((EnumerationType) binding.type(), path)
                                    : enumeration(enumerations, DbEnumLookup.name(plan, binding.enumDefinition(plan, attr)));
                            binding = binding.withEnumeration(encoding);
                        }
                        var stored = attrNames.take(path, parent.name(), null);
                        useColumn(db, parent, stored, path);
                        if (binding.target().isPresent()) {
                            String target = names.get(binding.target().orElseThrow());
                            requireTarget(db, target, stored, path);
                            if (binding.idTarget().isPresent()) requireForeignKey(db, parent.name(), stored.name(), target, path);
                        } else if (stored.target() != null) {
                            throw new DbException("Unexpected ATTRNAME.target for " + path);
                        }
                        String expected = db.catalog().arrayType(binding);
                        if (!expected.equals(parent.columns().get(key(db, stored.name())))) {
                            throw new DbException("Expected " + expected + " for array column " + parent.name() + "." + stored.name());
                        }
                        columns.add(DbMapping.arrayColumn(plan, attr, stored.name(), binding));
                        usedAttributeTransformations.add(path);
                        continue;
                    }
                    var directCollection = DbMapping.describeDirectCollection(plan, relation, attr, settings.inheritance(),
                            settings.sqlEnableNull(), settings.schemaOptions(), settings.enumOptions(), defaults);
                    if (directCollection.isPresent() && !directCollection.orElseThrow().inline()) {
                        String secondaryKey = Ili2dbLayout.secondaryClass(path, object.name().declared().toString());
                        String table = classNames.remove(secondaryKey);
                        String transformed = transformations.secondary().remove(DbMapping.directCollectionTransformation(attr, object));
                        if (table == null || transformed == null || !key(db, table).equals(key(db, transformed))
                                || !usedNames.add(key(db, table)) || db.profile().names().reservedTable(foldedName(table))) {
                            throw new DbException("Inconsistent direct collection CLASSNAME/TRAFO mapping for " + path);
                        }
                        directCollections.add(bindDirectCollection(db, plan, directCollection.orElseThrow(), attrNames,
                                layout, names, parent.name(), table, path, settings, enumerations));
                        continue;
                    }
                    var wrapped = wrappedGeometries.get(attr.symbol());
                    var composition = wrapped == null && directCollection.isEmpty() ? DbMapping.describeComposition(plan, object, attr)
                            : Optional.<Composition>empty();
                    if (composition.isPresent()) {
                        var binding = composition.orElseThrow();
                        var rootsForOwner = new LinkedHashSet<>(DbMapping.compositionRoots(layout, binding));
                        if (settings.inheritance() == DbInheritance.Profile.SMART2) {
                            // Only Smart2 copies fields below a concrete branch root. Earlier versions
                            // allocated additional owner columns on those descendant tables.
                            for (var type : layout.referenceTables(binding.child())) {
                                var table = catalog.get(type);
                                if (table != null && attrNames.hasOwner(path, table.name())) rootsForOwner.add(type);
                            }
                        }
                        for (var root : rootsForOwner) {
                            var child = catalog.get(root);
                            if (child == null) throw unsupported("structure storage at " + path);
                            var mapping = attrNames.take(path, child.name(), parent.name());
                            useColumn(db, child, mapping, path);
                            requireColumns(db, child.name(), child.columns(), Map.of(mapping.name(), Kind.REFERENCE));
                            compositions.add(new CompositionColumn(binding, root, mapping.name()));
                        }
                        continue;
                    }
                    var declaration = attr.member().overridden() ? object : contributor;
                    var columnCrs = defaults;
                    if (wrapped != null) {
                        var componentModel = plan.object(wrapped.element()).orElseThrow().model();
                        columnCrs = settings.crs(plan.model(componentModel).orElseThrow().name().declared().last());
                        usedAttributeTransformations.add(path);
                    }
                    var bindings = directCollection.isPresent() ? directCollection.orElseThrow().columns()
                            : DbMapping.storageColumns(plan, declaration, attr, columnCrs, crsPair, wrapped,
                                    geometryComponents.contains(attr.symbol()), settings.sqlEnableNull());
                    for (var described : bindings) {
                        if (described.kind() == Kind.REFERENCE) {
                            columns.addAll(bindReferences(db, parent, attrNames, layout, names, described, false, settings));
                            continue;
                        }
                        String attribute = Ili2dbLayout.geometryAttribute(path, described.epsgCode(), settings.multiSrs());
                        String owner = object.name().declared().toString();
                        String secondaryKey = Ili2dbLayout.secondaryClass(attribute, owner);
                        String table = settings.splitGeometries() && described.kind().geometry() ? classNames.remove(secondaryKey) : null;
                        var mapping = attrNames.take(attribute, table == null ? parent.name() : table, null);
                        var column = described.withName(mapping.name()).withStrokeArcs(plan, settings.strokeArcs());
                        column = bindEnumeration(plan, column, settings.enumOptions(), enumerations);
                        if (settings.enumOptions().textColumns() && (column.kind() == Kind.ENUMERATION || column.kind() == Kind.BOOLEAN)) {
                            column = column.withEnumText(DbEnumText.describe(plan, column, settings.enumOptions().beautify()));
                        }
                        if (table != null) {
                            var secondaryTransformation = transformations.secondary()
                                    .remove(Ili2dbLayout.secondaryTransformation(path, owner, column.epsgCode()));
                            if (secondaryTransformation == null || !key(db, table).equals(key(db, secondaryTransformation))
                                    || !usedNames.add(key(db, table)) || db.profile().names().reservedTable(foldedName(table))) {
                                throw new DbException("Inconsistent secondary geometry CLASSNAME/TRAFO/ATTRNAME mapping for " + path);
                            }
                            secondary.add(bindSecondaryGeometry(db, column, mapping, parent.name(), table, path, settings));
                        } else {
                            columns.add(bindColumn(db, parent, names, layout, column, mapping, path, settings));
                        }
                    }
                }
                for (var association : DbMapping.associationsForOwner(associations, contributor.symbol())) {
                    if (association.linkTable()) continue;
                    columns.addAll(bindReferences(db, parent, attrNames, layout, names,
                            association.targetRole().columns(), association.ordered(), settings));
                }
            }
            if (settings.splitGeometries()) DbMapping.requireSingleGeometry(object, columns);
            db.geometry().checkTable(parent.name(), db.rowIdColumn(), columns.stream().filter(column -> column.kind().geometry()).toList());
            for (var geometry : secondary) db.geometry().checkTable(geometry.table(), db.rowIdColumn(), List.of(geometry.column()));
            tables.add(new Table(object, parent.name(), relation.base(), columns, relation.discriminator(),
                    relation.oidDomain(), relation.mixedTid() || settings.schemaOptions().contains(Ili2dbLayout.SchemaOption.TID_COLUMN), secondary,
                    directCollections));
        }
        for (var table : tables) {
            var physical = catalog.get(table.object().symbol());
            if (table.object().kind() == SymbolKind.STRUCTURE && !table.subtype()
                    && !physical.columns().keySet().equals(physical.used())) {
                bindOtherStructureOwners(db, scope, physical);
            }
            checkApplicationColumns(db, physical.name(), physical.columns(), physical.used());
        }
        if (!classNames.isEmpty() || !transformations.secondary().isEmpty()) {
            throw new DbException("Extra CLASSNAME/TRAFO mappings for " + modelName);
        }
        for (var path : transformations.attributes().keySet()) {
            if (!usedAttributeTransformations.contains(path)) throw unsupported("attribute TRAFO entry for " + path);
        }
        if (settings.inheritance() != DbInheritance.Profile.NEW_CLASS) {
            unselectedOwners.removeAll(usedNames);
            attrNames.ignoreOwners(unselectedOwners);
            if (!attrNames.isEmpty()) {
                var roleOwners = associations.stream().filter(association -> !association.linkTable())
                        .collect(Collectors.toMap(association -> association.role().name().declared().toString(),
                                association -> plan.object(association.owner()).orElseThrow().name().declared().toString()));
                ignoreOtherModelCopies(db, scope, usedNames, attrNames, roleOwners);
            }
        }
        boolean mandatoryChecks = !settings.sqlEnableNull() && settings.inheritance() == DbInheritance.Profile.NEW_CLASS
                && settings.schemaOptions().contains(Ili2dbLayout.SchemaOption.MANDATORY_CHECKS);
        var writes = CatalogFacts.referenceWrites(db, tables, catalog, token);
        var mapping = new DbMapping(plan, version, tables, compositions, associations, crsPair, requestedRoots,
                layout, settings.schemaOptions(), writes, enumerations);
        if (mandatoryChecks) {
            for (var table : tables) {
                var physical = catalog.get(table.object().symbol()).columns();
                for (var column : table.columns()) {
                    if (!(column.slot() instanceof AttributeSlot) || !mapping.mandatoryCheckReference(table, column)) continue;
                    String path = column.slot().name().declared().toString();
                    var name = attrNames.take(path, table.name(), null);
                    if (name.target() != null || physical.containsKey(key(db, name.name()))) {
                        throw new DbException("Invalid mandatory check ATTRNAME mapping for " + path);
                    }
                }
            }
        }
        if (!attrNames.isEmpty()) throw new DbException("Extra ATTRNAME mappings for " + modelName);
        mapping.checkEnumLookupIds(settings.enumOptions());
        db.profile().validate(db.access(), mapping, false);
        return mapping;
    }

    private static Column bindColumn(Database db, CatalogTable table,
                                     Map<SymbolRef, String> tables, DbInheritance layout, Column column, AttributeName mapping,
                                     String path, Settings settings)
            throws SQLException {
        useColumn(db, table, mapping, path);
        if (column.target().isPresent()) {
            requireTarget(db, referenceTargetName(tables, layout, column), mapping, path);
        } else if (mapping.target() != null) {
            throw new DbException("Unexpected ATTRNAME.target for " + path);
        }
        if (column.kind().geometry()) {
            requireGeometryColumn(db, table.name(), table.columns(), column);
            return bindGeometry(db, table.name(), column, settings);
        }
        for (var name : column.physicalNames()) {
            boolean supplementary = !name.equals(column.name());
            if (supplementary && !table.used().add(key(db, name))) {
                throw new DbException("Inconsistent supplementary column " + name + " for " + path);
            }
            Kind physical = column.scalarText(settings.schemaOptions()) || (supplementary && column.enumText().isPresent()) ? Kind.TEXT
                    : column.enumeration().isPresent() ? Kind.REFERENCE : column.kind();
            requireColumns(db, table.name(), table.columns(), Map.of(name, physical));
        }
        return column;
    }

    private static SecondaryGeometry bindSecondaryGeometry(Database db, Column column, AttributeName mapping,
                                                           String parent, String table, String path, Settings settings)
            throws SQLException {
        if (!column.kind().geometry() || mapping.target() != null || Ili2dbLayout.TECHNICAL_COLUMNS.contains(key(db, column.name()))
                || key(db, db.rowIdColumn()).equals(key(db, column.name()))) {
            throw new DbException("Invalid secondary geometry column for " + path);
        }
        var physical = physicalColumns(db, table);
        var used = bindRowIdentity(db, table, physical, settings);
        requireGeometryColumn(db, table, physical, column);
        requireIdPrimaryKey(db, table);
        used.add(key(db, column.name()));
        bindAdditionalColumns(db, table, physical, used, settings);
        checkApplicationColumns(db, table, physical, used);

        requireSecondaryOwner(db, table, parent, path);
        return new SecondaryGeometry(table, bindGeometry(db, table, column, settings));
    }

    private static Column bindEnumeration(TransferPlan plan, Column column, DbEnumOptions options,
                                          Map<String, DbEnumeration> enumerations) {
        options.checkAlignment(plan, column);
        if (column.kind() != Kind.ENUMERATION) return column;
        if (options.itfCodes()) return column.withItfCodes();
        if (options.lookup() != DbEnumOptions.Lookup.WITH_ID) return column;

        String definition = column.effectiveType().orElseThrow() instanceof AlignmentType alignment
                ? DbEnumeration.alignmentName(alignment.alignment())
                : DbEnumLookup.name(plan, DbEnumeration.definition(plan, (AttributeSlot) column.slot()));
        return column.withEnumeration(enumeration(enumerations, definition));
    }

    private static DirectCollection bindDirectCollection(Database db, TransferPlan plan, DirectCollectionValue collection,
                                                         AttributeNames names, DbInheritance layout, Map<SymbolRef, String> tableNames,
                                                         String parent, String table, String path, Settings settings,
                                                         Map<String, DbEnumeration> enumerations)
            throws SQLException {
        var column = collection.element();
        var reverse = names.take(path, table, parent);
        var physical = readPhysicalColumns(db, table);
        var used = bindRowIdentity(db, table, physical.types(), settings);
        requireIdPrimaryKey(db, table);
        requireColumns(db, table, physical.types(), Map.of(T_SEQ, Kind.REFERENCE));
        used.add(T_SEQ);
        bindAdditionalColumns(db, table, physical.types(), used, settings);
        var catalog = new CatalogTable(table, physical.types(), physical.notNull(), used);
        useColumn(db, catalog, reverse, path);
        requireColumns(db, table, physical.types(), Map.of(reverse.name(), Kind.REFERENCE));
        if (!physical.notNull().contains(key(db, reverse.name()))
                || (settings.schemaOptions().contains(Ili2dbLayout.SchemaOption.BASKET_COLUMN)
                && !physical.notNull().contains(T_BASKET))) {
            throw new DbException("Expected non-null basket and owner columns in " + table + " for " + path);
        }
        requireForeignKey(db, table, reverse.name(), parent, path);
        var elements = column.kind() == Kind.REFERENCE
                ? DbMapping.referenceAlternatives(layout, List.of(column), false, settings.schemaOptions()) : List.of(column);
        var columns = new ArrayList<Column>();
        for (var element : elements) {
            String target = referenceTargetName(tableNames, layout, element);
            var value = names.take(path, table, target);
            var named = bindEnumeration(plan, element.withName(value.name()), settings.enumOptions(), enumerations);
            if (settings.enumOptions().textColumns() && (named.kind() == Kind.ENUMERATION || named.kind() == Kind.BOOLEAN)) {
                named = named.withEnumText(DbEnumText.describe(plan, named, settings.enumOptions().beautify()));
            }
            columns.add(bindColumn(db, catalog, tableNames, layout, named, value, path, settings));
            if (element.kind() == Kind.REFERENCE) requireForeignKey(db, table, value.name(), target, path);
        }
        checkApplicationColumns(db, table, physical.types(), used);
        return new DirectCollection(table, reverse.name(), columns, collection.kind());
    }

    private static void useColumn(Database db, CatalogTable table, AttributeName mapping, String path) {
        if (!key(db, table.name()).equals(key(db, mapping.owner())) || !table.used().add(key(db, mapping.name()))) {
            throw new DbException("Missing or inconsistent ATTRNAME mapping for " + path);
        }
    }

    private static List<Column> bindReferences(Database db, CatalogTable table, AttributeNames names,
                                                DbInheritance layout, Map<SymbolRef, String> tableNames,
                                                Column reference, boolean ordered, Settings settings) throws SQLException {
        return bindReferences(db, table, names, layout, tableNames, List.of(reference), ordered, settings);
    }

    private static List<Column> bindReferences(Database db, CatalogTable table, AttributeNames names,
                                                DbInheritance layout, Map<SymbolRef, String> tableNames,
                                                List<Column> references, boolean ordered, Settings settings) throws SQLException {
        var columns = new ArrayList<Column>();
        for (var reference : DbMapping.referenceAlternatives(layout, references, ordered, settings.schemaOptions())) {
            String path = reference.slot().name().declared().toString();
            String targetName = referenceTargetName(tableNames, layout, reference);
            var binding = names.take(path, table.name(), targetName);
            var column = bindColumn(db, table, tableNames, layout, reference.withName(binding.name()), binding, path, settings);
            if (column.kind() == Kind.REFERENCE && (settings.inheritance() == DbInheritance.Profile.SMART2
                    || reference.catalogueReference().isPresent() || references.size() > 1)) {
                requireForeignKey(db, table.name(), binding.name(), targetName, path);
            }
            columns.add(ordered ? bindPosition(db, table, column) : column);
        }
        return columns;
    }

    private static String referenceTargetName(Map<SymbolRef, String> tables, DbInheritance layout, Column column) {
        return column.target().map(target -> column.kind() == Kind.REFERENCE_TEXT
                ? layout.declaredName(target) : tables.get(column.targetRelation())).orElse(null);
    }

    private static void requireTarget(Database db, String expected, AttributeName mapping, String path) {
        if (expected == null || mapping.target() == null || !key(db, expected).equals(key(db, mapping.target()))) {
            throw new DbException("Inconsistent ATTRNAME.target for " + path);
        }
    }
}
