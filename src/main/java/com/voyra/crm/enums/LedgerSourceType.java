package com.voyra.crm.enums;

/** The kind of document a {@code customer_ledger_entry.source_id} points at. */
public enum LedgerSourceType {
    INVOICE, RECEIPT, CREDIT_NOTE, OPENING_BALANCE,
    /** source_id is the journal line (a JV can name the same client on two lines). */
    JOURNAL
}
