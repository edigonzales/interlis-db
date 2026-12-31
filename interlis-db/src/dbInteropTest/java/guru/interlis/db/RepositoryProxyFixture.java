package guru.interlis.db;

import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A loopback-only proxy that serves a repository index and an INTERLIS model. */
final class RepositoryProxyFixture {
    private RepositoryProxyFixture() { }

    interface Client {
        void run(String port) throws Exception;
    }

    static void verify(Path work, Client client) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var index = """
                <?xml version="1.0" encoding="UTF-8"?>
                <TRANSFER xmlns="http://www.interlis.ch/INTERLIS2.3">
                <HEADERSECTION SENDER="test" VERSION="2.3"><MODELS>
                <MODEL NAME="IliRepository20" VERSION="2020-01-15" URI="http://models.interlis.ch/core"/>
                </MODELS></HEADERSECTION><DATASECTION><IliRepository20.RepositoryIndex BID="b1">
                <IliRepository20.RepositoryIndex.ModelMetadata TID="1">
                <Name>Assoc1</Name><SchemaLanguage>ili2_3</SchemaLanguage><File>sub/fixture.ili</File>
                <Version>2015-09-23</Version><publishingDate>2015-09-23</publishingDate>
                <Issuer>mailto:ce@eisenhutinformatik.ch</Issuer><browseOnly>false</browseOnly>
                </IliRepository20.RepositoryIndex.ModelMetadata></IliRepository20.RepositoryIndex></DATASECTION></TRANSFER>
                """;
        var paths = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        server.createContext("/", exchange -> {
            try (exchange) {
                var path = exchange.getRequestURI().getPath();
                paths.add(path);
                var bytes = switch (path) {
                    case "/repo/ilimodels.xml" -> index.getBytes(StandardCharsets.UTF_8);
                    case "/repo/sub/fixture.ili" -> Files.readAllBytes(work.resolve("Assoc1.ili"));
                    default -> null;
                };
                if (bytes == null) exchange.sendResponseHeaders(404, -1);
                else {
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                }
            }
        });
        server.start();
        try {
            client.run(Integer.toString(server.getAddress().getPort()));
            assertTrue(paths.containsAll(Set.of("/repo/ilimodels.xml", "/repo/sub/fixture.ili")), paths::toString);
        } finally {
            server.stop(0);
        }
    }
}
