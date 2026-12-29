package guru.interlis.db;

import guru.interlis.db.ImportSession.WriteMode;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferReader;
import guru.interlis.transfer.TransferWriter;
import guru.interlis.xtf23.Xtf23Exception;
import guru.interlis.xtf23.Xtf23Reader;
import guru.interlis.xtf24.Xtf24Exception;
import guru.interlis.xtf24.Xtf24Reader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Set;

/** XTF adapters for the database event source and import receiver. */
final class DbTransfer {
    private DbTransfer() { }

    record InputFile(Path path, String argument) { }

    static void importData(Database db, DbMapping mapping, String dataset, DatabaseCommand.Delivery data,
                           WriteMode mode, CancellationToken token)
            throws IOException, SQLException {
        token.throwIfCancellationRequested();
        var files = data.files();
        boolean rawScalarText = data.rawScalarText();
        var options = new ImportSession.Options(dataset, files.getLast().path().getFileName().toString(), mode,
                rawScalarText, files.size() > 1, data.selection(), data.importTid(), data.importBid());
        var rawSlots = rawScalarText ? DbScalarText.rawSlots(mapping) : Set.<SymbolRef>of();
        try (var validation = new DbValidation(mapping, data.validate(), data.round(), data.selection().filtered(), token);
             var delivery = new ImportSession(db, mapping, options, token)) {
            for (var file : files) {
                token.throwIfCancellationRequested();
                try (var input = Files.newInputStream(file.path());
                     TransferReader reader = switch (mapping.version()) {
                         case ILI23 -> Xtf23Reader.forIli2db(mapping.plan(), input, rawSlots);
                         case ILI24 -> Xtf24Reader.forIli2db(mapping.plan(), input, rawSlots);
                     }) {
                    validation.read(reader, delivery.input(file.argument()), data.selection());
                }
            }
            token.throwIfCancellationRequested();
            delivery.finish();
            validation.finish();
        }
    }

    /** Keep XTF diagnostics at the writer boundary, including objects without a wire TID. */
    static TransferReceiver output(TransferWriter writer, CancellationToken token) {
        return event -> {
            try {
                writer.write(event, token);
            } catch (Xtf23Exception | Xtf24Exception failure) {
                if (event instanceof TransferEvent.ObjectEvent) throw new DbException(failure.getMessage(), failure);
                throw failure;
            }
        };
    }
}
