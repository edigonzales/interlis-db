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

    record InputFile(Path path, String argument, AttachmentArchive archive, boolean reference) {
        InputFile(Path path, String argument) { this(path, argument, null, false); }
    }

    static void importData(Database db, DbMapping mapping, String dataset, DatabaseCommand.Delivery data,
                           WriteMode mode, Set<TransferRule> rules, boolean explicitModels, java.io.PrintWriter diagnostics, ValidationPolicy policy, CancellationToken token)
            throws IOException, SQLException {
        token.throwIfCancellationRequested();
        boolean boundModels = rules.contains(TransferRule.BOUND_MODELS);
        var files = data.files();
        boolean rawScalarText = data.rawScalarText();
        var options = new ImportSession.Options(dataset, files.getLast().path().getFileName().toString(), mode,
                rawScalarText, files.size() > 1, data.selection(), data.importTid(), data.importBid(), boundModels,
                rules.contains(TransferRule.LEGACY_TIMESTAMP_CONVERSION));
        var rawSlots = rawScalarText ? DbScalarText.rawSlots(mapping) : Set.<SymbolRef>of();
        var siblings = boundModels && mapping.version() == guru.interlis.model.LanguageVersion.ILI23
                ? explicitModels ? Set.copyOf(ModelSelection.header(files, token).names())
                : StoredLayout.siblingModels(db, mapping.plan()) : Set.<String>of();
        try (var validation = new DbValidation(db, mapping, data.validate(), data.round(), data.selection().filtered(), token,
                rules, false, diagnostics, policy);
             var delivery = new ImportSession(db, mapping, options, token)) {
            // SQL resolves all selected files as one delivery. In the validation view
            // the same identities must be visible even for references into later files.
            var identities = validation.externalReferences()
                    ? InputIdentities.index(mapping, files, data.selection(), token, siblings, false) : null;
            var references = identities == null && data.validate() && mapping.version() == guru.interlis.model.LanguageVersion.ILI23
                    && files.stream().anyMatch(InputFile::reference)
                    ? InputIdentities.index(mapping, files, data.selection(), token, siblings, true) : null;
            for (var file : files) {
                token.throwIfCancellationRequested();
                try (var input = Files.newInputStream(file.path());
                     TransferReader reader = switch (mapping.version()) {
                         case ILI23 -> boundModels ? Xtf23Reader.forBoundIli2db(mapping.plan(), input, rawSlots,
                                 new guru.interlis.source.SourceId(file.path().toUri().toString()), siblings, mapping.translations()::bindToBasket)
                                 : Xtf23Reader.forIli2db(mapping.plan(), input, rawSlots);
                         case ILI24 -> boundModels ? Xtf24Reader.forBoundIli2db(mapping.plan(), input, rawSlots)
                                 : Xtf24Reader.forIli2db(mapping.plan(), input, rawSlots);
                     }) {
                    validation.read(reader, delivery.input(file.argument(), file.archive()), data.selection(), references,
                            identities == null ? java.util.Map.of() : identities.baskets(), files.size() > 1);
                    if (boundModels && reader instanceof Xtf23Reader xtf) {
                        reportModelVersions(xtf, mapping, diagnostics);
                    }
                }
            }
            token.throwIfCancellationRequested();
            delivery.finish();
            validation.finish();
        }
    }

    private static void reportModelVersions(Xtf23Reader reader, DbMapping mapping, java.io.PrintWriter diagnostics) {
        for (var wire : reader.headerModels()) {
            var bound = mapping.plan().models().stream()
                    .filter(model -> model.name().declared().toString().equals(wire.name())).findFirst().orElse(null);
            if (bound == null) continue;
            if (wire.version().filter(bound.modelVersion()::equals).isEmpty()) {
                diagnostics.println("Warning: XTF model " + wire.name() + " reports version "
                        + logVersion(wire.version().orElse("<missing>")) + ", bound to " + logVersion(bound.modelVersion()));
            }
        }
    }

    private static String logVersion(String value) {
        return value.substring(0, Math.min(value.length(), 128)).replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]", "?");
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
