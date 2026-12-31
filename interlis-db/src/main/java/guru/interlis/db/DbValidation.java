package guru.interlis.db;

import guru.interlis.execution.CancellationToken;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferReader;
import guru.interlis.validation.*;
import guru.interlis.validation.jts.JtsGeometryEngine;

import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;
import guru.interlis.transfer.TransferIdentity.BasketId;

/** One delivery or one consistent query. No transaction or reader ownership. */
final class DbValidation implements AutoCloseable {
    private final DbMapping mapping;
    private final CancellationToken token;
    private final ValidationPlan plan;
    private final boolean round;
    private final InMemoryValidationStorage storage;
    private final DatasetValidationSession session;
    private final boolean roundArcSupports;
    private final boolean externalModelPaths;
    private final java.io.PrintWriter diagnostics;
    private final ValidationPolicy.Findings findings;
    private final ValidationReferences stored;
    private int inputs;

    DbValidation(Database db, DbMapping mapping, boolean validate, boolean round, boolean partial, CancellationToken token,
                 java.util.Set<TransferRule> rules, boolean standaloneCheck, java.io.PrintWriter diagnostics, ValidationPolicy policy) {
        stored = validate && rules.contains(TransferRule.STORED_REFERENCES) ? new ValidationReferences(db, mapping, token) : null;
        roundArcSupports = rules.contains(TransferRule.ARC_ROUNDING);
        externalModelPaths = rules.contains(TransferRule.EXTERNAL_MODEL_PATHS) && !standaloneCheck;
        this.diagnostics = diagnostics;
        this.mapping = mapping;
        this.token = token;
        this.round = round;
        if (validate || round) {
            var bindings = RuntimeBindings.empty().withGeometry(rules.contains(TransferRule.BOUNDARY_CONTACTS) ? new BoundaryGeometry() : JtsGeometryEngine.standard());
            ValidationPlanningResult result;
            try {
                result = policy.config().isPresent() ? ValidatorConfig.plan(mapping, bindings, policy.config().get())
                        : ValidationPlanner.plan(mapping.plan(), ValidationProfile.DATASET, bindings);
            } catch (IllegalArgumentException failure) {
                throw new DbException("Cannot bind validator configuration: " + failure.getMessage(), failure);
            }
            if (!(result instanceof ValidationPlanningResult.Ready ready)) {
                throw new DbException("Cannot prepare validation for the selected models");
            }
            plan = ready.plan();
        } else plan = null;
        boolean openReferences = rules.contains(TransferRule.STORED_REFERENCES) && mapping.schemaOptions().contains(Ili2dbLayout.SchemaOption.EXTERNAL_REFERENCE_TEXT);
        var options = new DatasetOptions(ValidationOptions.defaults().withNumericRounding(round),
                partial ? DatasetScope.PARTIAL_DATASET : DatasetScope.SUPPLIED_DATASET);
        try {
            findings = validate && (openReferences || !policy.equals(ValidationPolicy.DEFAULT))
                    ? policy.new Findings(mapping, openReferences, plan) : null;
        } catch (IllegalArgumentException failure) {
            throw new DbException("Cannot bind validator messages: " + failure.getMessage(), failure);
        }
        storage = validate ? new InMemoryValidationStorage() : null;
        session = !validate ? null : findings == null ? DatasetValidator.session(plan, options, storage)
                : DatasetValidator.session(plan, options, storage, findings);
    }

    boolean externalReferences() { return stored != null && stored.active(); }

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
                    event = !roundArcSupports ? plan.roundNumbers(current, object, token)
                            : plan.roundNumbersIncludingArcSupports(current, object, token);
                }
            }
            receiver.accept(event);
        }
    }

    void read(TransferReader reader, ImportSession.InputSession receiver, ImportSession.InputSelection selection,
              InputIdentities references, Map<String, BasketId> local, boolean multiple)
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
                // The observer sees the original wire values. Only the validation view binds
                // stable 2.3 UUIDs from separately supplied reference datasets.
                var view = references == null ? reader : references.bindUuids(reader);
                if (externalReferences()) {
                    stored.input(local, multiple);
                    // Evaluate the filter in the input language, before translating the basket.
                    var bound = new TransferReader(mapping.plan(), true) {
                        private boolean selected;
                        boolean selected(TransferEvent.StartBasket ignored) { return selected; }

                        @Override public Optional<XtfEncoding> xtfEncoding() { return view.xtfEncoding(); }
                        @Override protected Optional<TransferEvent> readEvent(CancellationToken cancellation) {
                            var next = view.readNext(cancellation);
                            try {
                                if (next.isEmpty()) return next;
                                var event = next.orElseThrow();
                                if (event instanceof TransferEvent.StartBasket basket) {
                                    selected = selection.includes(mapping.plan(), basket);
                                }
                                return selected ? Optional.of(stored.bind(event)) : next;
                            } catch (SQLException failure) {
                                throw new WriteFailure(failure);
                            }
                        }
                        @Override protected void release() { /* DbTransfer owns the reader. */ }
                    };
                    session.readInput(input(), bound, bound::selected, token);
                } else session.readInput(input(), view, basket -> selection.includes(mapping.plan(), basket), token);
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
        if (externalReferences()) stored.query();
        if (session == null) source.emit(writer);
        else session.<SQLException>readEvents(input(), mapping.plan(), basket -> true,
                sink -> source.emit(event -> {
                    sink.accept(externalReferences() ? stored.bind(event) : event);
                    writer.accept(event);
                }), token);
        finish();
    }

    void finish() throws SQLException {
        if (session == null) return;
        if (externalReferences()) stored.supply(session);
        var report = session.finish(token);
        if (findings != null) findings.check(diagnostics);
        else if (report.detectedViolations() != 0) {
            var codes = report.examples().stream().map(d -> d.code().toString()).distinct().toList();
            throw new DbException.Validation("Validation failed (" + report.detectedViolations() + "): " + codes);
        }
        var coverage = report.coverage();
        if (!coverage.incompleteContext().isEmpty() || coverage.missingRuntimeContext().stream().anyMatch(rule -> !externalModelPath(rule) && !(findings != null && findings.openTarget(rule)))
                || !coverage.unsupportedValues().isEmpty() || !coverage.notChecked().isEmpty()
                || !coverage.unavailableFamilies().isEmpty()
                || !session.missingRequirements().isEmpty() || !session.unavailableSources().isEmpty()
                || coverage.datasetRules().stream().anyMatch(rule -> switch (rule.outcome()) {
                    case SATISFIED, NOT_APPLICABLE -> false;
                    case VIOLATED -> findings == null || !findings.covers(rule);
                    default -> true;
                })) {
            throw new DbException.Incomplete("Incomplete validation scope: " + coverage.unavailableFamilies()
                    + " unchecked rules " + coverage.notChecked().size());
        }
    }

    // Unrestricted CLASS and ATTRIBUTE values may name a model outside the installed schema.
    // The codec checks the path syntax. Keep unavailable semantic checks visible to the caller.
    private boolean externalModelPath(ValidationCoverage.RuleCount rule) {
        if (!externalModelPaths || rule.family() != ValidationCoverage.RuleFamily.VALUE_RANGE) return false;
        var slot = mapping.plan().object(rule.objectType()).orElseThrow().slots().stream()
                .filter(field -> field.symbol().equals(rule.slot())).findFirst().orElse(null);
        if (!(slot instanceof guru.interlis.transfer.AttributeSlot attribute)) return false;
        var type = mapping.plan().type(attribute.effectiveType()).known().orElse(null);
        if (!(type instanceof guru.interlis.model.ClassValueType name && name.restrictions().isEmpty()
                || type instanceof guru.interlis.model.AttributePathType path && path.owner().isEmpty() && path.restrictions().isEmpty())) {
            return false;
        }
        diagnostics.println("Warning: Cannot resolve unrestricted model path at " + attribute.name().declared());
        return true;
    }

    @Override public void close() {
        if (session == null) return;
        try (storage) { session.close(); }
    }
}
