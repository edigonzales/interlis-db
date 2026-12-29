package guru.interlis.db;

import guru.interlis.datasets.DatasetIndex;
import guru.interlis.execution.CancellationToken;
import guru.interlis.repository.*;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** One invocation's model search path and DatasetIdx16 catalogue. Downloaded files live until job completion. */
final class JobResources implements AutoCloseable {
    private final List<URI> roots = new ArrayList<>();
    private final Map<URI, RepositoryIndex> indexes = new HashMap<>();
    private final Map<URI, Path> copies = new LinkedHashMap<>();
    private final Set<Path> inputs = new LinkedHashSet<>();
    private final CancellationToken token;
    private final RepositoryProxyConfiguration proxy;
    private HostRepositories.Access access;
    private DatasetIndex datasets;

    JobResources(List<String> dirs, Path input, Map<String, String> options, CancellationToken token) {
        this.token = token;
        if (options.containsKey("--proxyPort") && !options.containsKey("--proxy")) {
            throw new DbException("--proxyPort requires --proxy");
        }
        proxy = options.containsKey("--proxy") ? new RepositoryProxyConfiguration.HttpProxy(
                options.get("--proxy"), Integer.parseInt(options.getOrDefault("--proxyPort", "80")))
                : new RepositoryProxyConfiguration.SystemDefault();
        directories(dirs, input);
    }

    void directories(List<String> dirs, Path input) {
        roots.clear();
        datasets = null;
        if (dirs.isEmpty()) {
            if (input != null) roots.add(input.getParent().toUri());
            roots.add(Path.of(".").toAbsolutePath().normalize().toUri());
        }
        for (var dir : dirs) {
            if (dir.equals("%ILI_FROM_DB")) continue;
            if (dir.startsWith("https://") || dir.startsWith("http://")) {
                var uri = URI.create(dir.endsWith("/") ? dir : dir + "/");
                if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
                    throw new DbException("Invalid repository URL");
                }
                roots.add(uri);
                continue;
            }
            if (dir.equals("%XTF_DIR") || dir.startsWith("%XTF_DIR/")) {
                if (input == null) throw new DbException("No input for %XTF_DIR");
                dir = input.getParent() + dir.substring(8);
            } else if (dir.equals("%JAR_DIR") || dir.startsWith("%JAR_DIR/")) {
                try {
                    var jar = Path.of(Ili2dbCli.class.getProtectionDomain().getCodeSource().getLocation().toURI());
                    dir = (Files.isDirectory(jar) ? jar : jar.getParent()) + dir.substring(8);
                } catch (java.net.URISyntaxException e) {
                    throw new DbException("Cannot resolve %JAR_DIR");
                }
            }
            var path = Path.of(dir).toAbsolutePath().normalize();
            if (!Files.isDirectory(path)) throw new DbException("Expected a local model directory");
            roots.add(path.toUri());
        }
    }

    Set<Path> inputs() { return Set.copyOf(inputs); }

    private Path local(URI uri) throws IOException {
        if ("file".equals(uri.getScheme())) {
            Path file = Path.of(uri).toRealPath();
            inputs.add(file);
            return file;
        }
        if (copies.containsKey(uri)) return copies.get(uri);
        if (access == null) access = HostRepositories.createObserved(Path.of(".").toAbsolutePath(),
                RepositoryCacheConfiguration.disabled(), observation -> { }, proxy);
        var name = Path.of(uri.getPath()).getFileName();
        if (name == null || name.toString().matches("\\.{1,2}")) throw new DbException("Missing resource filename");
        try {
            var source = access.loader().load(new SourceLocator(uri.toASCIIString()), FetchPolicy.defaults(), token);
            var file = Files.createTempDirectory("interlis-db-").resolve(name);
            copies.put(uri, file);
            return Files.writeString(file, source.text());
        } catch (SourceLoadException e) {
            throw new DbException("Cannot load repository resource: " + e.reason());
        }
    }

    Path model(String name) throws IOException {
        for (URI root : roots) {
            boolean file = root.getScheme().equals("file");
            var catalogue = root.resolve("ilimodels.xml");
            if (!file || Files.isRegularFile(Path.of(catalogue))) {
                var index = indexes.get(root);
                if (index == null) {
                    try {
                        index = new RepositoryIndexReader().read(new IndexPayload(Files.readString(local(catalogue))),
                                new RepositoryBase(root));
                    } catch (RepositoryIndexException e) {
                        throw new DbException("Invalid ilimodels.xml: " + e.getMessage());
                    }
                    indexes.put(root, index);
                }
                for (var language : List.of("ili2_4", "ili2_3")) {
                    var selected = index.select(name, language, Optional.empty());
                    if (selected.isEmpty()) continue;
                    var location = selected.getFirst().location();
                    if (!file && !location.normalize().toASCIIString().startsWith(root.normalize().toASCIIString())
                            || file && !Path.of(location).toRealPath().startsWith(Path.of(root).toRealPath())) {
                        throw new DbException("Model outside repository");
                    }
                    return local(location);
                }
            } else {
                var match = ModelSelection.locate(name, Path.of(root), token);
                if (match != null) return match;
            }
        }
        return null;
    }

    List<Path> resolve(String value, DatasetIndex.Format format) throws IOException {
        if (!value.startsWith("ilidata:")) {
            var file = Path.of(value).toAbsolutePath().normalize();
            inputs.add(file);
            return List.of(file);
        }
        if (datasets == null) {
            var dirs = new ArrayList<Path>();
            var remote = new LinkedHashMap<URI, Path>();
            for (URI root : roots) {
                var uri = root.resolve("ilidata.xml");
                if ("file".equals(root.getScheme())) {
                    if (Files.isRegularFile(Path.of(uri))) dirs.add(Path.of(root));
                } else if ("https".equals(root.getScheme())) remote.put(uri, local(uri));
                else throw new DbException("Remote ilidata requires HTTPS");
            }
            datasets = new DatasetIndex(dirs, remote, token);
            inputs.addAll(datasets.sources());
        }
        var files = new ArrayList<Path>();
        for (var resource : datasets.resources(value.substring(8), format)) files.add(local(resource.uri()));
        return List.copyOf(files);
    }

    @Override public void close() throws IOException {
        if (access != null) access.close();
        for (Path path : copies.values()) {
            Files.deleteIfExists(path);
            Files.deleteIfExists(path.getParent());
        }
    }
}
