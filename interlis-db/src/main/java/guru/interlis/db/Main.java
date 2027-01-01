package guru.interlis.db;

import com.google.gson.Gson;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import guru.interlis.transfer.TransferProtocolException;
import guru.interlis.xtf23.Xtf23Exception;
import guru.interlis.xtf24.Xtf24Exception;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;

import static guru.interlis.db.CommandLineParser.Action.*;
import static guru.interlis.db.JobResult.Status.*;

/** Process boundary. Never render raw argv, connection properties or driver exception messages. */
public final class Main {
    private Main() { }

    public static void main(String[] args) {
        String backend;
        try (var input = Main.class.getResourceAsStream("/interlis-db.vendor")) {
            if (input == null) throw new IOException();
            backend = new String(input.readAllBytes(), StandardCharsets.UTF_8).strip();
            BackendRegistry.STANDARD.require(backend);
        } catch (IOException | DbException error) {
            System.err.println("Invalid or missing distribution vendor");
            System.exit(3);
            return;
        }
        System.exit(run(backend, args, new PrintWriter(System.out, true, StandardCharsets.UTF_8),
                new PrintWriter(System.err, true, StandardCharsets.UTF_8),
                System.getenv("INTERLIS_DB_PASSWORD"), Thread.currentThread()::isInterrupted));
    }

    static int run(String backend, String[] argv, PrintWriter out, PrintWriter err, String password, CancellationToken token) {
        var result = new JobResult();
        boolean json = Arrays.stream(argv).takeWhile(a -> !a.equals("--"))
                .anyMatch(a -> a.equals("--json") || a.equals("--json=true"));
        try {
            var args = CommandLineParser.parse(backend, argv);
            result.command = args.action().command();
            json = args.enabled("json");
            if (args.action() == HELP) {
                out.println(CommandLineParser.help(backend, CommandLineParser.Action.named(args.inputs().getFirst())));
            } else if (args.action() == VERSION) {
                var build = Main.class.getPackage().getImplementationVersion();
                if (build == null) build = Main.class.getModule().getDescriptor().rawVersion().orElse("development");
                result.details.put("version", build);
                try (var stream = Main.class.getResourceAsStream("/interlis-db.revision")) {
                    if (stream != null) result.details.put("gitCommit", new String(stream.readAllBytes(), StandardCharsets.UTF_8).strip());
                }
                result.details.put("cliVersion", 3);
                result.details.put("referenceVersion", "5.5.2");
                result.details.put("backends", List.of(backend));
                if (!json) out.println("interlis-db-" + backend + " " + build + " (CLI 3)");
            } else if (args.enabled("explain-config")) {
                result.phase = "configuration";
                result.details.put("configuration", CommandResolver.explain(args, token));
                if (!json) out.println(result.details.get("configuration"));
            } else {
                result.phase = "configuration";
                try (var job = CommandResolver.resolve(args, password, token)) {
                    execute(args, job, result, err, token);
                }
            }
        } catch (Exception failure) {
            var message = redact(failure(result, failure), password);
            result.diagnostic(message);
            err.println("Error: " + message + " (commit=" + result.commit + ")");
        }
        if (result.status == OK) result.phase = "completed";
        if (err.checkError()) {
            result.phase = "logging";
            result.status = OPERATIONAL_ERROR;
        }
        if (json) out.println(new Gson().toJson(result.document()));
        if (out.checkError()) {
            err.println("Error: Cannot write stdout (commit=" + result.commit + ")");
            err.flush();
            return OPERATIONAL_ERROR.ordinal();
        }
        return result.status.ordinal();
    }

    private static void execute(CommandLineParser.Parsed args, CommandResolver.Resolved job, JobResult result,
                                PrintWriter err, CancellationToken token) throws IOException {
        result.begin(job.request());
        try (var log = new JobLog(err, args)) {
            for (var warning : job.warnings()) line(result, log, "Warning: " + warning, job.password());
            if (args.enabled("verbose")) line(result, log, "Info: interlis-db-" + args.backend() + " " + result.command + " models " + job.request().models(), job.password());
            if (args.enabled("trace")) line(result, log, "Trace: " + job.request() + " models " + job.request().modelOrigin(), job.password());
            var buffer = new StringWriter();
            String error = null;
            try {
                job.execute(new PrintWriter(buffer), token, result);
                if (result.validation.equals("pending")) result.validation = "passed";
            } catch (Exception failure) {
                error = failure(result, failure);
                if (failure instanceof SQLException sql && job.request().target().provider().dataRejection(sql))
                    result.status = REJECTED;
            }
            for (var text : buffer.toString().lines().toList()) line(result, log, text, job.password());
            if (error != null) line(result, log, "Error: " + error, job.password());
            if (result.status == OK) result.phase = "logging";
            log.line(error == null ? "Info: ..." + result.command + " done" : "..." + result.command + " failed");
        }
    }

    private static String redact(String text, String password) {
        return password == null || password.isEmpty() ? text : text.replace(password, "[redacted]");
    }

    private static void line(JobResult result, JobLog log, String text, String password) throws IOException {
        text = redact(text, password);
        result.diagnostic(text);
        log.line(text);
    }

    private static String failure(JobResult result, Exception failure) {
        boolean usage = result.phase.equals("arguments") || result.phase.equals("configuration");
        var status = switch (failure) {
            case OperationCancelledException ignored -> CANCELLED;
            case DbException.Incomplete ignored -> INCOMPLETE;
            case DbException.InvalidInput ignored -> REJECTED;
            case DbException.Validation ignored -> REJECTED;
            case DbException.Operational ignored -> OPERATIONAL_ERROR;
            case DbException ignored -> usage ? USAGE_ERROR : REJECTED;
            case IllegalArgumentException ignored -> usage ? USAGE_ERROR : OPERATIONAL_ERROR;
            case TransferProtocolException ignored -> REJECTED;
            case Xtf23Exception ignored -> REJECTED;
            case Xtf24Exception ignored -> REJECTED;
            case guru.interlis.validation.ValidationStreamException ignored -> REJECTED;
            case guru.interlis.validation.ValidationLimitException ignored -> INCOMPLETE;
            default -> OPERATIONAL_ERROR;
        };
        result.status = status;
        if (failure instanceof DbException.Operational) return failure.getMessage();
        if (failure instanceof DbException.Validation || status == INCOMPLETE) {
            result.phase = "validation";
            result.validation = status.label();
        }
        if (failure instanceof SQLException sql) return "Database operation failed (SQL code "
                + (sql.getSQLState() == null ? sql.getErrorCode() : sql.getSQLState()) + ")";
        if (status == OPERATIONAL_ERROR) return "Operation failed during " + result.phase;
        return Objects.toString(failure.getMessage(), status.label());
    }
}
