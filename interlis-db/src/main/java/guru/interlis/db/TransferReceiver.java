package guru.interlis.db;

import guru.interlis.transfer.TransferEvent;

import java.sql.SQLException;

/** Synchronous sink for a single checked SDK transfer. The caller owns cancellation and resources. */
@FunctionalInterface
interface TransferReceiver {
    void accept(TransferEvent event) throws SQLException;
}
