package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;

import java.util.Set;

/** Pure storage and safety constraints shared by schema planning and existing-layout binding. */
record BackendProfile(String id, IdentifierRules names, ArrayStorage arrays, boolean extendedChecks,
                      Set<Access> access, Set<String> geometryTypes, int maxDimensions, boolean spatialIndexes) {
    enum ArrayStorage { JSON_TEXT, TYPED, NONE }
    enum Access { CREATE, EXTEND, EXPORT, IMPORT, UPDATE, REPLACE, DELETE }

    BackendProfile {
        access = Set.copyOf(access);
        geometryTypes = Set.copyOf(geometryTypes);
    }

    static final Set<String> FULL_GEOMETRY = Set.of("POINT", "MULTIPOINT", "COMPOUNDCURVE", "CURVEPOLYGON",
            "MULTICURVE", "MULTISURFACE", "LINESTRING", "POLYGON", "MULTILINESTRING", "MULTIPOLYGON");

    void require(Access intent) {
        if (access.contains(intent)) return;
        String requirement = switch (intent) {
            case CREATE, EXTEND -> "atomic schema changes";
            case DELETE, REPLACE, UPDATE -> "protected writes with complete incoming reference checks";
            case EXPORT -> "consistent reads";
            case IMPORT -> "transactional imports";
        };
        throw new DbException(id + " cannot " + intent + ": missing " + requirement);
    }

    void validate(Access intent, DbMapping mapping, boolean indexes) {
        require(intent);
        for (var table : mapping.tables()) {
            table.columnBindings().forEach(column -> validate(intent, column, indexes));
            for (var geometry : table.secondaryGeometries()) validate(intent, geometry.column(), indexes);
            for (var collection : table.directCollections()) {
                for (var column : collection.columns()) validate(intent, column, indexes);
            }
        }
    }

    private void validate(Access intent, Column column, boolean indexes) {
        String missing = null;
        if (column.array().isPresent() && arrays == ArrayStorage.NONE) missing = "array storage";
        if (column.kind().geometry()) {
            if (!geometryTypes.contains(column.geometryType()) || column.dimensions() > maxDimensions) {
                missing = column.dimensions() + "D " + column.geometryType();
            } else if (indexes && !spatialIndexes) missing = "spatial indexes";
        }
        if (missing != null) {
            throw new DbException(id + " cannot " + intent + ": missing " + missing + " at "
                    + column.slot().name().declared());
        }
    }
}
