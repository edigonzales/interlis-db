package guru.interlis.db;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;

/** Keep syntax and process entry points out of the database operations. */
final class CommandBoundaryTest {
    @Test void operationsDoNotInterpretCliSyntax() throws Exception {
        var forbidden = Pattern.compile("\\b(Main|CommandLineParser|CommandResolver|Ili2dbCli|NativeOptions)\\b|--[a-zA-Z]");
        var removed = Pattern.compile("\\b(Ili2dbCli|Ili2gpkg|Ili2pg|Ili2duckdb|Ili2filegdb|CommandHost|NativeOptions|TransferRule)\\b"
                + "|DatabaseCommand\\.Profile|--[a-z]+[A-Z]");
        var cli = Set.of("CommandLineParser.java", "CommandResolver.java", "CommandTarget.java",
                "CommandSettings.java", "Main.java", "JobLog.java");
        try (var sources = Files.walk(Path.of("src/main/java"))) {
            for (var path : sources.filter(p -> p.toString().endsWith(".java")).toList()) {
                String name = path.getFileName().toString();
                var source = Files.readString(path);
                var legacy = removed.matcher(source);
                assertFalse(legacy.find(), () -> name + " references retired CLI syntax: " + legacy.group());
                if (cli.contains(name)) continue;
                var match = forbidden.matcher(source);
                assertFalse(match.find(), () -> name + " depends on CLI syntax or classes: " + match.group());
            }
        }
    }
}
