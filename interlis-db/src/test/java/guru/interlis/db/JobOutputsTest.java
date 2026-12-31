package guru.interlis.db;

import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class JobOutputsTest {
    @TempDir Path work;

    @Test void noBasketKeyRequiredWithoutAttachments() throws Exception {
        var zip = work.resolve("delivery.zip");
        try (var out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("data.xtf"));
        }
        try (var outputs = new JobOutputs()) {
            outputs.unpack(zip, null, CancellationToken.none());
            outputs.attachments(CancellationToken.none());
        }
        try (var outputs = new JobOutputs()) {
            outputs.unpack(archive("a"), work.resolve("store"), CancellationToken.none());
            assertThrows(DbException.class, () -> outputs.attachments(CancellationToken.none()));
        }
    }

    @Test void invalidPathsAndMultipleTransfersNeverReachTheOutputDirectory() throws Exception {
        for (String path : List.of("../file", "a/../../file", "/file", "C:/file", "a\\b", "a//file", "other.XTF")) {
            var zip = archive(path);
            try (var outputs = new JobOutputs()) {
                assertThrows(DbException.class, () -> outputs.unpack(zip, work.resolve("store"), CancellationToken.none()));
            }
        }
        assertFalse(Files.exists(work.resolve("store")));
    }

    @Test void collisionAndFailedCommitPreserveExistingFiles() throws Exception {
        var base = Files.createDirectory(work.resolve("store"));
        var prior = Files.createDirectory(base.resolve("data.xtf-7"));
        var file = Files.writeString(prior.resolve("a"), "keep");
        try (var outputs = new JobOutputs()) {
            var input = outputs.unpack(archive("a"), base, CancellationToken.none());
            assertEquals("data.xtf-7", input.archive().key(7));
            assertEquals("data.xtf-7", input.archive().key(10));
            assertThrows(IOException.class, () -> outputs.attachments(CancellationToken.none()));
        }
        try (var outputs = new JobOutputs()) {
            outputs.unpack(archive("files/a"), base, CancellationToken.none()).archive().key(8);
            outputs.attachments(CancellationToken.none());
            assertTrue(Files.exists(base.resolve("data.xtf-8/files/a")));
            // The enclosing transaction failed. Close without committed().
        }
        assertFalse(Files.exists(base.resolve("data.xtf-8")));
        assertEquals("keep", Files.readString(file));
    }

    @Test void committedFilesSurviveCleanupAfterPublication() throws Exception {
        var base = work.resolve("store");
        try (var outputs = new JobOutputs()) {
            outputs.unpack(archive("a"), base, CancellationToken.none()).archive().key(7);
            outputs.attachments(CancellationToken.none());
            outputs.committed();
        }
        assertTrue(Files.exists(base.resolve("data.xtf-7/a")));
    }

    private Path archive(String entry) throws IOException {
        var file = work.resolve("delivery.zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("data.xtf"));
            zip.write(1);
            zip.putNextEntry(new ZipEntry(entry));
            zip.write(2);
        }
        return file;
    }
}
