package guru.interlis.db;

import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.ArgumentsProvider;
import org.junit.jupiter.params.provider.ArgumentsSource;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Arrays;
import java.util.stream.Stream;

/** Simple comma-separated fixture parameters with one database identifier per row. */
@Retention(RetentionPolicy.RUNTIME)
@ArgumentsSource(DatabaseCases.Provider.class)
@interface DatabaseCases {
    String[] value() default {"GEOPACKAGE", "POSTGIS"};

    final class Provider implements ArgumentsProvider {
        static boolean selected(String backend) {
            String vendor = switch (backend) {
                case "GEOPACKAGE" -> "gpkg";
                case "POSTGIS" -> "postgis";
                default -> throw new IllegalArgumentException(backend);
            };
            return vendor.equals(System.getProperty("db.vendor", vendor));
        }

        @Override public Stream<? extends Arguments> provideArguments(ExtensionContext context) {
            var cases = context.getRequiredTestMethod().getAnnotation(DatabaseCases.class);
            return Arrays.stream(cases.value())
                    .map(row -> row.split("\\s*,\\s*"))
                    .filter(args -> selected(Arrays.stream(args)
                            .filter(s -> s.equals("GEOPACKAGE") || s.equals("POSTGIS")).findFirst().orElseThrow()))
                    .map(args -> Arguments.of((Object[]) args));
        }
    }
}
