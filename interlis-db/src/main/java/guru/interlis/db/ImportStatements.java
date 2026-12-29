package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.DbMapping.CompositionColumn;
import guru.interlis.db.DbMapping.DirectCollection;
import guru.interlis.db.DbMapping.SecondaryGeometry;
import guru.interlis.db.DbMapping.Table;
import guru.interlis.db.ImportSession.ReferenceColumn;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.stream.Collectors;

import static guru.interlis.db.Database.closeStatements;
import static guru.interlis.db.Database.quote;
import static guru.interlis.db.Ili2dbLayout.T_BASKET;
import static guru.interlis.db.Ili2dbLayout.T_CREATE_DATE;
import static guru.interlis.db.Ili2dbLayout.T_DATASET_NAME;
import static guru.interlis.db.Ili2dbLayout.T_ILI_TID;
import static guru.interlis.db.Ili2dbLayout.T_LAST_CHANGE;
import static guru.interlis.db.Ili2dbLayout.T_SEQ;
import static guru.interlis.db.Ili2dbLayout.T_TYPE;
import static guru.interlis.db.Ili2dbLayout.T_USER;

/** Prepared writes reused across baskets. Only bind values at the point of insertion. */
final class ImportStatements implements AutoCloseable {
    private final Database db;
    private final DbMapping mapping;
    final boolean datasetColumn;
    final boolean standardColumns;
    private final Map<String, PreparedStatement> inserts = new HashMap<>();
    private final Map<String, PreparedStatement> objectUpdates = new HashMap<>();
    private final Map<CompositionColumn, PreparedStatement> structureInserts = new HashMap<>();
    private final Map<ReferenceColumn, PreparedStatement> updates = new HashMap<>();

    ImportStatements(Database db, DbMapping mapping) {
        this.db = db;
        this.mapping = mapping;
        datasetColumn = mapping.schemaOptions().contains(Ili2dbLayout.SchemaOption.DATASET_COLUMN);
        standardColumns = mapping.schemaOptions().contains(Ili2dbLayout.SchemaOption.STANDARD_COLUMNS);
    }

    private PreparedStatement batch;
    private int queued;

    void write(PreparedStatement statement, String context) throws SQLException {
        if (db.batchSize() == 1) {
            if (statement.executeUpdate() != 1) throw new DbException("Could not write object " + context);
            return;
        }
        if (statement != batch) flush();
        batch = statement;
        statement.addBatch();
        if (++queued >= db.batchSize()) flush();
    }

    void flush() throws SQLException {
        if (queued == 0) return;
        var counts = batch.executeBatch();
        if (counts.length != queued) throw new DbException("Incomplete batch");
        for (int count : counts) {
            if (count != 1 && count != java.sql.Statement.SUCCESS_NO_INFO) throw new DbException("Incomplete batch");
        }
        queued = 0;
    }

    PreparedStatement row(Table table, boolean update) throws SQLException {
        var cache = update ? objectUpdates : inserts;
        var statement = cache.get(table.name());
        if (statement == null) {
            statement = prepareWrite(table, null, update);
            cache.put(table.name(), statement);
        }
        return statement;
    }

    PreparedStatement structure(Table table, CompositionColumn column) throws SQLException {
        var statement = structureInserts.get(column);
        if (statement == null) {
            statement = prepareWrite(table, column, false);
            structureInserts.put(column, statement);
        }
        return statement;
    }

    PreparedStatement collection(DirectCollection collection) throws SQLException {
        var statement = inserts.get(collection.table());
        if (statement == null) {
            var fields = new ArrayList<>(List.of(db.rowId()));
            if (mapping.hasBasketColumn()) fields.add(T_BASKET);
            fields.addAll(writeMetadataColumns(false));
            fields.addAll(List.of(T_SEQ, quote(collection.ownerColumn())));
            for (var column : collection.columns()) {
                writeColumns(column).forEach(name -> fields.add(quote(name)));
            }
            String sql = "INSERT INTO " + db.table(collection.table()) + " (" + String.join(", ", fields)
                    + ") VALUES (" + String.join(", ", Collections.nCopies(fields.size(), "?")) + ")";
            statement = db.connection().prepareStatement(sql);
            inserts.put(collection.table(), statement);
        }
        return statement;
    }

    PreparedStatement geometry(SecondaryGeometry geometry, boolean update) throws SQLException {
        var statements = update ? objectUpdates : inserts;
        var statement = statements.get(geometry.table());
        if (statement == null) {
            String table = db.table(geometry.table());
            String field = quote(geometry.column().name());
            String parameter = db.geometry().geometryParameter();
            var metadata = writeMetadataColumns(update);
            String sql = update
                    ? "UPDATE " + table + " SET " + field + " = " + parameter
                            + metadata.stream().map(name -> ", " + name + " = ?").collect(Collectors.joining())
                            + " WHERE " + db.rowId() + " = ? AND " + T_BASKET + " = ?"
                    : "INSERT INTO " + table + " (" + field + ", "
                            + String.join(", ", metadata) + (metadata.isEmpty() ? "" : ", ") + db.rowId()
                            + (mapping.hasBasketColumn() ? ", " + T_BASKET : "")
                            + ") VALUES (" + parameter + ", ?".repeat(metadata.size() + (mapping.hasBasketColumn() ? 2 : 1)) + ")";
            statement = db.connection().prepareStatement(sql);
            statements.put(geometry.table(), statement);
        }
        return statement;
    }

    private PreparedStatement prepareWrite(Table table, CompositionColumn composition, boolean update) throws SQLException {
        var names = new ArrayList<String>();
        var values = new ArrayList<String>();
        if (!update) {
            names.add(db.rowId());
            values.add("?");
        }
        if (mapping.hasBasketColumn()) {
            names.add(T_BASKET);
            values.add("?");
        }
        for (String metadata : writeMetadataColumns(update)) {
            names.add(metadata);
            values.add("?");
        }
        if (table.hasDiscriminator()) {
            names.add(T_TYPE);
            values.add("?");
        }
        if (table.hasTidColumn()) {
            names.add(T_ILI_TID);
            values.add("?");
        }
        if (composition != null) {
            names.add(T_SEQ);
            names.add(quote(composition.ownerColumn()));
            values.add("?");
            values.add("?");
        }
        for (var column : table.columns()) {
            for (var name : writeColumns(column)) {
                names.add(quote(name));
                values.add(column.kind().geometry() ? db.geometry().geometryParameter()
                        : column.jsonValue().isPresent() ? db.sql().jsonParameter() : "?");
            }
        }
        if (update) {
            var assignments = new StringJoiner(", ");
            for (int i = 0; i < names.size(); i++) assignments.add(names.get(i) + " = " + values.get(i));
            return db.connection().prepareStatement("UPDATE " + db.table(table.name()) + " SET " + assignments
                    + " WHERE " + db.rowId() + " = ? AND " + T_BASKET + " = ?");
        }
        return db.connection().prepareStatement("INSERT INTO " + db.table(table.name())
                + " (" + String.join(", ", names) + ") VALUES (" + String.join(", ", values) + ")");
    }

    private List<String> writeColumns(Column column) {
        return column.kind() == DbMapping.Kind.REFERENCE
                ? mapping.referenceBinding(column).writeColumns() : column.physicalNames();
    }

    private List<String> writeMetadataColumns(boolean update) {
        var columns = new ArrayList<String>(4);
        if (datasetColumn) columns.add(T_DATASET_NAME);
        if (standardColumns) {
            columns.add(T_LAST_CHANGE);
            if (!update) columns.add(T_CREATE_DATE);
            columns.add(T_USER);
        }
        return columns;
    }

    PreparedStatement referenceUpdate(ReferenceColumn key) throws SQLException {
        var statement = updates.get(key);
        if (statement == null) {
            statement = db.connection().prepareStatement("UPDATE " + db.table(key.table())
                    + " SET " + quote(key.column().name()) + " = ? WHERE " + db.rowId() + " = ?");
            updates.put(key, statement);
        }
        return statement;
    }

    @Override
    public void close() throws SQLException {
        var statements = new ArrayList<>(inserts.values());
        statements.addAll(structureInserts.values());
        statements.addAll(objectUpdates.values());
        statements.addAll(updates.values());
        closeStatements(statements);
    }
}
