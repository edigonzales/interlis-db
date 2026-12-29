package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TransferEvent;

import java.util.List;
import java.util.Map;

/** Geometry columns active in one basket and CRS. */
record GeometrySelection(List<TransferEvent.DomainBinding> domains, Map<SymbolRef, Integer> epsgCodes) {
    static final GeometrySelection ALL = new GeometrySelection(List.of(), Map.of());

    boolean active(Column column) {
        return (domains.isEmpty() || DbDomains.active(column, domains))
                && epsgCodes.getOrDefault(column.slot().symbol(), column.epsgCode()) == column.epsgCode();
    }
}
