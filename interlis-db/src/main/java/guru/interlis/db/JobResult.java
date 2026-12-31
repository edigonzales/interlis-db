package guru.interlis.db;

import java.util.*;

/** Observable facts about one operation. A diagnostic failure cannot undo a confirmed commit. */
final class JobResult {
    enum Status {
        OK, REJECTED, USAGE_ERROR, OPERATIONAL_ERROR, CANCELLED, INCOMPLETE;

        String label() { return name().toLowerCase(Locale.ROOT).replace('_', '-'); }
    }

    final Map<String, Object> details = new LinkedHashMap<>();
    final List<Map<String, String>> diagnostics = new ArrayList<>();
    String command = "unknown";
    String phase = "arguments";
    String commit = "not-applicable";
    String output = "not-applicable";
    String validation = "not-applicable";
    Status status = Status.OK;

    void begin(DatabaseCommand.Request request) {
        phase = "execution";
        var command = request.command();
        if (request.target().options().setupPgExt()) details.put("extensions", "separate-autocommit");
        if (command instanceof DatabaseCommand.ExportData || command instanceof DatabaseCommand.ExportMetaConfig)
            output = "pending";
        else if (!(command instanceof DatabaseCommand.ValidateData)) commit = "not-started";
        Boolean check = switch (command) {
            case DatabaseCommand.ValidateData ignored -> true;
            case DatabaseCommand.ExportData export -> export.query().validate();
            case DatabaseCommand.ImportWithSchema job -> job.data().delivery().validate();
            case DatabaseCommand.ImportData data -> data.delivery().validate();
            case DatabaseCommand.UpdateBaskets update -> update.delivery().validate();
            case DatabaseCommand.ReplaceDataset replace -> replace.delivery().validate();
            default -> null;
        };
        if (check != null) validation = check ? "pending" : "disabled";
    }

    void diagnostic(String message) {
        diagnostics.add(Map.of("source", "interlis-db", "message", message));
    }

    Map<String, Object> document() {
        var result = new LinkedHashMap<String, Object>();
        result.put("formatVersion", 1);
        result.put("command", command);
        result.put("status", status.label());
        result.put("exitCode", status.ordinal());
        result.put("phase", phase);
        result.put("commit", commit);
        result.put("output", output);
        result.put("validation", validation);
        result.put("diagnostics", diagnostics);
        result.putAll(details);
        return result;
    }
}
