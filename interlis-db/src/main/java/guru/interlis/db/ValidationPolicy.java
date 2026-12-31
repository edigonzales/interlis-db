package guru.interlis.db;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.SymbolRef;
import guru.interlis.validation.ValidationPlan;
import guru.interlis.validation.host.ConstraintMessages;
import guru.interlis.validation.host.EffectiveValidationConfiguration;
import guru.interlis.validation.DatasetRuleCoverage;
import guru.interlis.validation.ValidationCode;
import guru.interlis.validation.ValidationDiagnostic;
import guru.interlis.validation.ValidationDiagnosticSink;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Host-side assessment of every finding. No changes to validator options, messages or coverage. */
record ValidationPolicy(boolean disableArea, boolean skipGeometry, boolean forceType,
                        List<JobConfig.Entry> rules, Optional<EffectiveValidationConfiguration> config) {
    static final ValidationPolicy DEFAULT = new ValidationPolicy(false, false, false, List.of(), Optional.empty());

    private static boolean legacyRule(JobConfig.Entry entry) {
        if (entry.section().equals("PARAMETER")) {
            return Set.of("multiplicity", "areaOverlapValidation", "defaultGeometryTypeValidation",
                    "allowOnlyMultiplicityReduction").contains(entry.key());
        }
        return !entry.section().startsWith("interlis.validator") && !entry.section().equals("ch.ehi.ilivalidator")
                && (entry.key().equals("type") || entry.key().equals("multiplicity"));
    }

    static ValidationPolicy resolve(Map<String, String> options, List<String> warnings, CancellationToken token) throws IOException {
        boolean area = Boolean.parseBoolean(options.get("--disableAreaValidation"));
        boolean geometry = Boolean.parseBoolean(options.get("--skipGeometryErrors"));
        boolean force = Boolean.parseBoolean(options.get("--forceTypeValidation"));
        var rules = new ArrayList<JobConfig.Entry>();
        if (options.containsKey("--validConfig")) {
            Path source = Path.of(options.get("--validConfig"));
            var entries = JobConfig.read(source);
            if (entries.stream().noneMatch(ValidationPolicy::legacyRule)) {
                var config = ValidatorConfig.load(source, Ili2dbCli.list(options.get("--models")), token);
                return new ValidationPolicy(area, geometry, force, List.of(), Optional.of(config));
            }
            for (var entry : entries) {
                if (!legacyRule(entry)) throw new DbException("Unsupported ili2db validation rule " + entry.key());
                if (entry.section().equals("PARAMETER")) {
                    if (entry.key().equals("multiplicity") && Set.of("on", "off", "warning").contains(entry.value())) {
                        rules.add(entry);
                    } else if (Set.of("areaOverlapValidation", "defaultGeometryTypeValidation", "allowOnlyMultiplicityReduction")
                            .contains(entry.key()) && Set.of("on", "off").contains(entry.value())) {
                        // 5.5.2 writes these three parameters after loading the INI, even when absent on the CLI.
                        warnings.add("CLI validation defaults override PARAMETER." + entry.key() + " in --validConfig");
                    } else throw new DbException("Unsupported validation parameter " + entry.key());
                } else {
                    if (!Set.of("type", "multiplicity").contains(entry.key()) || !Set.of("on", "off", "warning").contains(entry.value())) {
                        throw new DbException("Unsupported validation setting " + entry.key());
                    }
                    rules.add(entry);
                }
            }
        }
        if (force && (geometry || rules.stream().anyMatch(r -> r.key().equals("type") && !r.value().equals("on")))) {
            warnings.add("--forceTypeValidation keeps type and geometry checks active");
        }
        return new ValidationPolicy(area, geometry, force, List.copyOf(rules), Optional.empty());
    }

    /** Unlike the report's bounded example list, the sink sees all findings, including late failures. */
    final class Findings implements ValidationDiagnosticSink {
        private final Map<SymbolRef, String> types = new HashMap<>();
        private final Map<SymbolRef, String> counts = new HashMap<>();
        private final Set<ValidationCode> failures = EnumSet.noneOf(ValidationCode.class);
        private final Set<ValidationCode> warnings = EnumSet.noneOf(ValidationCode.class);
        private final Map<SymbolRef, Long> waivedGeometry = new HashMap<>();
        private final Optional<ConstraintMessages> messages;
        private String firstMessage;
        private long errors;
        private String multiplicity;

        private final Map<SymbolRef, SymbolRef> externalText = new HashMap<>();
        private final Set<SymbolRef> openCounts = new HashSet<>();

        Findings(DbMapping mapping, boolean openReferences, ValidationPlan plan) {
            messages = config.map(c -> new ConstraintMessages(mapping.plan().schema(), plan, c));
            if (openReferences) {
                mapping.tables().stream().flatMap(DbMapping.Table::columnBindings)
                        .filter(c -> c.kind() == DbMapping.Kind.REFERENCE_TEXT && c.external())
                        .forEach(c -> {
                            var field = c.catalogueReference().map(binding -> binding.field().symbol()).orElse(c.slot().symbol());
                            var owner = mapping.plan().symbol(field).known().orElseThrow().owner().orElseThrow();
                            externalText.put(field, new SymbolRef(field.snapshot(), owner));
                        });
            }
            for (var rule : rules) {
                if (rule.section().equals("PARAMETER")) {
                    multiplicity = rule.value();
                    continue;
                }
                var slot = mapping.plan().objects().stream().flatMap(o -> o.slots().stream())
                        .filter(s -> rule.section().equals(s.name().declared().toString())).findFirst()
                        .orElseThrow(() -> new DbException("Unknown validation attribute " + rule.section()));
                (rule.key().equals("type") ? types : counts).put(slot.symbol(), rule.value());
            }
        }

        @Override public void accept(ValidationDiagnostic finding) {
            var symbol = finding.rule().declaration();
            // --sqlExtRefCols explicitly permits a target outside this database.
            // Preserve full dataset checks for every other field and every other finding.
            if (finding.code() == ValidationCode.REFERENCE_TARGET_MISSING && externalText.containsKey(symbol)) {
                openCounts.add(symbol);
                openCounts.add(externalText.get(symbol));
                warnings.add(finding.code());
                return;
            }
            String level = switch (finding.code()) {
                case REQUIRED_VALUE_MISSING, REQUIRED_VALUE_UNDEFINED, CARDINALITY_VIOLATION -> counts.getOrDefault(symbol, multiplicity);
                case TEXT_TOO_LONG, TEXT_CHARACTER_NOT_ALLOWED, INVALID_NAME, INVALID_URI, VALUE_OUT_OF_RANGE,
                     ENUM_VALUE_NOT_ALLOWED, INVALID_TEMPORAL_VALUE, INVALID_FORMATTED_VALUE -> forceType ? null : types.get(symbol);
                case GEOMETRY_AREA_OVERLAP -> disableArea ? "off" : null;
                case GEOMETRY_DEGENERATE_SEGMENT, GEOMETRY_INVALID_ARC, GEOMETRY_RING_NOT_CLOSED,
                     GEOMETRY_SELF_INTERSECTION, GEOMETRY_HOLE_OUTSIDE_SHELL, GEOMETRY_INTERIOR_DISCONNECTED ->
                        skipGeometry && !forceType ? "off" : null;
                default -> null;
            };
            if ("off".equals(level)) {
                if (finding.code().name().startsWith("GEOMETRY_")) waivedGeometry.merge(symbol, 1L, Long::sum);
                return;
            }
            if ("warning".equals(level)) warnings.add(finding.code());
            else {
                errors++;
                failures.add(finding.code());
                if (firstMessage == null && messages.isPresent()) {
                    String text = messages.get().apply(finding);
                    if (!text.equals(finding.message())) firstMessage = text;
                }
            }
        }

        boolean openTarget(guru.interlis.validation.ValidationCoverage.RuleCount rule) {
            return switch (rule.family()) {
                case REFERENTIAL_INTEGRITY -> externalText.containsKey(rule.slot());
                case CARDINALITY -> rule.relationGap().isPresent() && openCounts.contains(rule.slot());
                default -> false;
            };
        }

        // A completed coverage check can also report the same geometry violations as the sink.
        // Never waive an unevaluated candidate, another declaration or an unrelated rule.
        boolean covers(DatasetRuleCoverage rule) {
            var declaration = rule.rule().declaration();
            // The AREA engine rechecks each shape but does not emit local findings twice.
            // A VIOLATED scope can therefore have zero additional pairwise findings.
            long waived = waivedGeometry.getOrDefault(declaration, 0L);
            return rule.rule().slot().filter(declaration::equals).isPresent()
                    && rule.undecidedCandidates() == 0 && waived > 0 && waived >= rule.violations();
        }

        void check(java.io.PrintWriter diagnostics) {
            for (var code : warnings) diagnostics.println("Warning: " + code);
            if (errors > 0) throw new DbException("Validation failed (" + errors + "): " + failures
                    + (firstMessage == null ? "" : " " + firstMessage));
        }
    }
}
