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
    final JobOutputs outputs = new JobOutputs();
    private final List<URI> roots = new ArrayList<>();
    private final Map<URI, RepositoryIndex> indexes = new HashMap<>();
    private final Map<URI, Path> copies = new LinkedHashMap<>();
    private final Set<Path> inputs = new LinkedHashSet<>();
    private final CancellationToken token;
    private final RepositoryProxyConfiguration proxy;
    private HostRepositories.Access access;
    private final Map<URI, DatasetIndex> datasets = new HashMap<>();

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
        datasets.clear();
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

    void protectValidatorFiles(String value) throws IOException {
        var file = resolve(value, DatasetIndex.Format.INI, false).getFirst();
        if (!Files.isRegularFile(file)) return;
        // Inactive settings must not change job selection. Still protect every included input.
        var policy = ValidationPolicy.resolve(Map.of("--validConfig", file.toString()), new ArrayList<>(), token);
        policy.config().ifPresent(config -> inputs.addAll(config.files()));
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

    Path model(String name, List<String> languages) throws IOException {
        var unreadable = new java.util.ArrayList<String>();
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
                for (var language : languages) {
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
                var match = ModelSelection.locate(name, Path.of(root), token, unreadable);
                if (match != null) return match;
            }
        }
        if (!unreadable.isEmpty()) throw new DbException("Model " + name + " not found. Invalid UTF-8 in " + unreadable);
        return null;
    }

    List<Path> resolve(String value, DatasetIndex.Format format) throws IOException {
        return resolve(value, format, true);
    }

    List<Path> resolve(String value, DatasetIndex.Format format, boolean allowRemote) throws IOException {
        if (!allowRemote && value.contains("://")) throw new DbException("Configuration requires a local resource");
        if (!value.startsWith("ilidata:")) {
            var file = Path.of(value).toAbsolutePath().normalize();
            inputs.add(file);
            return List.of(file);
        }
        // Search lazily. A later repository may repeat an ID or be unreachable. Neither
        // should invalidate a unique, usable representation in an earlier repository.
        for (var root : roots) {
            if (!allowRemote && !root.getScheme().equals("file")) continue;
            var uri = root.resolve("ilidata.xml");
            var index = datasets.get(uri);
            if (index == null) {
                if ("file".equals(root.getScheme())) {
                    if (!Files.isRegularFile(Path.of(uri))) continue;
                    index = new DatasetIndex(List.of(Path.of(root)), Map.of(), token);
                } else if ("https".equals(root.getScheme())) {
                    index = new DatasetIndex(List.of(), Map.of(uri, local(uri)), token);
                } else throw new DbException("Remote ilidata requires HTTPS");
                datasets.put(uri, index);
                inputs.addAll(index.sources());
            }
            List<DatasetIndex.Resource> matches;
            try {
                matches = index.resources(value.substring(8), format);
            } catch (IllegalArgumentException e) {
                // DatasetIndex currently exposes no typed miss. A malformed or ambiguous
                // entry in the first matching catalogue must fail the whole job.
                if (("Unknown dataset " + value).equals(e.getMessage())) continue;
                throw e;
            }
            var files = new ArrayList<Path>();
            for (var resource : matches) {
                if (!allowRemote && !"file".equals(resource.uri().getScheme())) {
                    throw new DbException("Configuration requires a local dataset");
                }
                files.add(local(resource.uri()));
            }
            return List.copyOf(files);
        }
        throw new DbException("Unknown dataset " + value);
    }

    @Override public void close() throws IOException {
        try { outputs.close(); }
        finally { if (access != null) access.close(); }
        for (Path path : copies.values()) {
            Files.deleteIfExists(path);
            Files.deleteIfExists(path.getParent());
        }
    }
}
