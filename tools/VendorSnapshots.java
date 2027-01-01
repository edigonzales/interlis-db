import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.*;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.*;

/** Publish evidence only after all Maven downloads match the tested ZIPs. Fetch never resolves latest. */
class VendorSnapshots {
    static final List<String> VENDORS = List.of("gpkg", "postgis", "duckdb", "filegdb");

    static String sha256(Path path) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        try (var stream = new java.security.DigestInputStream(Files.newInputStream(path), digest)) {
            stream.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    static InputStream open(URI uri) throws IOException {
        var connection = uri.toURL().openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(90000);
        return connection.getInputStream();
    }

    static String snapshot(URI directory) throws Exception {
        try (var stream = open(directory.resolve("maven-metadata.xml"))) {
            var factory = DocumentBuilderFactory.newDefaultInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var doc = factory.newDocumentBuilder().parse(stream);
            var nodes = XPathFactory.newInstance().newXPath().evaluateExpression(
                    "/metadata/versioning/snapshotVersions/snapshotVersion[classifier='bin' and extension='zip']/value",
                    doc, XPathNodes.class);
            if (nodes.size() != 1) throw new IOException("Expected one bin ZIP in " + directory);
            return nodes.get(0).getTextContent();
        }
    }

    static void verifyJar(Path path, String artifact, String version, String sha, String vendor) throws Exception {
        try (var zip = new ZipFile(path.toFile())) {
            var entry = zip.getEntry(artifact + "-" + version + "/lib/interlis-db-" + version + ".jar");
            if (entry == null) throw new IOException("Missing application JAR in " + path);
            var markers = new HashMap<>(Map.of("interlis-db.vendor", vendor, "interlis-db.revision", sha));
            try (var jar = new ZipInputStream(zip.getInputStream(entry))) {
                for (ZipEntry e; (e = jar.getNextEntry()) != null;) {
                    var expected = markers.remove(e.getName());
                    if (expected != null && !expected.equals(new String(jar.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)))
                        throw new IOException("Wrong " + e.getName() + " in " + path);
                }
            }
            if (!markers.isEmpty()) throw new IOException("Missing markers in " + path);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 5 || !Set.of("record", "fetch").contains(args[0])
                || !args[1].matches("[0-9]+") || !args[2].matches("[0-9a-f]{40}"))
            throw new IllegalArgumentException("record|fetch RUN_ID COMMIT ARCHIVES MANIFEST");
        boolean record = args[0].equals("record");
        Path archives = Files.createDirectories(Path.of(args[3]));
        Path manifest = Path.of(args[4]);
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("gradle.properties"))) { properties.load(reader); }
        String version = properties.getProperty("version");
        // Both commands run at the selected commit. Never follow an arbitrary URL from an artifact.
        String root = properties.getProperty("snapshotRepositoryUrl");
        URI repo = URI.create(root.endsWith("/") ? root : root + "/").resolve("guru/interlis/");
        var lines = record ? new ArrayList<String>() : Files.readAllLines(manifest);
        if (!record && lines.size() != VENDORS.size()) throw new IOException("Incomplete manifest");
        for (String vendor : VENDORS) {
            String artifact = "interlis-db-" + vendor;
            Path zip = archives.resolve(artifact + "-" + version + "-bin.zip");
            URI directory = repo.resolve(artifact + "/" + version + "/");
            String[] row = record ? null : lines.get(VENDORS.indexOf(vendor)).split("\t", -1);
            if (!record && row.length != 7) throw new IOException("Malformed manifest row");
            String stamp = record ? snapshot(directory) : row[4];
            if (!stamp.matches(Pattern.quote(version.replace("SNAPSHOT", "")) + "[0-9]{8}\\.[0-9]{6}-[0-9]+"))
                throw new IOException("Invalid Maven snapshot version");
            URI url = directory.resolve(artifact + "-" + stamp + "-bin.zip");
            String expected = record ? sha256(zip) : row[6];
            String line = String.join("\t", args[1], args[2], vendor, version, stamp, url.toString(), expected);
            if (!record && !line.equals(lines.get(VENDORS.indexOf(vendor)))) throw new IOException("Manifest mismatch");
            Path temp = Files.createTempFile(archives, vendor, ".part");
            try (var in = open(url)) {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
                if (!sha256(temp).equals(expected)) throw new IOException("Wrong SHA-256 for " + url);
                verifyJar(temp, artifact, version, args[2], vendor);
                if (record) lines.add(line);
                else if (!Files.exists(zip)) Files.move(temp, zip);
                else if (!sha256(zip).equals(expected)) throw new IOException("Conflicting archive " + zip);
                System.out.println("Verified " + url);
            } finally {
                Files.deleteIfExists(temp);
            }
        }
        if (record) Files.write(manifest, lines, StandardOpenOption.CREATE_NEW);
    }
}
