package guru.interlis.db;

import guru.interlis.db.Ili2dbLayout.AttributeTransformation;
import guru.interlis.db.Ili2dbLayout.SchemaOption;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.AlignmentType;
import guru.interlis.model.AttributeSymbol;
import guru.interlis.model.CollectionType;
import guru.interlis.model.ConstraintSymbol;
import guru.interlis.model.DecimalLiteral;
import guru.interlis.model.DomainReferenceType;
import guru.interlis.model.EnumerationType;
import guru.interlis.model.ExpressionId;
import guru.interlis.model.ExpressionRef;
import guru.interlis.model.FormattedType;
import guru.interlis.model.GeometryType;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.Modifier;
import guru.interlis.model.NumericType;
import guru.interlis.model.PathExpression;
import guru.interlis.model.PathStep;
import guru.interlis.model.ReferenceType;
import guru.interlis.model.Symbol;
import guru.interlis.model.SymbolId;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.model.TextKind;
import guru.interlis.model.TextType;
import guru.interlis.model.TypeDescriptor;
import guru.interlis.model.TypeRef;
import guru.interlis.model.UniquenessConstraint;
import guru.interlis.transfer.AttributeSlot;
import guru.interlis.transfer.RoleSlot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static guru.interlis.db.DbMapping.metaText;

/** Immutable SQL definitions and metadata for the tables to create. */
record SchemaPlan(DbMapping mapping, SqlNames.Options names, List<ModelFile> modelFiles, Map<String, String> viewNames,
                  Map<String, String> reservedStructures, List<DbMapping.Table> addedTables, List<DbInheritance.Declaration> addedVirtualClasses,
                  List<DbMapping.EmbeddedAssociation> addedAssociations,
                  List<DbMapping.CompositionColumn> addedCompositionColumns,
                  List<ColumnProperty> columnProperties, Map<String, List<GeometryColumn>> geometryColumns,
                  boolean splitGeometries, DbMapping.CrsDefaults crs, boolean multiSrs, boolean strokeArcs, DbEnumOptions enumOptions,
                  Set<AttributeTransformation> transformations, List<DbEnumLookup> enumLookups,
                  Map<String, List<List<String>>> uniqueKeys, Map<String, ColumnChecks> columnChecks,
                  List<DbMetaInfo.Row> metaInformation, List<DbLabels.Row> labels, boolean sqlNotNull, Map<String, Set<String>> requiredColumns,
                  SequenceBounds sequence) {
    record SequenceBounds(Long minimum, Long maximum) {
        static final SequenceBounds DEFAULT = new SequenceBounds(null, null);

        SequenceBounds {
            if (minimum != null && minimum < 1 || maximum != null && maximum <= (minimum == null ? 1 : minimum)) {
                throw new DbException("Expected positive, increasing sequence bounds");
            }
        }
    }

    record ModelFile(String filename, LanguageVersion version, String modelNames, String content) { }

    record ColumnProperty(String table, String subtype, String column, String key, String value) { }

    record NumericCheck(String column, String minimum, String maximum) { }

    record TextCheck(String column, boolean normalized) { }

    record TemporalCheck(String column, String sqlType, String minimum, String maximum) { }

    record ReferenceCheck(DbMapping.Column column, String name, List<String> columns, Optional<String> discriminator) { }
    record ColumnChecks(List<NumericCheck> numbers, List<TextCheck> texts, List<TemporalCheck> times,
                        List<ReferenceCheck> mandatoryReferences) { }

    record ForeignKey(String table, String column, String target, boolean index) {
        ForeignKey(String table, String column, String target) { this(table, column, target, true); }
    }

    /** A mapped geometry and its SQL catalog bounds, with null for an absent bound. */
    record GeometryColumn(DbMapping.Column column, Double minX, Double minY, Double maxX, Double maxY) { }

    SchemaPlan {
        modelFiles = List.copyOf(modelFiles);
        addedTables = List.copyOf(addedTables);
        addedVirtualClasses = List.copyOf(addedVirtualClasses);
        addedAssociations = List.copyOf(addedAssociations);
        addedCompositionColumns = List.copyOf(addedCompositionColumns);
        columnProperties = List.copyOf(columnProperties);
        transformations = Set.copyOf(transformations);
        enumLookups = List.copyOf(enumLookups);
        geometryColumns = geometryColumns.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
    }

    static SchemaPlan plan(SchemaSources sources, BackendProfile backend, boolean splitGeometries,
                           int defaultEpsg, boolean multiSrs, Optional<DbCrsPair.Models> srsModels, SqlNames names,
                           DbInheritance.Profile inheritance, Set<AttributeTransformation> transformations, boolean strokeArcs,
                           DbEnumOptions enumOptions, Set<SchemaOption> schemaOptions, boolean sqlNotNull, CancellationToken token) {
        return plan(sources, backend, splitGeometries, DbMapping.CrsDefaults.parse(defaultEpsg, null), multiSrs,
                srsModels, names, inheritance, transformations, strokeArcs, enumOptions, schemaOptions, sqlNotNull, token);
    }

    int defaultEpsg() { return crs.schemaEpsg(); }

    static SchemaPlan plan(SchemaSources sources, BackendProfile backend, boolean splitGeometries,
                           DbMapping.CrsDefaults crs, boolean multiSrs, Optional<DbCrsPair.Models> srsModels, SqlNames names,
                           DbInheritance.Profile inheritance, Set<AttributeTransformation> transformations, boolean strokeArcs,
                           DbEnumOptions enumOptions, Set<SchemaOption> schemaOptions, boolean sqlNotNull, CancellationToken token) {
        boolean mandatoryChecks = sqlNotNull && schemaOptions.contains(SchemaOption.MANDATORY_CHECKS);
        var compiled = sources.compiled();
        names.localize(sources.labels());
        var mapping = DbMapping.planNew(compiled.plan(), backend, splitGeometries, crs, multiSrs,
                srsModels, names, inheritance, transformations, strokeArcs, enumOptions, schemaOptions, sqlNotNull, token);
        crs.checkAuthority(mapping);
        var reserved = inheritance == DbInheritance.Profile.NEW_CLASS
                ? reservedStructures(mapping, names, token) : Map.<String, String>of();
        var addedTables = mapping.tables().stream()
                .filter(table -> !names.hasClass(table.object().name().declared().toString()))
                .filter(table -> !reserved.containsKey(table.object().name().declared().toString())).toList();
        var addedVirtualClasses = mapping.inheritance().declarations().stream()
                .filter(declaration -> !declaration.strategy().createsTable()
                        && !names.hasClass(declaration.object().name().declared().toString())).toList();
        var addedAssociations = mapping.associations().stream().filter(association -> !association.linkTable()
                && !names.hasClass(association.object().name().declared().toString())).toList();
        var addedCompositionColumns = mapping.compositionColumns().stream()
                .filter(column -> names.storedReference(column.composition().slot().name().declared().toString(),
                        mapping.table(column.childRoot()).name(), mapping.table(column.composition().parent()).name(), backend) == null)
                .toList();
        var enumLookups = DbEnumLookup.plan(mapping, names, enumOptions, compiled.syntax(), token);
        var enumTables = enumOptions.lookup() == DbEnumOptions.Lookup.WITH_ID && !enumOptions.itfCodes()
                && !schemaOptions.contains(SchemaOption.SCALAR_TEXT) && schemaOptions.contains(SchemaOption.FOREIGN_KEY)
                ? enumLookups.stream().collect(Collectors.toMap(lookup -> lookup.mappedName().orElseThrow(), DbEnumLookup::table))
                : Map.<String, String>of();
        var properties = new ArrayList<ColumnProperty>();
        var geometries = new HashMap<String, List<GeometryColumn>>();
        var uniqueKeys = new HashMap<String, List<List<String>>>();
        var columnChecks = new HashMap<String, ColumnChecks>();
        var required = sqlNotNull ? requiredColumns(mapping, addedTables) : Map.<String, Set<String>>of();
        Map<SymbolId, List<ConstraintSymbol>> constraints = schemaOptions.contains(SchemaOption.UNIQUE)
                ? uniqueConstraints(mapping) : Map.of();
        for (var table : addedTables) {
            token.throwIfCancellationRequested();
            if (table.hasTidColumn()) {
                table.oidDomain().ifPresent(domain -> properties.add(new ColumnProperty(table.name(), null,
                        Ili2dbLayout.TID_COLUMN, Ili2dbLayout.OID_DOMAIN_PROPERTY, domain)));
            }
            for (var column : table.columns()) {
                addProperties(properties, geometries, mapping, table, table.name(), column);
                addEnumerationForeignKey(properties, mapping, enumTables, table.name(), column);
            }
            for (var secondary : table.secondaryGeometries()) {
                addProperties(properties, geometries, mapping, table, secondary.table(), secondary.column());
                properties.add(new ColumnProperty(secondary.table(), null, names.options().rowId(),
                        Ili2dbLayout.PREFIX + "foreignKey", table.name()));
            }
            for (var collection : table.directCollections()) {
                for (var column : collection.columns()) {
                    addProperties(properties, geometries, mapping, table, collection.table(), column);
                    addEnumerationForeignKey(properties, mapping, enumTables, collection.table(), column);
                }
                properties.add(new ColumnProperty(collection.table(), null, collection.ownerColumn(),
                        Ili2dbLayout.PREFIX + "foreignKey", table.name()));
                columnChecks.put(collection.table(), columnChecks(collection.columns(), backend, schemaOptions, List.of()));
            }
            var rules = constraints.get(table.object().symbol().symbol());
            if (rules != null) uniqueKeys.put(table.name(), uniqueKeys(mapping, table, rules));
            var mandatory = mandatoryChecks
                    ? mandatoryReferenceChecks(mapping, table, required.getOrDefault(table.name(), Set.of()), names)
                    : List.<ReferenceCheck>of();
            columnChecks.put(table.name(), columnChecks(table.columns(), backend, schemaOptions, mandatory));
        }
        for (var composition : addedCompositionColumns) {
            token.throwIfCancellationRequested();
            var child = mapping.table(composition.childRoot());
            var parent = mapping.table(composition.composition().parent());
            properties.add(new ColumnProperty(child.name(), null, composition.ownerColumn(),
                    Ili2dbLayout.PREFIX + "foreignKey", parent.name()));
        }
        return new SchemaPlan(mapping, names.options(), sources.modelFiles(), DbViews.declarations(mapping.plan(), names), reserved, addedTables, addedVirtualClasses, addedAssociations, addedCompositionColumns, properties, geometries,
                splitGeometries, crs, multiSrs, strokeArcs, enumOptions, transformations,
                enumLookups, Map.copyOf(uniqueKeys), Map.copyOf(columnChecks),
                schemaOptions.contains(SchemaOption.META_INFO) ? DbMetaInfo.plan(mapping, sources.labels(), token) : List.of(),
                names.options().naming().nls() ? DbLabels.entries(sources.labels(), token) : List.of(),
                sqlNotNull, required, SequenceBounds.DEFAULT);
    }

    private static void addEnumerationForeignKey(List<ColumnProperty> properties, DbMapping mapping,
                                                 Map<String, String> enumTables, String table, DbMapping.Column column) {
        if (enumTables.isEmpty() || column.kind() != DbMapping.Kind.ENUMERATION || column.array().isPresent()) return;
        String target = enumTables.get(DbEnumLookup.storedDefinitionName(mapping.plan(), column));
        if (target == null) {
            throw new DbException("Missing planned enumeration lookup for " + column.slot().name().declared());
        }
        property(properties, table, null, column, "foreignKey", target);
    }

    // ili2db allocates a CLASSNAME for unused imported structure subtypes. Keep these in the
    // discriminator domain but do not create empty tables, foreign keys or inheritance metadata.
    private static Map<String, String> reservedStructures(DbMapping mapping, SqlNames names, CancellationToken token) {
        var plan = mapping.plan();
        var roots = DbMapping.storageRoots(plan, mapping.crsPair());
        var candidates = mapping.tables().stream()
                .filter(table -> table.object().kind() == SymbolKind.STRUCTURE && table.baseTable().isPresent()
                        && !roots.contains(table.object().model()) && table.columns().isEmpty()
                        && table.directCollections().isEmpty() && table.secondaryGeometries().isEmpty()
                        && !names.hasClass(table.object().name().declared().toString()))
                .map(table -> table.object().symbol()).collect(Collectors.toSet());
        if (candidates.isEmpty()) return Map.of();
        // Recompute reachability without implicitly descending into subtypes. Explicit uses still win.
        for (var object : DbMapping.storageObjects(plan, roots, Set.of(), candidates, token)) {
            candidates.remove(object.symbol());
        }
        return candidates.stream().collect(Collectors.toUnmodifiableMap(
                ref -> plan.object(ref).orElseThrow().name().declared().toString(), ref -> mapping.table(ref).name()));
    }

    private static Map<String, Set<String>> requiredColumns(DbMapping mapping, List<DbMapping.Table> addedTables) {
        var required = new HashMap<String, Set<String>>();
        boolean newClass = mapping.profile() == DbInheritance.Profile.NEW_CLASS;
        for (var table : addedTables) {
            var kind = table.object().kind();
            boolean strictLinkTable = mapping.supportsStrictLinkTable(table);
            if (!strictLinkTable && kind != SymbolKind.CLASS && kind != SymbolKind.VIEW && kind != SymbolKind.STRUCTURE) {
                throw DbMapping.unsupported("strict nullability at " + table.object().name().declared());
            }
            var columns = new HashSet<String>();
            for (var column : table.columns()) {
                if (strictLinkTable && column.slot() instanceof RoleSlot role) {
                    // Only one alternative of an OR endpoint can be populated.
                    if (DbMapping.roleColumns(table, role).size() == 1) columns.add(column.name());
                    continue;
                }
                if (column.slot() instanceof RoleSlot role && mapping.singleTargetEmbeddedRole(table, column)) {
                    if (mapping.requiresEmbeddedRole(table, role)) columns.add(column.name());
                    continue;
                }
                if (column.catalogueReference().isPresent() && !newClass
                        && !mapping.isAssignableTo(table.object().symbol(), mapping.attributeOwner((AttributeSlot) column.slot()))) continue;
                if ((column.kind() == DbMapping.Kind.REFERENCE || column.kind() == DbMapping.Kind.REFERENCE_TEXT)
                        && column.catalogueReference().isEmpty()
                        && column.effectiveType().orElse(null) instanceof ReferenceType reference
                        && (DbMapping.simpleLocalReference(mapping.plan(), reference)
                            || kind == SymbolKind.STRUCTURE && reference.restrictions().isEmpty())) {
                    continue;
                }
                if (column.slot() instanceof RoleSlot role && role.role().cardinality().lower().signum() == 0
                        && column.positionColumn().isEmpty()) continue;
                if (column.slot() instanceof AttributeSlot field && field.cardinality().lower().signum() == 0
                        && (column.expandedStructure().isPresent() || column.external())) continue;
                // A deferred generic has one physical column per CRS. Only one can be active per basket.
                if (column.domainBinding().isPresent() && column.slot() instanceof AttributeSlot field
                        && !requiredAttribute(mapping, kind, field)) continue;
                if (column.textExpansion().isPresent() && column.slot() instanceof AttributeSlot attribute) {
                    // A mandatory bag requires a value in some language, never in each one.
                    if (column.textExpansion().orElseThrow().translations().isEmpty()
                            && requiredAttribute(mapping, kind, attribute)
                            && (newClass || mapping.isAssignableTo(table.object().symbol(), mapping.attributeOwner(attribute)))) {
                        columns.add(column.name());
                    }
                    continue;
                }
                boolean directGeometry = fixedGeometry(mapping, column);
                boolean singleColumn = column.simpleScalar() || column.array().isPresent() || column.jsonValue().isPresent();
                if (!singleColumn && !directGeometry) {
                    throw DbMapping.unsupported("strict nullability at " + column.slot().name().declared());
                }
                if (column.slot() instanceof AttributeSlot attribute && requiredAttribute(mapping, kind, attribute)
                        && (newClass || mapping.isAssignableTo(table.object().symbol(), mapping.attributeOwner(attribute)))) {
                    columns.addAll(column.physicalNames());
                }
            }
            if (!columns.isEmpty()) required.put(table.name(), Set.copyOf(columns));
            for (var collection : table.directCollections()) {
                var element = collection.element();
                if (element.simpleScalar()
                        && ((AttributeSlot) element.slot()).cardinality().lower().signum() > 0) {
                    required.put(collection.table(), Set.of(element.name()));
                }
            }
            for (var secondary : table.secondaryGeometries()) {
                var column = secondary.column();
                if (!fixedGeometry(mapping, column)) {
                    throw DbMapping.unsupported("strict nullability at " + column.slot().name().declared());
                }
                if (column.slot() instanceof AttributeSlot attribute && requiredAttribute(mapping, kind, attribute)
                        && (newClass || mapping.isAssignableTo(table.object().symbol(), mapping.attributeOwner(attribute)))) {
                    required.put(secondary.table(), Set.of(column.name()));
                }
            }
        }
        return Map.copyOf(required);
    }

    private static boolean requiredAttribute(DbMapping mapping, SymbolKind kind, AttributeSlot slot) {
        if (slot.cardinality().lower().signum() > 0) return true;
        // A direct projection retains the source column's nullability. A longer path may be optional.
        var derivations = slot.attribute().derivations();
        if (kind != SymbolKind.VIEW || derivations.size() != 1) return false;
        var plan = mapping.plan();
        var expression = plan.schema().queries().expression(new ExpressionRef(plan.snapshotId(), derivations.getFirst()));
        if (!(expression.known().orElseThrow() instanceof PathExpression path)) return false;
        var steps = path.path().steps();
        return steps.size() == 2 && steps.getFirst() instanceof PathStep.ViewBaseStep
                && steps.getLast() instanceof PathStep.AttributeStep source
                && plan.symbol(new SymbolRef(plan.snapshotId(), source.target())).known().orElseThrow()
                        instanceof AttributeSymbol attribute && attribute.mandatory();
    }

    private static boolean fixedGeometry(DbMapping mapping, DbMapping.Column column) {
        return column.kind().geometry() && mapping.crsPair().isEmpty() && column.domainBinding().isEmpty();
    }

    List<String> addedStorageTables() { return DbMapping.storageTables(addedTables); }

    Set<SchemaOption> schemaOptions() { return mapping.schemaOptions(); }

    private static List<ReferenceCheck> mandatoryReferenceChecks(DbMapping mapping, DbMapping.Table table,
                                                                  Set<String> required, SqlNames names) {
        var checks = new ArrayList<ReferenceCheck>();
        for (var column : table.columns()) {
            if (column.kind() != DbMapping.Kind.REFERENCE || required.contains(column.name())) continue;
            if (mapping.supportsStrictLinkTable(table) && column.slot() instanceof RoleSlot role
                    && role.role().targets().size() == 1 && !column.external()) {
                var alternatives = DbMapping.roleColumns(table, role);
                if (alternatives.getFirst().equals(column.name())) {
                    checks.add(new ReferenceCheck(column, column.name(), alternatives, Optional.empty()));
                }
                continue;
            }
            if (!mapping.mandatoryCheckReference(table, column)) {
                throw DbMapping.unsupported("active mandatory check at " + column.slot().name().declared());
            }
            String name = column.slot() instanceof AttributeSlot
                    ? names.referenceCheckName(table.name(), column.name()) : column.name();
            checks.add(new ReferenceCheck(column, name, List.of(column.name()),
                    table.hasDiscriminator() ? Optional.of(table.name()) : Optional.empty()));
        }
        return List.copyOf(checks);
    }

    private static ColumnChecks columnChecks(List<DbMapping.Column> columns, BackendProfile backend, Set<SchemaOption> options,
                                             List<ReferenceCheck> mandatoryReferences) {
        return new ColumnChecks(
                options.contains(SchemaOption.NUMERIC_CHECKS) && !options.contains(SchemaOption.SCALAR_TEXT)
                        ? columns.stream().flatMap(SchemaPlan::numericChecks).toList() : List.of(),
                backend.extendedChecks() && options.contains(SchemaOption.TEXT_CHECKS)
                        ? columns.stream().flatMap(column -> textChecks(column, options)).toList() : List.of(),
                backend.extendedChecks() && options.contains(SchemaOption.DATE_TIME_CHECKS)
                        ? columns.stream().flatMap(column -> temporalChecks(column, options)).toList() : List.of(),
                mandatoryReferences);
    }

    private static Stream<TextCheck> textChecks(DbMapping.Column column, Set<SchemaOption> options) {
        if (column.expandedStructure().isPresent()) {
            return column.expandedStructure().orElseThrow().groups().stream().flatMap(group -> group.fields().stream())
                    .flatMap(field -> textChecks(field, options));
        }
        if (column.textExpansion().isPresent()) {
            return column.textExpansion().orElseThrow().translations().isPresent()
                    ? column.physicalNames().stream().map(name -> new TextCheck(name, false)) : Stream.empty();
        }
        if (column.array().isPresent() || column.scalarText(options)
                || !(column.effectiveType().orElse(null) instanceof TextType text)) return Stream.empty();
        return Stream.of(new TextCheck(column.name(), text.textKind() != TextKind.MTEXT));
    }

    private static Stream<TemporalCheck> temporalChecks(DbMapping.Column column, Set<SchemaOption> options) {
        if (column.expandedStructure().isPresent()) {
            return column.expandedStructure().orElseThrow().groups().stream().flatMap(group -> group.fields().stream())
                    .flatMap(field -> temporalChecks(field, options));
        }
        if (column.scalarText(options) || !(column.effectiveType().orElse(null) instanceof FormattedType type)) {
            return Stream.empty();
        }
        // The compiler represents predefined temporal domains without explicit lexical bounds.
        return switch (column.kind()) {
            case DATE -> Stream.of(temporalCheck(column, type, "DATE", "1582-01-01", "2999-12-31"));
            case TIME -> Stream.of(temporalCheck(column, type, "TIME", "00:00:00.000", "23:59:59.999"));
            case DATETIME -> Stream.of(temporalCheck(column, type, "TIMESTAMP", "1582-01-01T00:00:00.000",
                    "2999-12-31T23:59:59.999"));
            default -> Stream.empty();
        };
    }

    private static TemporalCheck temporalCheck(DbMapping.Column column, FormattedType type, String sqlType,
                                               String minimum, String maximum) {
        return new TemporalCheck(column.name(), sqlType, type.minimum().orElse(minimum), type.maximum().orElse(maximum));
    }

    private static Stream<NumericCheck> numericChecks(DbMapping.Column column) {
        if (column.expandedStructure().isPresent()) {
            return column.expandedStructure().orElseThrow().groups().stream()
                    .flatMap(group -> group.fields().stream()).flatMap(SchemaPlan::numericChecks);
        }
        if (column.array().isPresent() || !(column.effectiveType().orElse(null) instanceof NumericType type)) return Stream.empty();
        var min = type.range().minimum().orElseThrow();
        var max = type.range().maximum().orElseThrow();
        return switch (column.kind()) {
            case INTEGER, BIGINT -> Stream.of(new NumericCheck(column.name(), Long.toString(min.exactValue().longValueExact()),
                    Long.toString(max.exactValue().longValueExact())));
            case DECIMAL -> Stream.of(new NumericCheck(column.name(), decimalBound(min, column), decimalBound(max, column)));
            default -> Stream.empty();
        };
    }

    private static String decimalBound(DecimalLiteral bound, DbMapping.Column column) {
        // ili2db 5.5.2 passes fixed-scale check bounds to its SQL generator as doubles.
        double value = bound.exactValue().doubleValue();
        if (!Double.isFinite(value)) throw DbMapping.unsupported("numeric CHECK limit at " + column.slot().name().declared());
        return Double.toString(value);
    }

    private static Map<SymbolId, List<ConstraintSymbol>> uniqueConstraints(DbMapping mapping) {
        var constraints = new HashMap<SymbolId, List<ConstraintSymbol>>();
        for (var symbol : mapping.plan().schema().semanticGraph().declarationsInOrder()) {
            if (symbol instanceof ConstraintSymbol constraint && constraint.definition() instanceof UniquenessConstraint) {
                constraint.target().or(constraint.header()::owner).ifPresent(owner ->
                        constraints.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(constraint));
            }
        }
        return constraints;
    }

    private static List<List<String>> uniqueKeys(DbMapping mapping, DbMapping.Table table, List<ConstraintSymbol> constraints) {
        if (table.object().kind() == SymbolKind.STRUCTURE) return List.of();
        var keys = new ArrayList<List<String>>();
        for (var constraint : constraints) {
            var rule = (UniquenessConstraint) constraint.definition();
            if (rule.where().isPresent() || rule.keys().isEmpty()) continue;
            var choices = rule.keys().stream().map(id -> uniqueColumns(mapping, table, id)).toList();
            if (choices.stream().anyMatch(List::isEmpty)) continue;
            // Expand one key per concrete binding. Never combine columns from different CRSs.
            var bindings = choices.stream().filter(group -> group.size() > 1).flatMap(List::stream)
                    .flatMap(c -> c.domainBinding().stream()).distinct().toList();
            if (bindings.stream().map(b -> b.generic()).distinct().count() > 1) {
                throw DbMapping.unsupported("unique key across independent generics in " + table.name());
            }
            for (int i = 0; i < Math.max(1, bindings.size()); i++) {
                var binding = bindings.isEmpty() ? null : bindings.get(i);
                var key = new ArrayList<String>();
                for (var alternatives : choices) {
                    var active = alternatives.stream().filter(c -> alternatives.size() == 1
                            || c.domainBinding().orElseThrow().equals(binding)).toList();
                    if (active.size() != 1) throw DbMapping.unsupported("ambiguous unique key in " + table.name());
                    key.add(active.getFirst().name());
                }
                if (rule.basket()) {
                    if (!mapping.hasBasketColumn()) throw new DbException("UNIQUE (BASKET) requires a basket column");
                    key.add(Ili2dbLayout.T_BASKET);
                }
                keys.add(List.copyOf(key));
            }
        }
        return List.copyOf(keys);
    }

    private static List<DbMapping.Column> uniqueColumns(DbMapping mapping, DbMapping.Table table, ExpressionId id) {
        var expression = mapping.plan().schema().queries().expression(new ExpressionRef(mapping.plan().snapshotId(), id))
                .known().orElseThrow();
        if (!(expression instanceof PathExpression path) || path.path().steps().size() != 1) return List.of();
        var target = switch (path.path().steps().getFirst()) {
            case PathStep.AttributeStep attribute -> attribute.target();
            case PathStep.RoleStep role -> role.target();
            default -> null;
        };
        if (target == null) return List.of();
        var columns = table.columns().stream().filter(column -> column.slot().symbol().symbol().equals(target)).toList();
        if (!columns.isEmpty() && columns.stream().allMatch(c -> c.domainBinding().isPresent() && c.kind().geometry())) {
            return columns;
        }
        if (columns.size() != 1) return List.of();
        var column = columns.getFirst();
        if (column.array().isPresent() || column.jsonValue().isPresent() || column.expandedStructure().isPresent()
                || column.textExpansion().isPresent() || column.kind().geometry() || column.kind() == DbMapping.Kind.XML) return List.of();
        return columns;
    }

    List<String> discriminatorTypes(DbMapping.Table table) {
        return mapping.objectStorage().stream()
                .filter(type -> type.root().equals(table) && !type.object().modifiers().contains(Modifier.ABSTRACT))
                .map(DbMapping.ObjectStorage::discriminator).sorted().toList();
    }

    List<ForeignKey> foreignKeys(boolean newSchema) {
        var keys = new ArrayList<ForeignKey>();
        if (newSchema) {
            keys.add(new ForeignKey(Ili2dbLayout.BASKET, "dataset", Ili2dbLayout.DATASET));
            if (schemaOptions().contains(SchemaOption.IMPORT_TABS)) {
                keys.add(new ForeignKey(Ili2dbLayout.IMPORT_BASKET, "importrun", Ili2dbLayout.IMPORT_RUN));
            }
        }
        for (var table : addedTables) {
            table.baseTable().ifPresent(base -> keys.add(new ForeignKey(table.name(), names.rowId(),
                    mapping.table(base).name(), false)));
            if (mapping.hasBasketColumn()) {
                keys.add(new ForeignKey(table.name(), Ili2dbLayout.BASKET_COLUMN, Ili2dbLayout.BASKET));
            }
            table.columnBindings().filter(column -> column.kind() == DbMapping.Kind.REFERENCE)
                    .forEach(column -> keys.add(new ForeignKey(table.name(), column.name(), mapping.table(column.targetRelation()).name())));
            for (var geometry : table.secondaryGeometries()) {
                keys.add(new ForeignKey(geometry.table(), names.rowId(), table.name(), false));
                if (mapping.hasBasketColumn()) {
                    keys.add(new ForeignKey(geometry.table(), Ili2dbLayout.BASKET_COLUMN, Ili2dbLayout.BASKET));
                }
            }
            for (var collection : table.directCollections()) {
                keys.add(new ForeignKey(collection.table(), collection.ownerColumn(), table.name()));
                if (mapping.hasBasketColumn()) {
                    keys.add(new ForeignKey(collection.table(), Ili2dbLayout.BASKET_COLUMN, Ili2dbLayout.BASKET));
                }
                for (var element : collection.columns()) {
                    if (element.kind() == DbMapping.Kind.REFERENCE) {
                        keys.add(new ForeignKey(collection.table(), element.name(), mapping.table(element.targetRelation()).name()));
                    }
                }
            }
        }
        for (var composition : addedCompositionColumns) {
            keys.add(new ForeignKey(mapping.table(composition.childRoot()).name(), composition.ownerColumn(),
                    mapping.table(composition.composition().parent()).name()));
        }
        if (enumOptions.lookup() == DbEnumOptions.Lookup.WITH_ID) {
            var enumTables = enumLookups.stream().map(DbEnumLookup::table).collect(Collectors.toSet());
            for (var property : columnProperties) {
                if (property.key().equals(Ili2dbLayout.PREFIX + "foreignKey") && enumTables.contains(property.value())) {
                    keys.add(new ForeignKey(property.table(), property.column(), property.value()));
                }
            }
        }
        return List.copyOf(keys);
    }

    /** Reverse columns are allocated when the parent visits the structure attribute. */
    Map<Integer, List<String>> ownerPositions(DbMapping.Table child) {
        var positions = new HashMap<Integer, List<String>>();
        for (var owner : mapping.compositionsForChild(child.object().symbol())) {
            var edge = owner.composition();
            var parent = mapping.table(edge.parent());
            int position = child.columns().size();
            if (parent == child) {
                // Smart1 can fold a class into the table of its own base structure.
                var fields = mapping.inheritance().relations().stream().filter(r -> r.object().equals(child.object()))
                        .findFirst().orElseThrow().contributors().stream()
                        .flatMap(type -> DbMapping.attributes(type).stream()).map(AttributeSlot::symbol).toList();
                int slot = fields.indexOf(edge.slot().symbol());
                for (int i = 0; i < child.columns().size(); i++) {
                    if (fields.indexOf(child.columns().get(i).slot().symbol()) > slot) {
                        position = i;
                        break;
                    }
                }
            } else if (parent.object().model().equals(child.object().model())
                    && mapping.tables().indexOf(parent) < mapping.tables().indexOf(child)) {
                // Imported structures already have their columns when the importing model is visited.
                position = -1;
            }
            positions.computeIfAbsent(position, unused -> new ArrayList<>()).add(owner.ownerColumn());
        }
        return positions;
    }

    List<String> linkOwnerColumns(DbMapping.Table table) {
        return mapping.associations().stream().filter(link -> link.linkTable() && link.object().symbol().equals(table.object().symbol()))
                .map(link -> table.column(link.ownerRole().slot().symbol()).name()).toList();
    }

    String tableKind(DbMapping.Table table) {
        return DbCatalogueReference.isCatalogueItem(mapping.plan(), table.object())
                ? "CATALOGUE" : table.object().kind().name();
    }

    SchemaPlan withModelFiles(List<ModelFile> files) {
        return copy(files, sequence);
    }

    SchemaPlan withSequence(SequenceBounds bounds) {
        return sequence.equals(bounds) ? this : copy(modelFiles, bounds);
    }

    private SchemaPlan copy(List<ModelFile> files, SequenceBounds bounds) {
        return new SchemaPlan(mapping, names, files, viewNames, reservedStructures, addedTables, addedVirtualClasses, addedAssociations, addedCompositionColumns, columnProperties,
                geometryColumns, splitGeometries, crs, multiSrs, strokeArcs, enumOptions, transformations, enumLookups,
                uniqueKeys, columnChecks, metaInformation, labels, sqlNotNull, requiredColumns, bounds);
    }

    List<Integer> geometryEpsgCodes() {
        return geometryColumns.values().stream().flatMap(List::stream)
                .map(geometry -> geometry.column().epsgCode()).distinct().sorted().toList();
    }

    private static TypeDescriptor type(DbMapping mapping, TypeRef ref) {
        return mapping.plan().type(ref).known().orElseThrow();
    }

    private static TypeDescriptor declaredType(DbMapping mapping, DbMapping.Column column) {
        var slot = (AttributeSlot) column.slot();
        var declared = type(mapping, slot.declaredType());
        if (declared instanceof CollectionType collection) {
            return type(mapping, new TypeRef(mapping.plan().snapshotId(), collection.elementType()));
        }
        return slot.declaredType().equals(slot.effectiveType())
                ? column.effectiveType().orElseThrow() : declared;
    }

    private static Symbol symbol(DbMapping mapping, SymbolRef ref) {
        return mapping.plan().symbol(ref).known().orElseThrow();
    }

    static String qualifiedName(DbMapping mapping, Symbol symbol) {
        String name = symbol.name().value();
        return symbol.owner().map(id -> qualifiedName(mapping, symbol(mapping,
                new SymbolRef(mapping.plan().snapshotId(), id))) + "." + name).orElse(name);
    }

    private static void addProperties(List<ColumnProperty> properties, Map<String, List<GeometryColumn>> geometries,
                                      DbMapping mapping, DbMapping.Table owner, String table, DbMapping.Column column) {
        addProperties(properties, geometries, mapping, owner, table, column, false);
    }

    private static void addProperties(List<ColumnProperty> properties, Map<String, List<GeometryColumn>> geometries,
                                      DbMapping mapping, DbMapping.Table owner, String table, DbMapping.Column column,
                                      boolean expandedField) {
        if (column.expandedStructure().isPresent()) {
            var expansion = column.expandedStructure().orElseThrow();
            for (var group : expansion.groups()) {
                group.typeColumn().ifPresent(marker -> properties.add(new ColumnProperty(table, null, marker,
                        Ili2dbLayout.PREFIX + "types", "[\"" + expansion.typeName() + "\"]")));
                for (var field : group.fields()) {
                    addProperties(properties, geometries, mapping, owner, table, field, !expansion.direct());
                }
            }
            return;
        }
        if (column.kind() == DbMapping.Kind.REFERENCE) {
            property(properties, table, null, column, "foreignKey", mapping.table(column.targetRelation()).name());
        }
        if (!(column.slot() instanceof AttributeSlot attribute) || column.textExpansion().isPresent()) return;

        var declaringType = new SymbolRef(mapping.plan().snapshotId(), attribute.attribute().owner().orElseThrow());
        String subtype = !declaringType.equals(owner.object().symbol())
                && mapping.isAssignableTo(declaringType, owner.object().symbol())
                ? mapping.storage(declaringType).discriminator() : null;
        var effective = column.effectiveType().orElseThrow();
        if (column.array().isPresent()) {
            var binding = column.array().orElseThrow();
            binding.idTarget().ifPresent(target ->
                    property(properties, table, null, column, "foreignKey", mapping.table(target).name()));
            if ((binding.kind() == DbMapping.Kind.ENUMERATION || binding.kind() == DbMapping.Kind.BOOLEAN)
                    && !(binding.type() instanceof EnumerationType enumeration && enumeration.treeValues())) {
                String domain = null;
                if (binding.declaredElement(mapping.plan(), attribute) instanceof DomainReferenceType alias) {
                    domain = qualifiedName(mapping, symbol(mapping, new SymbolRef(mapping.plan().snapshotId(), alias.targetDomain())));
                } else if (binding.kind() == DbMapping.Kind.BOOLEAN) {
                    domain = "INTERLIS.BOOLEAN";
                } else if (binding.type() instanceof AlignmentType alignment) {
                    domain = DbEnumeration.alignmentName(alignment.alignment());
                }
                if (domain != null) {
                    property(properties, table, null, column, "enumDomain", domain);
                    if (binding.wrapper().isEmpty()) {
                        property(properties, table, table, column, "enumDomain", domain);
                    }
                }
            }
            if (binding.type() instanceof TextType text && text.textKind() == TextKind.MTEXT) {
                property(properties, table, subtype, column, "textKind", "MTEXT");
            }
            return;
        }
        var jsonCollection = column.jsonValue().filter(DbJsonCollection.class::isInstance).map(DbJsonCollection.class::cast);
        var enumType = jsonCollection.map(DbJsonCollection::element).orElse(effective);
        var scalarKind = jsonCollection.map(DbJsonCollection::kind).orElse(column.kind());
        boolean enumTree = enumType instanceof EnumerationType enumeration && enumeration.treeValues();
        String typeKind = column.jsonValue().isPresent() ? "STRUCTURE" : switch (column.kind()) {
            case TEXT -> ((TextType) effective).textKind().name();
            case BOOLEAN -> "BOOLEAN";
            case DATE -> "DATE";
            case TIME -> "TIMEOFDAY";
            case DATETIME -> "DATETIME";
            case FORMATTED -> "FORMATTED";
            case UUID, OID_TEXT -> "OID";
            case CLASS_NAME -> "CLASSQNAME";
            case ATTRIBUTE_PATH -> "ATTRIBUTEQNAME";
            case BINARY -> "BINARY";
            case XML -> "XML";
            case INTEGER, BIGINT, DECIMAL -> "NUMERIC";
            case ENUMERATION -> enumTree ? "ENUMTREE" : "ENUM";
            case POINT -> "COORD";
            case MULTIPOINT -> "MULTICOORD";
            case POLYLINE, SURFACE -> ((GeometryType) effective).geometryKind().name();
            case MULTICURVE -> "MULTIPOLYLINE";
            case MULTISURFACE -> column.wrappedGeometry().isPresent() ? "MULTISURFACE" : ((GeometryType) effective).geometryKind().name();
            case REFERENCE, REFERENCE_TEXT -> null;
        };
        boolean scalarText = column.scalarText(mapping.schemaOptions());
        if (!scalarText && typeKind != null) property(properties, table, subtype, column, "typeKind", typeKind);
        if (!expandedField && !enumTree
                && (scalarKind == DbMapping.Kind.BOOLEAN || scalarKind == DbMapping.Kind.ENUMERATION)) {
            String domain = null;
            if (declaredType(mapping, column) instanceof DomainReferenceType alias) {
                domain = qualifiedName(mapping, symbol(mapping, new SymbolRef(mapping.plan().snapshotId(), alias.targetDomain())));
            } else if (scalarKind == DbMapping.Kind.BOOLEAN) {
                domain = "INTERLIS.BOOLEAN";
            } else if (enumType instanceof AlignmentType alignment) {
                domain = DbEnumeration.alignmentName(alignment.alignment());
            }
            if (domain != null) {
                boolean scalarEnum = column.kind() == DbMapping.Kind.ENUMERATION
                        && !(DbStructureShape.type(mapping.plan(), attribute) instanceof CollectionType);
                if (!scalarEnum && mapping.profile() == DbInheritance.Profile.NEW_CLASS
                        && !DbTextExpansion.isLocalisationBase(owner.object())) {
                    property(properties, table, owner.name(), column, "enumDomain", domain);
                    if (DbStructureShape.type(mapping.plan(), attribute) instanceof CollectionType) {
                        for (var storage : mapping.objectStorage()) {
                            if (storage.rows().contains(owner)
                                    && mapping.extendedFields(storage.object().symbol()).containsKey(attribute.symbol())) {
                                property(properties, table, storage.discriminator(), column, "enumDomain", domain);
                            }
                        }
                    }
                } else {
                    for (var type : mapping.objectStorage()) {
                        if (type.rows().contains(owner) && !type.object().modifiers().contains(guru.interlis.model.Modifier.ABSTRACT)
                                && mapping.applies(column, type.object().symbol())) {
                            String resolved = scalarEnum
                                    ? enumDomain(mapping, type.object().symbol(), attribute, domain) : domain;
                            property(properties, table, type.discriminator(), column, "enumDomain", resolved);
                        }
                    }
                }
            }
        }
        if (!scalarText && effective instanceof TextType text && text.textKind() == TextKind.MTEXT) {
            property(properties, table, subtype, column, "textKind", "MTEXT");
        }
        if (!scalarText && effective instanceof NumericType number) {
            number.range().unit().ifPresent(id -> {
                var unit = symbol(mapping, new SymbolRef(mapping.plan().snapshotId(), id));
                String name = unit.name().value();
                property(properties, table, subtype, column, "unit", name.substring(name.lastIndexOf('.') + 1));
            });
        }
        if (column.kind().geometry()) {
            geometries.computeIfAbsent(table, ignored -> new ArrayList<>())
                    .add(geometryColumn(properties, mapping, table, subtype, column));
        }
        String caption = metaText(attribute.attribute(), "ili2db.dispName");
        if (caption != null) property(properties, table, subtype, column, "dispName", caption);
    }

    // A shared scalar column can carry a different named domain for each concrete class.
    private static String enumDomain(DbMapping mapping, SymbolRef owner, AttributeSlot attribute, String inherited) {
        var override = mapping.extendedFields(owner).get(attribute.symbol());
        if (override == null) return inherited;
        var field = (AttributeSymbol) symbol(mapping, override);
        var snapshot = mapping.plan().snapshotId();
        if (type(mapping, new TypeRef(snapshot, field.declaredType())) instanceof DomainReferenceType alias) {
            return qualifiedName(mapping, symbol(mapping, new SymbolRef(snapshot, alias.targetDomain())));
        }
        return inherited;
    }

    String documentation(SymbolRef ref) {
        var doc = symbol(mapping, ref).header().documentation();
        return doc.isEmpty() ? null : doc.text();
    }

    String displayName(DbMapping.Table table) {
        return metaText(symbol(mapping, table.object().symbol()), "ili2db.dispName");
    }

    private static GeometryColumn geometryColumn(List<ColumnProperty> properties, DbMapping mapping,
                                                 String table, String subtype, DbMapping.Column column) {
        var coordinates = column.vertexCoordinates(mapping.plan());
        property(properties, table, subtype, column, Ili2dbLayout.GEOMETRY_TYPE_PROPERTY, column.geometryType());
        property(properties, table, subtype, column, Ili2dbLayout.SRID_PROPERTY, Integer.toString(column.epsgCode()));
        property(properties, table, subtype, column, "coordDimension", Integer.toString(column.dimensions()));
        var x = coordinates.axes().get(0);
        var y = coordinates.axes().get(1);
        Double minX = bound(properties, table, subtype, column, "c1Min", x.minimum());
        Double maxX = bound(properties, table, subtype, column, "c1Max", x.maximum());
        Double minY = bound(properties, table, subtype, column, "c2Min", y.minimum());
        Double maxY = bound(properties, table, subtype, column, "c2Max", y.maximum());
        if (column.dimensions() == 3) {
            var z = coordinates.axes().get(2);
            bound(properties, table, subtype, column, "c3Min", z.minimum());
            bound(properties, table, subtype, column, "c3Max", z.maximum());
        }
        return new GeometryColumn(column, minX, minY, maxX, maxY);
    }

    private static Double bound(List<ColumnProperty> properties, String table, String subtype, DbMapping.Column column,
                                String key, Optional<DecimalLiteral> limit) {
        if (limit.isEmpty()) return null;
        var value = limit.get();
        double extent = value.exactValue().doubleValue();
        if (!Double.isFinite(extent)) {
            throw new DbException("Coordinate bound exceeds DOUBLE storage at " + column.slot().name().declared());
        }
        int exponent = value.precision().exponent();
        String spelling = value.exactValue().scaleByPowerOfTen(-exponent).toPlainString();
        if (exponent != 0) spelling += "e" + exponent;
        property(properties, table, subtype, column, key, spelling);
        return extent;
    }

    private static void property(List<ColumnProperty> properties, String table, String subtype,
                                 DbMapping.Column column, String key, String value) {
        properties.add(new ColumnProperty(table, subtype, column.name(), Ili2dbLayout.PREFIX + key, value));
    }
}
