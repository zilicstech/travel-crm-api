package com.voyra.crm.enums;

/** The kind of document a {@code supplier_ledger_entry.source_id} points at. */
public enum SupplierLedgerSourceType {
    SUPPLIER_INVOICE, SUPPLIER_PAYMENT, SUPPLIER_CREDIT_NOTE, OPENING_BALANCE,
    /** source_id is the journal line (a JV can name the same supplier on two lines). */
    JOURNAL
}
