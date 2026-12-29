package guru.interlis.db;

import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Path;

final class TestDatabase extends DbTestSupport.Target {
    private final Path work;
    private final String scope;

    TestDatabase(Path work, PostgreSQLContainer postgres, String name) {
        this(work, postgres, name, "");
    }

    TestDatabase(Path work, PostgreSQLContainer postgres, String name, String scope) {
        super(BackendTestFactory.reference(work, postgres, name, scope));
        this.work = work;
        this.scope = scope;
    }

    TestDatabase peer(String name) { return new TestDatabase(work, postgres, name, scope); }
}
