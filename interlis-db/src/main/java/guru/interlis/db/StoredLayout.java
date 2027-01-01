package guru.interlis.db;

import guru.interlis.compiler.AnalysisBudget;
import guru.interlis.db.CatalogFacts.CatalogTable;
import guru.interlis.db.DbMapping.Kind;
import guru.interlis.db.LayoutSettingsCodec.Settings;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.CollectionType;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.Origin;
import guru.interlis.model.ReferenceType;
import guru.interlis.model.SymbolId;
import guru.interlis.model.SymbolRef;
import guru.interlis.model.TypeRef;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import guru.interlis.transfer.AttributeSlot;
import guru.interlis.transfer.RoleSlot;
import guru.interlis.transfer.TransferPlan;
import guru.interlis.transfer.TransferSlot;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static guru.interlis.db.CatalogFacts.checkSystemTables;
import static guru.interlis.db.CatalogFacts.key;
import static guru.interlis.db.CatalogFacts.requireColumns;
import static guru.interlis.db.CatalogFacts.requireMetadataColumns;
import static guru.interlis.db.CatalogFacts.required;
import static guru.interlis.db.CatalogFacts.searchPattern;
import static guru.interlis.db.DbMapping.unsupported;
import static guru.interlis.db.Ili2dbLayout.ATTRNAME;
import static guru.interlis.db.Ili2dbLayout.CLASSNAME;
import static guru.interlis.db.Ili2dbLayout.INHERITANCE;
import static guru.interlis.db.Ili2dbLayout.INHERITANCE_TAG;
import static guru.interlis.db.Ili2dbLayout.MAX_MODEL_CHARACTERS;
import static guru.interlis.db.Ili2dbLayout.MODEL;
import static guru.interlis.db.Ili2dbLayout.NEW_CLASS;
import static guru.interlis.db.Ili2dbLayout.PREFIX;
import static guru.interlis.db.Ili2dbLayout.SETTINGS;
import static guru.interlis.db.Ili2dbLayout.TRAFO;
import static guru.interlis.db.Ili2dbLayout.foldedName;

/** Scoped ili2db mappings. A binder consumes each applicable mapping exactly once. */
record StoredLayout(Map<String, String> classNames, Set<String> unselectedOwners, AttributeNames attributes,
                    Transformations transformations, Map<String, String> inheritance) {
    static StoredLayout read(Database db, MetadataScope scope) throws SQLException {
        var classes = readClassNames(db, scope);
        var ignored = new HashSet<String>();
        classes.entrySet().removeIf(entry -> {
            if (scope.includes(entry.getKey())) return false;
            ignored.add(key(db, entry.getValue()));
            return true;
        });
        return new StoredLayout(classes, ignored, readAttributeNames(db, scope), readTransformations(db, scope),
                readInheritance(db, scope));
    }

    private static final Pattern MODEL_DECLARATION = Pattern.compile("([^\\s{}]+)(?:\\s*\\{([^{}]*)\\})?\\s*");

    private record StoredModel(String names, LanguageVersion version, String content, List<String> imports) { }
    record AttributeName(String name, String owner, String target) { }
    record Transformations(Map<String, String> classes, Map<String, String> secondary,
                                   Map<String, Ili2dbLayout.AttributeTransformation> attributes) { }

    static Set<String> smart1Subtypes(Database db, TransferPlan plan, CancellationToken token) throws SQLException {
        var selected = DbMapping.storageObjects(plan, DbMapping.storageRoots(plan, Optional.empty()), token).stream()
                .map(object -> object.name().declared().toString()).collect(Collectors.toSet());
        return DbStoredClasses.read(db, token).smart1Subtypes(selected);
    }

    static Set<String> storedReferenceSubtypes(Database db, TransferPlan plan, CancellationToken token) throws SQLException {
        var selected = DbMapping.storageObjects(plan, DbMapping.storageRoots(plan, Optional.empty()), token);
        var references = new LinkedHashMap<String, Set<String>>();
        for (var object : selected) {
            for (var slot : object.slots()) {
                if (slot instanceof RoleSlot || slot instanceof AttributeSlot attribute
                        && DbStructureShape.type(plan, attribute) instanceof ReferenceType) {
                    references.put(slot.name().declared().toString(), qualifiedReferenceRoots(plan, slot));
                }
            }
        }
        if (references.isEmpty()) return Set.of();
        var known = selected.stream().map(object -> object.name().declared().toString()).collect(Collectors.toSet());
        var stored = DbStoredClasses.read(db, token);
        var additional = new HashSet<String>();
        for (var entry : readReferenceNames(db, token).entrySet()) {
            var roots = references.get(entry.getKey());
            if (roots == null) continue;
            for (var binding : entry.getValue()) {
                var owner = stored.physicalType(binding.owner(), db.profile().names());
                if (owner == null || !known.contains(owner.path())) continue;
                var target = stored.physicalType(binding.target(), db.profile().names());
                if (target == null || known.contains(target.path())) continue;
                var ancestry = stored.ancestry(target);
                if (!Collections.disjoint(ancestry, roots)) additional.addAll(ancestry);
            }
        }
        additional.removeAll(known);
        return additional;
    }

    static void ignoreOtherModelCopies(Database db, MetadataScope scope, Set<String> selectedOwners,
                                               AttributeNames attributes, Map<String, String> roleOwners) throws SQLException {
        var bases = new HashMap<String, String>();
        var owners = new HashMap<String, String>();
        String sql = """
                SELECT i.thisclass, i.baseclass, c.sqlname, t.setting
                FROM %s i JOIN %s c ON c.iliname = i.thisclass
                JOIN %s t ON t.iliname = i.thisclass AND t.tag = ?
                WHERE i.baseclass IS NOT NULL
                """.formatted(db.technicalTable(INHERITANCE), db.technicalTable(CLASSNAME), db.technicalTable(TRAFO));
        try (var stmt = db.connection().prepareStatement(sql)) {
            stmt.setString(1, INHERITANCE_TAG);
            try (var rows = stmt.executeQuery()) {
                while (rows.next()) {
                    String type = required(rows, 1, "INHERITANCE.thisClass");
                    bases.put(type, required(rows, 2, "INHERITANCE.baseClass"));
                    String owner = key(db, required(rows, 3, "CLASSNAME.sqlname"));
                    String strategy = required(rows, 4, "TRAFO.setting");
                    if ((NEW_CLASS.equals(strategy) || "newAndSubClass".equals(strategy))
                            && !scope.includes(type) && !selectedOwners.contains(owner)) {
                        owners.put(owner, type);
                    }
                }
            }
        }
        attributes.ignoreInheritedCopies(owners, bases, roleOwners);
    }

    static void bindOtherStructureOwners(Database db, MetadataScope scope, CatalogTable table) throws SQLException {
        String sql = """
                SELECT a.iliname, a.sqlname FROM %s a JOIN %s p
                  ON p.tablename = a.colowner AND lower(p.columnname) = lower(a.sqlname)
                   AND p.setting = a.target AND p.subtype IS NULL
                WHERE a.colowner = ? AND p.tag = ?
                """.formatted(db.technicalTable(ATTRNAME), db.technicalTable(Ili2dbLayout.COLUMN_PROP));
        try (var stmt = db.connection().prepareStatement(sql)) {
            stmt.setString(1, table.name());
            stmt.setString(2, PREFIX + "foreignKey");
            try (var rows = stmt.executeQuery()) {
                while (rows.next()) {
                    String path = required(rows, 1, "ATTRNAME.iliname");
                    if (scope.includes(path)) continue;
                    String column = key(db, required(rows, 2, "ATTRNAME.sqlname"));
                    requireColumns(db, table.name(), table.columns(), Map.of(column, Kind.REFERENCE));
                    table.used().add(column);
                }
            }
        }
    }

    static Settings readSettings(Database db, List<String> models) throws SQLException {
        // Both backends accept the folded technical names. Keep the same names in catalog diagnostics.
        String table = foldedName(SETTINGS);
        requireMetadataColumns(db, table, "tag", "setting");
        var settings = new HashMap<String, String>();
        try (var stmt = db.connection().createStatement();
             var rows = stmt.executeQuery("SELECT tag, setting FROM " + db.table(table))) {
            while (rows.next()) {
                String tag = required(rows, 1, "SETTINGS.tag");
                if (settings.containsKey(tag)) throw new DbException("Duplicate SETTINGS entry for " + tag);
                settings.put(tag, rows.getString(2));
            }
        }
        var decoded = LayoutSettingsCodec.decode(settings, db.sql().settings(), models);
        // Authority applies to the entire layout, including models outside this job.
        if ("epsg".equals(decoded.authority())) {
            String sql = "SELECT 1 FROM " + db.technicalTable(Ili2dbLayout.COLUMN_PROP) + " WHERE tag IN (?, ?)";
            try (var stmt = db.connection().prepareStatement(sql)) {
                stmt.setString(1, Ili2dbLayout.PREFIX + Ili2dbLayout.SRID_PROPERTY);
                stmt.setString(2, Ili2dbLayout.PREFIX + Ili2dbLayout.GEOMETRY_TYPE_PROPERTY);
                try (var rows = stmt.executeQuery()) {
                    if (rows.next()) throw new DbException("Geometry columns require the default CRS authority EPSG");
                }
            }
        }
        if (decoded.schemaOptions().contains(Ili2dbLayout.SchemaOption.META_INFO)) {
            requireMetadataColumns(db, foldedName(Ili2dbLayout.META_ATTRS), "ilielement", "attr_name", "attr_value");
        }
        if (decoded.naming().nls()) {
            String nls = foldedName(Ili2dbLayout.NLS);
            CatalogFacts.requireColumns(db, nls, CatalogFacts.physicalColumns(db, nls), Map.of(
                    "ilielement", Kind.TEXT, "lang", Kind.TEXT, "uivariant", Kind.TEXT, "label", Kind.TEXT,
                    "mnemonic", Kind.TEXT, "tooltip", Kind.TEXT, "descr", Kind.TEXT, "symbol", Kind.BINARY));
        }
        return decoded;
    }

    static SqlNames namesForExtension(Database db, List<String> models, DbInheritance.Profile profile, boolean byTopic,
                                      SqlNames.Naming naming) throws SQLException {
        checkSystemTables(db);
        var relations = new HashSet<String>();
        var metadata = db.connection().getMetaData();
        try (var rows = metadata.getTables(db.connection().getCatalog(),
                searchPattern(db.schema(), metadata.getSearchStringEscape()), "%", null)) {
            while (rows.next()) relations.add(foldedName(rows.getString("TABLE_NAME")));
        }
        String ids = db.sql().allocatorName();
        if (!db.catalog().hasAllocator(db, relations)) throw new DbException("Missing ili2db ID allocator " + ids);
        relations.add(ids);
        var classes = new HashMap<String, String>();
        String classTable = foldedName(CLASSNAME);
        requireMetadataColumns(db, classTable, "iliname", "sqlname");
        try (var stmt = db.connection().createStatement();
             var rows = stmt.executeQuery("SELECT iliname, sqlname FROM " + db.table(classTable))) {
            var roots = Set.copyOf(models);
            while (rows.next()) {
                String path = required(rows, 1, "CLASSNAME.iliname");
                if (roots.contains(MetadataScope.modelName(path))) {
                    throw new DbException("Model already has a SQL mapping: " + MetadataScope.modelName(path));
                }
                if (classes.putIfAbsent(path, required(rows, 2, "CLASSNAME.sqlname")) != null) {
                    throw new DbException("Duplicate CLASSNAME mapping for " + path);
                }
            }
        }
        var references = new HashMap<SqlNames.ReferenceMapping, String>();
        var columns = new HashMap<String, Set<String>>();
        String attributeTable = foldedName(ATTRNAME);
        requireMetadataColumns(db, attributeTable, "iliname", "colowner", "sqlname", "target");
        try (var stmt = db.connection().createStatement();
             var rows = stmt.executeQuery("SELECT iliname, colowner, sqlname, target FROM " + db.table(attributeTable))) {
            while (rows.next()) {
                String path = required(rows, 1, "ATTRNAME.iliname");
                String owner = required(rows, 2, "ATTRNAME.colowner");
                String column = required(rows, 3, "ATTRNAME.sqlname");
                String target = rows.getString(4);
                columns.computeIfAbsent(owner, unused -> new HashSet<>()).add(foldedName(column));
                if (target != null && references.putIfAbsent(
                        new SqlNames.ReferenceMapping(path, key(db, owner), key(db, target)), column) != null) {
                    throw new DbException("Ambiguous ATTRNAME mapping for " + path);
                }
            }
        }
        var strategies = new HashMap<String, String>();
        if (profile != DbInheritance.Profile.NEW_CLASS) {
            String table = foldedName(TRAFO);
            requireMetadataColumns(db, table, "iliname", "tag", "setting");
            try (var stmt = db.connection().prepareStatement("SELECT iliname, setting FROM " + db.table(table) + " WHERE tag = ?")) {
                stmt.setString(1, INHERITANCE_TAG);
                try (var rows = stmt.executeQuery()) {
                    while (rows.next()) {
                        String path = required(rows, 1, "TRAFO.iliname");
                        if (strategies.putIfAbsent(path, required(rows, 2, "TRAFO.setting")) != null) {
                            throw new DbException("Duplicate TRAFO inheritance mapping for " + path);
                        }
                    }
                }
            }
        }
        return new SqlNames(classes, relations, columns, references, strategies, new SqlNames.Options(db.rowIdColumn(), byTopic, naming));
    }

    static Map<String, List<AttributeName>> readReferenceNames(Database db, CancellationToken token) throws SQLException {
        var bindings = new LinkedHashMap<String, List<AttributeName>>();
        String sql = "SELECT iliname, sqlname, colowner, target FROM " + db.technicalTable(ATTRNAME) + " WHERE target IS NOT NULL";
        try (var stmt = db.connection().createStatement(); var rows = stmt.executeQuery(sql)) {
            while (rows.next()) {
                token.throwIfCancellationRequested();
                String path = required(rows, 1, "ATTRNAME.iliname");
                bindings.computeIfAbsent(path, unused -> new ArrayList<>()).add(new AttributeName(
                        required(rows, 2, "ATTRNAME.sqlname"), required(rows, 3, "ATTRNAME.colowner"), required(rows, 4, "ATTRNAME.target")));
            }
        }
        return bindings;
    }

    static Set<String> qualifiedReferenceRoots(TransferPlan plan, TransferSlot slot) {
        return referenceRoots(plan, slot).stream().map(id -> new SymbolRef(plan.snapshotId(), id))
                .flatMap(ref -> plan.object(ref).stream()).map(target -> target.name().declared().toString()).collect(Collectors.toSet());
    }

    private static List<SymbolId> referenceRoots(TransferPlan plan, TransferSlot slot) {
        return switch (slot) {
            case RoleSlot role -> role.role().targets().stream().flatMap(target -> target.allowedRoots().stream()).toList();
            case AttributeSlot attribute -> switch (DbStructureShape.type(plan, attribute)) {
                case ReferenceType reference -> reference.targetRoots();
                case CollectionType collection when plan.type(new TypeRef(plan.snapshotId(), collection.elementType()))
                        .known().orElseThrow() instanceof ReferenceType reference -> reference.target().stream().toList();
                default -> DbCatalogueReference.describe(plan, attribute)
                        .map(binding -> binding.reference().targetRoots()).orElseGet(List::of);
            };
        };
    }

    static List<SchemaPlan.ModelFile> newModelFiles(Database db, List<SchemaPlan.ModelFile> files, CancellationToken token)
            throws SQLException {
        String table = foldedName(MODEL);
        requireMetadataColumns(db, table, "modelname", "iliversion", "content");
        var fresh = new ArrayList<SchemaPlan.ModelFile>();
        for (var file : files) {
            var declarations = storedDeclarations(file.modelNames());
            int stored = 0;
            for (var entry : declarations.entrySet()) {
                token.throwIfCancellationRequested();
                var prior = lookupModel(db, table, entry.getKey());
                if (prior == null) continue;
                stored++;
                if (prior.version() != file.version() || !prior.content().equals(file.content())
                        || !Set.copyOf(prior.imports()).equals(Set.copyOf(entry.getValue()))) {
                    throw new DbException("Stored MODEL source differs for " + entry.getKey());
                }
            }
            if (stored == 0) fresh.add(file);
            else if (stored != declarations.size()) {
                throw new DbException("Stored MODEL source only covers part of " + file.filename());
            }
        }
        return fresh;
    }

    static Set<String> mappedTopics(Database db, CancellationToken token) throws SQLException {
        requireMetadataColumns(db, foldedName(CLASSNAME), "iliname", "sqlname");
        var mapped = new HashSet<String>();
        try (var statement = db.connection().createStatement();
             var rows = statement.executeQuery("SELECT iliname FROM " + db.technicalTable(CLASSNAME))) {
            while (rows.next()) {
                token.throwIfCancellationRequested();
                String path = required(rows, 1, "CLASSNAME.iliname");
                if (path.indexOf('.') != path.lastIndexOf('.')) mapped.add(MetadataScope.modelName(path));
            }
        }
        return mapped;
    }

    // Only remove names supplied by an imported source file. Independent
    // declarations and models with their own mapped topics remain roots.
    static List<String> headerRoots(Database db, List<String> names, CancellationToken token) throws SQLException {
        if (names.size() < 2) return names;
        var mapped = mappedTopics(db, token);
        // A root may inherit every mapped class through several libraries.
        // Only metadata names are required to find the reverse import closure.
        var importers = new HashMap<String, List<String>>();
        try (var statement = db.connection().createStatement();
             var rows = statement.executeQuery("SELECT modelname FROM " + db.technicalTable(MODEL))) {
            while (rows.next()) {
                token.throwIfCancellationRequested();
                storedDeclarations(required(rows, 1, "MODEL.modelname")).forEach((model, imports) -> {
                    for (var dependency : imports) {
                        importers.computeIfAbsent(dependency, ignored -> new ArrayList<>()).add(model);
                    }
                });
            }
        }
        var ancestors = new ArrayDeque<>(mapped);
        while (!ancestors.isEmpty()) {
            token.throwIfCancellationRequested();
            for (var importer : importers.getOrDefault(ancestors.removeFirst(), List.of())) {
                if (mapped.add(importer)) ancestors.addLast(importer);
            }
        }
        var pending = new ArrayDeque<>(names.stream().filter(mapped::contains).toList());
        var visited = new HashSet<String>();
        var libraries = new HashSet<String>();
        while (!pending.isEmpty()) {
            token.throwIfCancellationRequested();
            String name = pending.removeFirst();
            if ("INTERLIS".equals(name) || !visited.add(name)) continue;
            var file = lookupModel(db, foldedName(MODEL), name);
            if (file == null) throw new DbException("No MODEL source for " + name);
            if (!mapped.contains(name)) {
                libraries.addAll(storedDeclarations(file.names()).keySet());
            }
            pending.addAll(file.imports());
        }
        return names.stream().filter(name -> mapped.contains(name) || !libraries.contains(name)).toList();
    }

    static Set<String> siblingModels(Database db, TransferPlan plan) throws SQLException {
        var known = plan.models().stream().map(m -> m.name().declared().last()).collect(Collectors.toSet());
        var siblings = new HashSet<String>();
        try (var statement = db.connection().createStatement();
             var rows = statement.executeQuery("SELECT modelname FROM " + db.technicalTable(MODEL))) {
            while (rows.next()) {
                var declarations = storedDeclarations(required(rows, 1, "MODEL.modelname")).keySet();
                if (!Collections.disjoint(known, declarations)) siblings.addAll(declarations);
            }
        }
        siblings.removeAll(known);
        return Set.copyOf(siblings);
    }

    static TransferPlan readModelPlan(Database db, List<String> models, CancellationToken token) throws SQLException {
        String table = foldedName(MODEL);
        requireMetadataColumns(db, table, "modelname", "iliversion", "content");
        var pending = new ArrayDeque<>(models);
        var versions = new HashMap<String, LanguageVersion>();
        var files = new LinkedHashMap<String, SourceText>();
        var sourceIds = new HashMap<String, SourceId>();
        long totalLength = 0;
        while (!pending.isEmpty()) {
            token.throwIfCancellationRequested();
            String model = pending.removeFirst();
            if ("INTERLIS".equals(model) || versions.containsKey(model)) continue;
            var stored = lookupModel(db, table, model);
            if (stored == null) throw new DbException("No MODEL source for " + model);
            versions.put(model, stored.version());
            var source = files.get(stored.names());
            if (source == null) {
                totalLength += stored.content().length();
                if (totalLength > AnalysisBudget.defaults().maxTotalSourceUtf16Length()) {
                    throw new DbException("MODEL.content closure exceeds the size limit at " + model);
                }
                source = new SourceText(new SourceId("database:/" + files.size() + ".ili"),
                        new SourceRevision(1), stored.content());
                files.put(stored.names(), source);
            }
            sourceIds.put(model, source.id());
            pending.addAll(stored.imports());
        }
        var plan = DbModelSources.compile(models, files.values(), "MODEL.content", true, token).plan();
        for (var model : plan.models()) {
            String name = model.name().declared().last();
            var symbol = plan.symbol(model.symbol()).known().orElseThrow();
            if (!(symbol.header().origin() instanceof Origin.DeclaredOrigin origin)
                    || !origin.range().source().equals(sourceIds.get(name))) {
                throw new DbException("MODEL.modelname disagrees with MODEL.content for " + name);
            }
            if (model.languageVersion() != versions.get(name)) {
                throw new DbException("MODEL.iliversion disagrees with MODEL.content for " + name);
            }
        }
        return plan;
    }

    private static StoredModel lookupModel(Database db, String table, String modelName) throws SQLException {
        // modelname lists definitions followed by optional brace-delimited imports for each file.
        String contains = db.sql().positionFunction();
        String sql = "SELECT modelname, iliversion, CASE WHEN length(content) <= ? THEN content END FROM "
                + db.table(table) + " WHERE " + contains + "(modelname, ?) > 0";
        StoredModel match = null;
        try (var stmt = db.connection().prepareStatement(sql)) {
            stmt.setInt(1, MAX_MODEL_CHARACTERS);
            stmt.setString(2, modelName);
            try (var rows = stmt.executeQuery()) {
                while (rows.next()) {
                    String names = required(rows, 1, "MODEL.modelname");
                    var imports = storedDeclarations(names).get(modelName);
                    if (imports == null) continue;
                    if (match != null) throw new DbException("Multiple MODEL sources for " + modelName);
                    var version = LanguageVersion.fromLiteral(rows.getString(2))
                            .orElseThrow(() -> unsupported("MODEL.iliversion for " + modelName));
                    String content = rows.getString(3);
                    if (content == null || content.isBlank()) {
                        throw new DbException("MODEL.content is missing or exceeds the size limit for " + modelName);
                    }
                    match = new StoredModel(names, version, content, imports);
                }
            }
        }
        return match;
    }

    static Map<String, List<String>> storedDeclarations(String names) {
        String declarations = names.strip();
        var matcher = MODEL_DECLARATION.matcher(declarations);
        var imports = new LinkedHashMap<String, List<String>>();
        int offset = 0;
        while (matcher.find() && matcher.start() == offset) {
            offset = matcher.end();
            String model = matcher.group(1);
            String dependencies = matcher.group(2);
            List<String> namesForModel = dependencies == null || dependencies.isBlank() ? List.of()
                    : List.of(dependencies.strip().split("\\s+"));
            if (imports.putIfAbsent(model, namesForModel) != null) {
                throw new DbException("Duplicate MODEL.modelname declaration for " + model);
            }
        }
        if (offset != declarations.length()) throw new DbException("Invalid MODEL.modelname: " + names);
        return imports;
    }

    private static Map<String, String> readClassNames(Database db, MetadataScope scope) throws SQLException {
        String table = foldedName(CLASSNAME);
        requireMetadataColumns(db, table, "iliname", "sqlname");
        var result = new LinkedHashMap<String, String>();
        try (var stmt = scopedMetadata(db, table, "iliname, sqlname", "iliname", scope);
             var rows = stmt.executeQuery()) {
            while (rows.next()) {
                String path = required(rows, 1, "CLASSNAME.iliname");
                if (result.putIfAbsent(path, required(rows, 2, "CLASSNAME.sqlname")) != null) {
                    throw new DbException("Duplicate CLASSNAME mapping for " + path);
                }
            }
        }
        return result;
    }

    static final class AttributeNames {
        private final Database db;
        private final Map<String, List<AttributeName>> mappings = new LinkedHashMap<>();

        AttributeNames(Database db) { this.db = db; }

        void add(String path, AttributeName name) {
            var alternatives = mappings.computeIfAbsent(path, unused -> new ArrayList<>());
            if (alternatives.stream().anyMatch(existing -> key(db, existing.owner()).equals(key(db, name.owner()))
                    && Objects.equals(existing.target(), name.target()))) {
                throw new DbException("Ambiguous ATTRNAME mapping for " + path);
            }
            alternatives.add(name);
        }

        boolean hasOwner(String path, String owner) {
            return mappings.getOrDefault(path, List.of()).stream()
                    .anyMatch(value -> key(db, value.owner()).equals(key(db, owner)));
        }

        AttributeName take(String path, String owner, String target) {
            var alternatives = mappings.getOrDefault(path, List.of());
            var matches = alternatives.stream().filter(value -> key(db, owner).equals(key(db, value.owner()))
                    && (target == null || value.target() != null && key(db, target).equals(key(db, value.target())))).toList();
            if (matches.size() != 1) throw new DbException("Missing or inconsistent ATTRNAME mapping for " + path);
            var selected = matches.getFirst();
            alternatives.remove(selected);
            if (alternatives.isEmpty()) mappings.remove(path);
            return selected;
        }

        void ignoreOwners(Set<String> owners) {
            mappings.values().forEach(names -> names.removeIf(name -> owners.contains(key(db, name.owner()))));
            mappings.values().removeIf(List::isEmpty);
        }

        void ignoreInheritedCopies(Map<String, String> owners, Map<String, String> bases, Map<String, String> roleOwners) {
            for (var entry : mappings.entrySet()) {
                int member = entry.getKey().lastIndexOf('.');
                if (member < 0) continue;
                String declaration = roleOwners.getOrDefault(entry.getKey(), entry.getKey().substring(0, member));
                entry.getValue().removeIf(name -> inheritsFrom(owners.get(key(db, name.owner())), declaration, bases));
            }
            mappings.values().removeIf(List::isEmpty);
        }

        private static boolean inheritsFrom(String type, String declaration, Map<String, String> bases) {
            var seen = new HashSet<String>();
            while ((type = bases.get(type)) != null && seen.add(type)) {
                if (type.equals(declaration)) return true;
            }
            return false;
        }

        boolean isEmpty() { return mappings.isEmpty(); }
    }

    private static AttributeNames readAttributeNames(Database db, MetadataScope scope) throws SQLException {
        String table = foldedName(ATTRNAME);
        requireMetadataColumns(db, table, "iliname", "sqlname", "colowner", "target");
        var result = new AttributeNames(db);
        try (var stmt = scopedMetadata(db, table, "iliname, sqlname, colowner, target", "iliname", scope);
             var rows = stmt.executeQuery()) {
            while (rows.next()) {
                String path = required(rows, 1, "ATTRNAME.iliname");
                if (!scope.includes(path)) continue;
                var name = new AttributeName(required(rows, 2, "ATTRNAME.sqlname"),
                        required(rows, 3, "ATTRNAME.colowner"), rows.getString(4));
                result.add(path, name);
            }
        }
        return result;
    }

    private static Transformations readTransformations(Database db, MetadataScope scope) throws SQLException {
        String table = foldedName(TRAFO);
        requireMetadataColumns(db, table, "iliname", "tag", "setting");
        var result = new HashMap<String, String>();
        var secondary = new HashMap<String, String>();
        var attributes = new HashMap<String, Ili2dbLayout.AttributeTransformation>();
        try (var stmt = scopedMetadata(db, table, "iliname, tag, setting", "iliname", scope);
             var rows = stmt.executeQuery()) {
            while (rows.next()) {
                String path = required(rows, 1, "TRAFO.iliname");
                if (!scope.includes(path)) continue;
                String setting = required(rows, 3, "TRAFO.setting");
                String tag = rows.getString(2);
                var transformation = Ili2dbLayout.AttributeTransformation.fromTag(tag, setting);
                if (Ili2dbLayout.SECONDARY_TABLE_TAG.equals(tag)) {
                    if (secondary.putIfAbsent(path, setting) != null) throw unsupported("TRAFO entries for " + path);
                } else if (transformation != null) {
                    if (attributes.putIfAbsent(path, transformation) != null) {
                        throw unsupported("attribute TRAFO entry for " + path);
                    }
                } else if (!INHERITANCE_TAG.equals(tag) || result.putIfAbsent(path, setting) != null) {
                    throw unsupported("TRAFO entries for " + path);
                }
            }
        }
        return new Transformations(result, secondary, attributes);
    }

    private static Map<String, String> readInheritance(Database db, MetadataScope scope) throws SQLException {
        String table = foldedName(INHERITANCE);
        requireMetadataColumns(db, table, "thisclass", "baseclass");
        var result = new HashMap<String, String>();
        try (var stmt = scopedMetadata(db, table, "thisclass, baseclass", "thisclass", scope);
             var rows = stmt.executeQuery()) {
            while (rows.next()) {
                String path = required(rows, 1, "INHERITANCE.thisClass");
                if (!scope.includes(path)) continue;
                if (result.containsKey(path)) throw new DbException("Duplicate INHERITANCE mapping for " + path);
                result.put(path, rows.getString(2));
            }
        }
        return result;
    }

    record MetadataScope(Set<String> roots, Set<String> objects, Set<String> enums) {
        List<String> models() {
            var models = new HashSet<>(roots);
            for (var object : objects) models.add(modelName(object));
            for (var definition : enums) models.add(modelName(definition));
            return models.stream().sorted().toList();
        }

        boolean includes(String path) {
            int owner = path.indexOf('(');
            if (owner >= 0 && path.endsWith(")")) return includes(path.substring(owner + 1, path.length() - 1));
            if (roots.contains(modelName(path)) || objects.contains(path) || enums.contains(path)) return true;
            int position = path.indexOf('[');
            int member = position < 0 ? path.lastIndexOf('.') : path.lastIndexOf('.', position);
            return member >= 0 && objects.contains(path.substring(0, member));
        }

        static String modelName(String path) {
            int separator = path.indexOf('.');
            return separator < 0 ? path : path.substring(0, separator);
        }
    }

    private static PreparedStatement scopedMetadata(Database db, String table, String columns, String field,
                                                     MetadataScope scope) throws SQLException {
        var models = scope.models();
        String separator = (db.sql().positionFunction()) + "(" + field + ", '.')";
        String placeholders = String.join(", ", Collections.nCopies(models.size(), "?"));
        var stmt = db.connection().prepareStatement("SELECT " + columns + " FROM " + db.table(table)
                + " WHERE substr(" + field + ", 1, " + separator + " - 1) IN (" + placeholders + ")");
        try {
            for (int i = 0; i < models.size(); i++) stmt.setString(i + 1, models.get(i));
            return stmt;
        } catch (SQLException failure) {
            stmt.close();
            throw failure;
        }
    }
}
