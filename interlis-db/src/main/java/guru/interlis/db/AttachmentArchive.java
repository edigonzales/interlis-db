package guru.interlis.db;

import guru.interlis.execution.CancellationToken;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;
import java.util.zip.ZipFile;

/** One ZIP, one transfer, one attachment key shared by its selected baskets. */
final class AttachmentArchive implements AutoCloseable {
    private final Path work;
    private final Path base;
    private final List<Path> entries = new ArrayList<>();
    private Path transfer;
    private String key;

    AttachmentArchive(Path base) throws IOException {
        this.base = base == null ? null : base.toAbsolutePath().normalize();
        work = Files.createTempDirectory("interlis-zip-");
    }

    DbTransfer.InputFile extract(Path archive, CancellationToken token) throws IOException {
        try (var zip = new ZipFile(archive.toFile())) {
            if (zip.size() > 10000) throw new DbException.InvalidInput("Too many ZIP entries");
            long remaining = 2L << 30;
            var files = zip.entries();
            var buffer = new byte[65536];
            while (files.hasMoreElements()) {
                token.throwIfCancellationRequested();
                var entry = files.nextElement();
                var name = entry.getName();
                if (entry.isDirectory() && name.endsWith("/")) name = name.substring(0, name.length() - 1);
                if (name.contains("\\") || name.contains(":") || name.codePoints().anyMatch(Character::isISOControl)
                        || Arrays.stream(name.split("/", -1)).anyMatch(p -> p.isBlank() || p.equals(".") || p.equals(".."))) {
                    throw new DbException.InvalidInput("Unsafe ZIP path");
                }
                if (entry.isDirectory()) continue;
                if (base == null && !name.toLowerCase(Locale.ROOT).endsWith(".xtf")) {
                    throw new DbException("ZIP attachments require an attachment directory");
                }
                var target = work.resolve(name);
                Files.createDirectories(target.getParent());
                var checksum = new CRC32();
                try (var input = zip.getInputStream(entry);
                     var output = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
                    for (int n; (n = input.read(buffer)) >= 0; ) {
                        token.throwIfCancellationRequested();
                        if ((remaining -= n) < 0) throw new DbException.InvalidInput("ZIP exceeds unpacked size limit");
                        checksum.update(buffer, 0, n);
                        output.write(buffer, 0, n);
                    }
                }
                if (checksum.getValue() != entry.getCrc()) throw new DbException.InvalidInput("ZIP checksum mismatch");
                if (name.toLowerCase(Locale.ROOT).endsWith(".xtf")) {
                    if (transfer != null) throw new DbException.InvalidInput("Expected a single XTF in ZIP");
                    transfer = target;
                } else entries.add(target);
            }
        }
        if (transfer == null) throw new DbException.InvalidInput("Missing XTF in ZIP");
        return new DbTransfer.InputFile(transfer, transfer.getFileName().toString(), this, false);
    }

    String key(long basket) {
        if (key == null) {
            key = transfer.getFileName() + "-" + basket;
            if (key.length() > 200) throw new DbException("Attachment key exceeds 200 characters");
        }
        return key;
    }

    void publish(JobOutputs outputs, CancellationToken token) throws IOException {
        if (entries.isEmpty()) return;
        if (key == null) throw new DbException("No basket for attachments");
        outputs.mkdirs(base);
        Path target = base.resolve(key);
        outputs.mkdir(target);
        for (var file : entries) {
            token.throwIfCancellationRequested();
            var dest = target.resolve(work.relativize(file));
            outputs.mkdirs(dest.getParent());
            outputs.write(dest, out -> {
                try (var input = Files.newInputStream(file)) {
                    byte[] buffer = new byte[65536];
                    for (int n; (n = input.read(buffer)) >= 0; ) {
                        token.throwIfCancellationRequested();
                        out.write(buffer, 0, n);
                    }
                }
            });
        }
    }

    @Override public void close() throws IOException {
        try (var files = Files.walk(work)) {
            for (var path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }
}
