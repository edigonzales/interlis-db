package guru.interlis.db;

import java.util.EnumSet;
import java.util.Set;

/** Independent transfer decisions while the old native syntax is still shipped. */
enum TransferRule {
    STORED_MAPPING, REQUIRE_TID_COLUMN, BOUND_MODELS, COMPLETE_HEADER, TRANSFER_DOMAINS,
    STORED_REFERENCES, BOUNDARY_CONTACTS, ARC_ROUNDING, EXTERNAL_MODEL_PATHS;

    static final Set<TransferRule> DEFAULT = Set.copyOf(EnumSet.allOf(TransferRule.class));
}
