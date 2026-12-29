package guru.interlis.db;

import guru.interlis.execution.CancellationToken;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferReader;
import guru.interlis.validation.*;
import guru.interlis.validation.jts.JtsGeometryEngine;

import java.sql.SQLException;

/** One delivery or one consistent query. No transaction or reader ownership. */
final class DbValidation implements AutoCloseable {
    private final DbMapping mapping;
    private final CancellationToken token;
    private final ValidationPlan plan;
    private final boolean round;
    private final InMemoryValidationStorage storage;
    private final DatasetValidationSession session;
    private int inputs;

    DbValidation(DbMapping mapping, boolean validate, boolean round, boolean partial, CancellationToken token) {
        this.mapping = mapping;
        this.token = token;
        this.round = round;
        if (validate || round) {
            var bindings = RuntimeBindings.empty().withGeometry(JtsGeometryEngine.standard());
            var result = ValidationPlanner.plan(mapping.plan(), ValidationProfile.DATASET, bindings);
            if (!(result instanceof ValidationPlanningResult.Ready ready)) {
                throw new DbException("Cannot prepare validation for the selected models");
            }
            plan = ready.plan();
        } else plan = null;
        storage = validate ? new InMemoryValidationStorage() : null;
        var options = new DatasetOptions(ValidationOptions.defaults().withNumericRounding(round),
                partial ? DatasetScope.PARTIAL_DATASET : DatasetScope.SUPPLIED_DATASET);
        session = validate ? DatasetValidator.session(plan, options, storage) : null;
    }

    private InputDescriptor input() {
        return new InputDescriptor(new InputId("input-" + ++inputs), InputRole.PRIMARY);
    }

    private static final class WriteFailure extends RuntimeException {
        WriteFailure(SQLException cause) { super(cause); }
    }

    private final class Observer {
        private TransferEvent.StartBasket current;

        void forward(TransferReader reader, TransferReceiver receiver, ImportSession.InputSelection selection,
                     TransferEvent event) throws SQLException {
            if (event instanceof TransferEvent.StartTransfer && !reader.stableIdentityNamespaces().isEmpty()) {
                throw new DbException("Expected the selected model and transfer-scoped identities in XTF");
            }
            if (round) {
                if (event instanceof TransferEvent.StartBasket basket) {
                    current = selection.includes(mapping.plan(), basket) ? basket : null;
                } else if (event instanceof TransferEvent.ObjectEvent object && current != null) {
                    event = plan.roundNumbers(current, object, token);
                }
            }
            receiver.accept(event);
        }
    }

    void read(TransferReader reader, ImportSession.InputSession receiver, ImportSession.InputSelection selection)
            throws SQLException {
        var observer = new Observer();
        if (session == null) {
            for (var next = reader.readNext(token); next.isPresent(); next = reader.readNext(token)) {
                observer.forward(reader, receiver, selection, next.orElseThrow());
            }
        } else {
            reader.observeEvents((event, cancellation) -> {
                try {
                    observer.forward(reader, receiver, selection, event);
                } catch (SQLException failure) {
                    throw new WriteFailure(failure);
                }
            });
            try {
                session.readInput(input(), reader, basket -> selection.includes(mapping.plan(), basket), token);
            } catch (WriteFailure failure) {
                throw (SQLException) failure.getCause();
            }
        }
        receiver.endOfInput();
    }

    @FunctionalInterface
    interface Source {
        void emit(TransferReceiver receiver) throws SQLException;
    }

    void query(TransferReceiver writer, Source source) throws SQLException {
        if (session == null) source.emit(writer);
        else session.<SQLException>readEvents(input(), mapping.plan(), basket -> true,
                sink -> source.emit(event -> {
                    sink.accept(event);
                    writer.accept(event);
                }), token);
        finish();
    }

    void finish() {
        if (session == null) return;
        var report = session.finish(token);
        if (report.detectedViolations() != 0) {
            var codes = report.examples().stream().map(d -> d.code().toString()).distinct().toList();
            throw new DbException("Validation failed (" + report.detectedViolations() + "): " + codes);
        }
        var coverage = report.coverage();
        if (!coverage.incompleteContext().isEmpty() || !coverage.missingRuntimeContext().isEmpty()
                || !coverage.unsupportedValues().isEmpty() || !coverage.notChecked().isEmpty()
                || !coverage.unavailableFamilies().isEmpty()
                || !session.missingRequirements().isEmpty() || !session.unavailableSources().isEmpty()
                || coverage.datasetRules().stream().anyMatch(rule -> switch (rule.outcome()) {
                    case SATISFIED, NOT_APPLICABLE -> false;
                    default -> true;
                })) {
            throw new DbException("Incomplete validation scope: " + coverage.unavailableFamilies()
                    + " unchecked rules " + coverage.notChecked().size());
        }
    }

    @Override public void close() {
        if (session == null) return;
        try (storage) { session.close(); }
    }
}
