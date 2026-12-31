package guru.interlis.db;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import javax.xml.stream.*;

/** Terminal, text and IliVErrors 2016-06-10 output for the compatibility starters. */
final class JobLog implements AutoCloseable {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSX", Locale.ROOT)
            .withZone(ZoneOffset.UTC);
    private final PrintWriter err;
    private final PrintWriter text;
    private final PrintWriter transfer;
    private final boolean timed;
    private XMLStreamWriter xml;
    private int number;

    JobLog(PrintWriter err, CommandLineParser.Parsed args) throws IOException {
        this(err, args.enabled("log-time"), args.get("log"), args.get("xtflog"));
    }

    JobLog(PrintWriter err, Map<String, String> options, Set<Path> inputs) throws IOException {
        this(err, Boolean.parseBoolean(options.get("--logtime")), options.get("--log"), options.get("--xtflog"));
    }

    static void protect(Map<String, String> options, Set<Path> inputs) throws IOException {
        var protectedFiles = new HashSet<>(inputs);
        for (String key : List.of("--log", "--xtflog")) {
            if (!options.containsKey(key)) continue;
            var output = Path.of(options.get(key)).toAbsolutePath().normalize();
            for (var other : protectedFiles) {
                if (output.equals(other) || Files.exists(output) && Files.exists(other) && Files.isSameFile(output, other)
                        || !Files.exists(output) && !Files.exists(other) && output.getFileName().equals(other.getFileName())
                        && Files.isSameFile(output.getParent(), other.getParent())) {
                    throw new DbException("Log must be separate from database, data, configuration and other logs");
                }
            }
            protectedFiles.add(output);
        }
    }

    private JobLog(PrintWriter err, boolean timed, String plainPath, String xmlPath) throws IOException {
        this.err = err;
        this.timed = timed;
        // Neither existing file may be truncated if opening the other one fails.
        var plain = open(plainPath);
        FileChannel structured = null;
        try {
            structured = open(xmlPath);
            text = writer(plain);
            transfer = writer(structured);
        } catch (IOException failure) {
            if (plain != null) plain.close();
            if (structured != null) structured.close();
            throw failure;
        }
        if (transfer != null) {
            try {
                xml = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(transfer);
                xml.writeStartDocument("UTF-8", "1.0");
                xml.writeStartElement("TRANSFER");
                xml.writeDefaultNamespace("http://www.interlis.ch/INTERLIS2.3");
                xml.writeStartElement("HEADERSECTION");
                xml.writeAttribute("SENDER", "interlis-db");
                xml.writeAttribute("VERSION", "2.3");
                xml.writeStartElement("MODELS");
                xml.writeEmptyElement("MODEL");
                xml.writeAttribute("NAME", "IliVErrors");
                xml.writeAttribute("VERSION", "2016-06-10");
                xml.writeAttribute("URI", "mailto:ceis@localhost");
                xml.writeEndElement();
                xml.writeEndElement();
                xml.writeStartElement("DATASECTION");
                xml.writeStartElement("IliVErrors.ErrorLog");
                xml.writeAttribute("BID", "b1");
            } catch (XMLStreamException failure) {
                transfer.close();
                if (text != null) text.close();
                throw new IOException("Cannot create XTF log", failure);
            }
        }
    }

    private static FileChannel open(String file) throws IOException {
        return file == null ? null : FileChannel.open(Path.of(file),
                StandardOpenOption.WRITE, StandardOpenOption.CREATE, LinkOption.NOFOLLOW_LINKS);
    }

    private static PrintWriter writer(FileChannel file) throws IOException {
        return file == null ? null : new PrintWriter(Channels.newWriter(file.truncate(0), StandardCharsets.UTF_8));
    }

    void line(String line) throws IOException {
        err.println(line);
        if (text != null) text.println((timed ? TIME.format(Instant.now()) + ": " : "") + line);
        if (xml == null) return;
        var type = line.startsWith("Warning: ") ? "Warning" : line.startsWith("Error: ") || line.startsWith("...") ? "Error" : "Info";
        try {
            xml.writeStartElement("IliVErrors.ErrorLog.Error");
            xml.writeAttribute("TID", "o" + ++number);
            xml.writeStartElement("Message");
            var message = line.replaceFirst("^(Info|Warning|Error): ", "")
                    .replaceAll("[^\\x20-\\x{D7FF}\\x{E000}-\\x{FFFD}\\x{10000}-\\x{10FFFF}]", "?");
            if (message.isBlank()) message = type;
            int limit = Math.min(message.length(), 255);
            if (Character.isHighSurrogate(message.charAt(limit - 1))) limit--;
            xml.writeCharacters(message.substring(0, limit));
            xml.writeEndElement();
            xml.writeStartElement("Type");
            xml.writeCharacters(type);
            xml.writeEndElement();
            if (limit < message.length()) {
                xml.writeStartElement("TechDetails");
                xml.writeCharacters(message);
                xml.writeEndElement();
            }
            xml.writeEndElement();
        } catch (XMLStreamException failure) {
            throw new IOException("Cannot write XTF log", failure);
        }
    }

    @Override public void close() throws IOException {
        try {
            if (xml != null) {
                xml.writeEndDocument();
                xml.close();
            }
        } catch (XMLStreamException failure) {
            throw new IOException("Cannot finish XTF log", failure);
        } finally {
            if (text != null) text.close();
            if (transfer != null) transfer.close();
        }
        if (err.checkError() || text != null && text.checkError() || transfer != null && transfer.checkError()) throw new IOException("Failed to write log");
    }
}
