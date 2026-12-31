package guru.interlis.db;

import guru.interlis.execution.CancellationToken;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.SQLException;
import java.util.*;

/** Files created exclusively by the current job. Remove these on failure, including a failed JDBC commit. */
final class JobOutputs implements AutoCloseable {
    private final List<Path> created = new ArrayList<>();
    private Path create;
    private Path drop;
    private AttachmentArchive archive;

    void scripts(Set<Path> protectedPaths, Map<String, String> options) throws IOException {
        scripts(protectedPaths, options.get("--createscript"), options.get("--dropscript"));
    }

    void scripts(Set<Path> protectedPaths, String createFile, String dropFile) throws IOException {
        create = destination(protectedPaths, createFile);
        drop = destination(protectedPaths, dropFile);
    }

    private static Path destination(Set<Path> protectedPaths, String argument) throws IOException {
        if (argument == null) return null;
        var path = Path.of(argument).toAbsolutePath().normalize();
        if (path.getFileName() == null) throw new DbException("Expected an SQL filename");
        var target = path.getParent().toRealPath().resolve(path.getFileName());
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(argument);
        for (var input : protectedPaths) {
            if (path.equals(input) || target.equals(input) || path.getFileName().equals(input.getFileName())
                    && Files.isDirectory(input.getParent()) && Files.isSameFile(target.getParent(), input.getParent())) {
                throw new DbException("SQL scripts require separate destinations");
            }
        }
        protectedPaths.add(target);
        return target;
    }

    boolean requested() { return create != null || drop != null; }

    void schema(Database db, SchemaPlan plan, boolean indexes, CancellationToken token) throws SQLException, IOException {
        if (!requested()) return;
        var scripts = SchemaScripts.render(db, plan, indexes, token);
        if (create != null) write(create, out -> out.write(scripts.create().getBytes(StandardCharsets.UTF_8)));
        if (drop != null) write(drop, out -> out.write(scripts.drop().getBytes(StandardCharsets.UTF_8)));
    }

    DbTransfer.InputFile unpack(Path zip, Path base, CancellationToken token) throws IOException {
        archive = new AttachmentArchive(base);
        return archive.extract(zip, token);
    }

    void attachments(CancellationToken token) throws IOException {
        if (archive != null) archive.publish(this, token);
    }

    void mkdirs(Path dir) throws IOException {
        if (Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return;
        if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(dir.toString());
        mkdirs(dir.getParent());
        mkdir(dir);
    }

    void mkdir(Path dir) throws IOException {
        Files.createDirectory(dir);
        created.add(dir);
    }

    interface Writer { void write(OutputStream stream) throws IOException; }

    void write(Path file, Writer writer) throws IOException {
        try (var out = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW)) {
            created.add(file);
            writer.write(out);
        }
    }

    void committed() {
        if (!created.isEmpty()) created.clear();
    }

    @Override public void close() throws IOException {
        IOException failure = null;
        try {
            if (archive != null) archive.close();
        } catch (IOException e) {
            failure = e;
        }
        for (var path : created.reversed()) {
            try { Files.deleteIfExists(path); }
            catch (IOException e) {
                if (failure == null) failure = e;
                else failure.addSuppressed(e);
            }
        }
        if (failure != null) throw failure;
    }
}
