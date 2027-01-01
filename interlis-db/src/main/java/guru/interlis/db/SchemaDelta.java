package guru.interlis.db;

import guru.interlis.db.CatalogFacts.PhysicalColumns;
import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.DbMapping.Kind;
import guru.interlis.db.StoredLayout.AttributeName;
import guru.interlis.db.StoredLayout.MetadataScope;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.Modifier;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.RoleSlot;

import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static guru.interlis.db.CatalogFacts.key;
import static guru.interlis.db.CatalogFacts.readPhysicalColumns;
import static guru.interlis.db.CatalogFacts.requireColumns;
import static guru.interlis.db.CatalogFacts.requireIdPrimaryKey;
import static guru.interlis.db.CatalogFacts.requirePhysicalTable;
import static guru.interlis.db.Ili2dbLayout.T_TYPE;
import static guru.interlis.db.StoredLayout.qualifiedReferenceRoots;
import static guru.interlis.db.StoredLayout.readModelPlan;
import static guru.interlis.db.StoredLayout.readReferenceNames;
import static guru.interlis.db.StoredLayout.storedDeclarations;

/** A checked additive change. Existing class, role and reverse-column bindings are fixed. */
final class SchemaDelta {
    private final SchemaPlan additions;
    private final boolean createGeometryIndexes;
    private final Map<String, Binding> expected;

    private SchemaDelta(SchemaPlan additions, boolean createGeometryIndexes, Map<String, Binding> expected) {
        this.additions = additions;
        this.createGeometryIndexes = createGeometryIndexes;
        this.expected = Map.copyOf(expected);
    }

    static SchemaDelta plan(Database db, List<String> models, SchemaSources sources,
                            LayoutSettingsCodec.Settings settings, CancellationToken token) throws SQLException {
        db.setRowIdColumn(settings.rowIdColumn());
        var names = StoredLayout.namesForExtension(db, models, settings.inheritance(), settings.nameByTopic(), settings.naming());
        var candidate = SchemaPlan.plan(sources, db.profile(), settings.splitGeometries(), settings.crs(),
                settings.multiSrs(), settings.srsModels(), names, settings.inheritance(), settings.transformations(),
                settings.strokeArcs(), settings.enumOptions(), settings.schemaOptions(), !settings.sqlEnableNull(), token);
        var files = StoredLayout.newModelFiles(db, candidate.modelFiles(), token);
        var extension = candidate.withModelFiles(files);
        if (extension.addedTables().isEmpty() && files.isEmpty()) {
            throw new DbException("No new model tables or sources to add");
        }
        checkAdditiveExtension(db, extension, names, models, token);
        var expected = new HashMap<String, Binding>();
        var mapping = extension.mapping();
        var retained = mapping.tables().stream().map(table -> table.object().name().declared().toString())
                .filter(names::hasClass).collect(Collectors.toSet());
        var owners = retained.stream().map(MetadataScope::modelName).collect(Collectors.toSet());
        for (var group : modelGroups(mapping, owners)) {
            var stored = DbSchemaReader.read(db, group, token);
            for (var table : stored.tables()) {
                String path = table.object().name().declared().toString();
                if (retained.contains(path)) expected.put(path, Binding.of(stored, table, true));
            }
        }
        for (var path : retained) {
            if (!expected.containsKey(path)) throw new DbException("Missing existing table binding for " + path);
        }
        for (var table : extension.addedTables()) {
            expected.put(table.object().name().declared().toString(), Binding.of(mapping, table, false));
        }
        return new SchemaDelta(extension, settings.createGeometryIndexes(), expected);
    }

    void apply(Database db, CancellationToken token) throws SQLException {
        db.extend(additions, createGeometryIndexes, token);

        var transfer = additions.mapping().plan();
        var models = transfer.rootModels().stream().map(ref -> transfer.model(ref).orElseThrow().name().declared().last())
                .collect(Collectors.toSet());
        expected.keySet().stream().map(MetadataScope::modelName).forEach(models::add);
        var missing = new HashSet<>(expected.keySet());
        for (var group : modelGroups(additions.mapping(), models)) {
            var actual = DbSchemaReader.read(db, group, token);
            for (var table : actual.tables()) {
                String path = table.object().name().declared().toString();
                var binding = expected.get(path);
                if (binding == null) continue;
                if (!binding.equals(Binding.of(actual, table, binding.retained()))) {
                    throw new DbException("Unexpected table binding after model extension for " + path);
                }
                missing.remove(path);
            }
        }
        if (!missing.isEmpty()) throw new DbException("Missing table bindings after model extension: " + missing);
    }

    private static Collection<List<String>> modelGroups(DbMapping mapping, Set<String> models) {
        return mapping.plan().models().stream().filter(model -> models.contains(model.name().declared().last()))
                .collect(Collectors.groupingBy(model -> model.languageVersion(),
                        Collectors.mapping(model -> model.name().declared().last(), Collectors.toList()))).values();
    }

    // Compare across compiler snapshots by declared paths. New enum IDs are assigned during DDL.
    private record Field(String table, String owner, String path, Kind kind, List<String> names,
                         Optional<String> position, String target, Ili2dbLayout.AttributeTransformation transformation,
                         int dimensions, int epsg, Optional<DbEnumeration> enumeration) {
        static Field of(DbMapping mapping, String table, String owner, Column column, boolean retained) {
            String target = column.kind() == Kind.REFERENCE ? mapping.table(column.targetRelation()).name() : null;
            return new Field(table, owner, column.slot().name().declared().toString(), column.kind(), column.physicalNames(),
                    column.positionColumn(), target, column.transformation(), column.dimensions(), column.epsgCode(),
                    retained ? column.enumeration() : Optional.empty());
        }
    }

    private record Owner(String path, String parent, String column) { }

    private record Binding(String name, boolean retained, Set<Field> fields, Set<Owner> owners) {
        static Binding of(DbMapping mapping, DbMapping.Table table, boolean retained) {
            var fields = new HashSet<Field>();
            for (var column : table.columns()) fields.add(Field.of(mapping, table.name(), null, column, retained));
            for (var geometry : table.secondaryGeometries()) {
                fields.add(Field.of(mapping, geometry.table(), null, geometry.column(), retained));
            }
            for (var collection : table.directCollections()) {
                for (var column : collection.columns()) {
                    fields.add(Field.of(mapping, collection.table(), collection.ownerColumn(), column, retained));
                }
            }
            var owners = new HashSet<Owner>();
            for (var reverse : mapping.compositionColumns()) {
                if (!reverse.childRoot().equals(table.object().symbol())) continue;
                var composition = reverse.composition();
                owners.add(new Owner(composition.slot().name().declared().toString(),
                        mapping.table(composition.parent()).name(), reverse.ownerColumn()));
            }
            return new Binding(table.name(), retained, Set.copyOf(fields), Set.copyOf(owners));
        }
    }

    private static void checkAdditiveExtension(Database db, SchemaPlan extension, SqlNames names, List<String> models, CancellationToken token)
            throws SQLException {
        var mapping = extension.mapping();
        if (mapping.profile() != DbInheritance.Profile.NEW_CLASS) {
            checkStoredClassTargets(db, extension, names, models, token);
        }

        var newTables = extension.addedTables().stream().map(table -> table.object().symbol())
                .collect(Collectors.toSet());
        var existingColumns = new HashMap<String, PhysicalColumns>();
        for (var composition : mapping.compositionColumns()) {
            token.throwIfCancellationRequested();
            if (newTables.contains(composition.childRoot())) continue;
            String path = composition.composition().slot().name().declared().toString();
            String child = mapping.table(composition.childRoot()).name();
            String parent = mapping.table(composition.composition().parent()).name();
            String column = names.storedReference(path, child, parent, db.profile());
            if (column == null) {
                throw extensionChange(child, path, "a structure owner column for " + parent);
            }
            var physical = extensionColumns(db, existingColumns, child).types();
            if (!physical.containsKey(key(db, column))) {
                throw extensionChange(child, path, "the stored structure owner column " + column + " for " + parent);
            }
            requireColumns(db, child, physical, Map.of(column, Kind.REFERENCE));
        }

        checkExistingFields(extension, names, newTables, token);
        for (var type : mapping.objectStorage()) {
            token.throwIfCancellationRequested();
            var root = type.root();
            String path = type.object().name().declared().toString();
            if (newTables.contains(root.object().symbol()) || names.hasClass(path) || !root.hasDiscriminator()) continue;
            var physical = extensionColumns(db, existingColumns, root.name());
            if (!physical.types().containsKey(T_TYPE) || !physical.notNull().contains(T_TYPE)) {
                throw extensionChange(root.name(), path, Ili2dbLayout.TYPE_COLUMN + " as a non-null discriminator");
            }
            requireColumns(db, root.name(), physical.types(), Map.of(T_TYPE, Kind.TEXT));
            if (extension.schemaOptions().contains(Ili2dbLayout.SchemaOption.TYPE_CONSTRAINT)
                    && !type.object().modifiers().contains(Modifier.ABSTRACT)) {
                throw extensionChange(root.name(), path, "a new " + Ili2dbLayout.TYPE_COLUMN + " check value");
            }
        }
        checkStoredReferenceTargets(db, extension, names, token);
    }

    private static PhysicalColumns extensionColumns(Database db, Map<String, PhysicalColumns> columns, String table)
            throws SQLException {
        var physical = columns.get(table);
        if (physical == null) {
            physical = readPhysicalColumns(db, table);
            columns.put(table, physical);
        }
        return physical;
    }

    private static void checkStoredClassTargets(Database db, SchemaPlan extension, SqlNames names,
                                                List<String> models, CancellationToken token) throws SQLException {
        var mapping = extension.mapping();
        var newModels = extension.modelFiles().stream().flatMap(file -> storedDeclarations(file.modelNames()).keySet().stream())
                .collect(Collectors.toSet());
        newModels.addAll(models);
        for (var declaration : mapping.inheritance().declarations()) {
            token.throwIfCancellationRequested();
            var object = declaration.object();
            String path = object.name().declared().toString();
            if (object.kind() == SymbolKind.CLASS && !newModels.contains(MetadataScope.modelName(path)) && !names.hasClass(path)) {
                throw new DbException("Missing stored CLASSNAME mapping for " + path);
            }
        }
        var checkedTables = new HashSet<String>();
        for (var table : extension.addedTables()) {
            for (var column : table.columns()) {
                token.throwIfCancellationRequested();
                if (column.kind() != Kind.REFERENCE || !(column.slot() instanceof RoleSlot role) || !role.role().external()) continue;
                var target = mapping.table(column.targetRelation());
                if (names.hasClass(target.object().name().declared().toString()) && checkedTables.add(target.name())) {
                    requirePhysicalTable(db, target.name());
                    requireIdPrimaryKey(db, target.name());
                }
            }
        }
    }

    private static void checkExistingFields(SchemaPlan extension, SqlNames names, Set<SymbolRef> newTables,
                                            CancellationToken token) {
        var mapping = extension.mapping();
        var newSlots = new HashSet<SymbolRef>();
        for (var alias : mapping.inheritance().aliases()) {
            if (!names.hasClass(alias.object().name().declared().toString())) {
                for (var attribute : DbMapping.attributes(alias.object())) newSlots.add(attribute.symbol());
            }
        }
        for (var association : extension.addedAssociations()) newSlots.add(association.role().symbol());
        for (var table : mapping.tables()) {
            token.throwIfCancellationRequested();
            if (newTables.contains(table.object().symbol())) continue;
            String path = table.object().name().declared().toString();
            if (table.object().kind() == SymbolKind.STRUCTURE && names.nameOnly(path)) {
                throw extensionChange(table.name(), path, "a physical table for a reserved structure name");
            }
            for (var column : table.columns()) checkExistingField(table.name(), column, newSlots);
            for (var geometry : table.secondaryGeometries()) {
                checkExistingField(table.name(), geometry.column(), newSlots);
            }
            for (var collection : table.directCollections()) {
                var field = collection.element().slot();
                if (newSlots.contains(field.symbol())) {
                    throw extensionChange(table.name(), field.name().declared().toString(),
                            "a new collection table " + collection.table());
                }
            }
        }
    }

    private static void checkExistingField(String table, Column column, Set<SymbolRef> newSlots) {
        if (newSlots.contains(column.slot().symbol())) {
            throw extensionChange(table, column.slot().name().declared().toString(), "a new field or role column " + column.name());
        }
    }

    private static void checkStoredReferenceTargets(Database db, SchemaPlan extension, SqlNames names,
                                                    CancellationToken token) throws SQLException {
        var mapping = extension.mapping();
        var plan = mapping.plan();
        var affectedTargets = new LinkedHashMap<String, Set<String>>();
        for (var table : extension.addedTables()) {
            token.throwIfCancellationRequested();
            if (table.object().kind() != SymbolKind.CLASS) continue;
            for (var base = table.object().baseType().flatMap(plan::object); base.isPresent();
                 base = base.orElseThrow().baseType().flatMap(plan::object)) {
                var ancestor = base.orElseThrow();
                String path = ancestor.name().declared().toString();
                if (names.hasClass(path) && mapping.inheritance().referenceTables(ancestor.symbol()).contains(table.object().symbol())) {
                    affectedTargets.computeIfAbsent(path, unused -> new LinkedHashSet<>()).add(table.name());
                }
            }
        }
        if (affectedTargets.isEmpty()) return;

        // A stored reference may be declared in a model outside the new source closure.
        var storedNames = readReferenceNames(db, token);
        var slotsByModel = storedNames.keySet().stream().collect(Collectors.groupingBy(MetadataScope::modelName,
                LinkedHashMap::new, Collectors.toSet()));
        var compiledModels = plan.models().stream().map(model -> model.name().declared().last()).collect(Collectors.toSet());
        for (var entry : slotsByModel.entrySet()) {
            token.throwIfCancellationRequested();
            var source = compiledModels.contains(entry.getKey()) ? plan : readModelPlan(db, List.of(entry.getKey()), token);
            for (var object : source.objects()) {
                for (var slot : object.slots()) {
                    String path = slot.name().declared().toString();
                    if (!entry.getValue().contains(path)) continue;
                    var target = qualifiedReferenceRoots(source, slot).stream().filter(affectedTargets::containsKey)
                            .flatMap(root -> affectedTargets.get(root).stream()).sorted().findFirst();
                    if (target.isPresent()) {
                        String owner = storedNames.get(path).stream().map(AttributeName::owner).sorted().findFirst().orElseThrow();
                        throw extensionChange(owner, path, "a reference column for " + target.orElseThrow());
                    }
                }
            }
        }
    }

    private static DbException extensionChange(String table, String path, String reason) {
        return new DbException("Schema extension would change existing table " + table + " for " + path + " (requires " + reason + ")");
    }
}
