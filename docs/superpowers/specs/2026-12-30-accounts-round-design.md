# Accounts round (client request, 2026-12-30)

Six points from the client. The owner's rulings (2026-12-30) are marked **Ruling**.

## 1. Client ledger in Excel

**Today:** `GET /api/accounts/ledger/clients/{id}/export/statement.xlsx` (and `.pdf`) exists, and Accounts › Ledger
shows PDF and Excel buttons, but only once one party is picked. Only the owner and accountant can open it.

**Change (frontend only):**
- The client page (`ClientDetail`) gets a "Ledger" block for the owner and accountant: PDF and Excel buttons, which
  call the same `ledgerApi.exportStatement` for the whole history.
- On Accounts › Ledger, the buttons always show. With no party picked they are disabled, with the hint "Pick a
  client or supplier".
- Agents get nothing: the ledger shows the client's whole money history.

## 2. Issued invoice in another currency; agents download invoices

**Today:** the invoice currency is set on the draft and frozen at issue. `GET /api/accounts/invoices/{id}/pdf`
already lets an agent read the invoices of their own bookings (`findAccessibleInvoice`), but agents have no screen
for invoices.

**Ruling:** the rate is typed at download, pre-filled from the booking's selling currency and rate when it has one.

**Change:**
- `GET /api/accounts/invoices/{id}/pdf?currency=USD&rate=85` (both or neither):
  - The currency must be a known ISO code and not the invoice's own currency. The rate must be > 0 with at most
    6 decimals. Anything else is a 400.
  - Every printed amount (lines, taxes, totals, words) is converted from the invoice's base (`*Inr`) figures at the
    typed rate (base / rate, 2 decimals).
  - A band reads "Reference copy: amounts in USD at 1 USD = ₹85.00. Tax invoice issued in INR."
  - Nothing is saved; the issued invoice and the books don't change.
  - Allowed on issued, part-paid, paid and proforma invoices. Drafts keep their own currency picker. A cancelled
    invoice is refused (409 `INVOICE_CANCELLED`).
- The renderers get one extra input, a `PrintCurrency(code, rate)`, and only use it to convert and to print the band.
- **Frontend:**
  - `InvoiceDetail` (accountant) gets "Download in another currency" on a non-draft invoice: a modal with a currency
    picker and a rate, then Download.
  - The booking page (`BookingManage`) gets an **Invoices** card for every role that can open the booking, except
    view-only. It lists that booking's issued invoices (number, date, total, status), each with Download PDF and
    Download in another currency.
  - It needs `GET /api/bookings/{id}/invoices`: issued, non-cancelled invoices that cover the booking, using the
    booking's own access check. The agent sees only bookings they can access, and the PDF keeps the agent rule above.

## 3 and 4. All accounts in journals; journal narration reaches the client's or supplier's account

**Today:** a manual journal refuses the five control accounts (Rule 1.3.3), and the journal form hides them:
- 1200 Accounts Receivable and 2110 Client Advances Held, 2120 Unearned Tour Revenue (clients);
- 2200 Accounts Payable and 1300 Supplier Advances (suppliers).

Clients and suppliers have their own ledgers (`customer_ledger_entry`, `supplier_ledger_entry`), which only invoices,
receipts, credit notes, opening balances and supplier documents write to. So a journal can never reach a client's or
supplier's account, and its narration never shows there.

**Reading of point 3:** a journal posted to a client or supplier must show in that party's ledger with the journal's
narration, as a JV does in Tally.

**Change:**
- The form lists every active account. Picking a control account shows a client picker (`control_of` is a CLIENT_*
  kind) or a supplier picker (ACCOUNTS_PAYABLE, SUPPLIER_ADVANCES), and that party is required.
- `JournalService.postManual` accepts a control account only with a matching `partyType` (CLIENT or SUPPLIER) and a
  `partyId` that exists. Otherwise it is a 400: "Pick the client for Accounts Receivable", "Pick the supplier for
  Accounts Payable". A non-control line with a party is refused, as today.
- For each control line, in the same transaction, one party ledger row is written:
  - entry type `JOURNAL`, source type `JOURNAL`;
  - source id = the journal id, document number = the journal number;
  - the same debit and credit, currency and rate;
  - narration = the line's narration if given, else the journal's.
  - New enum values: `LedgerEntryType.JOURNAL`, `LedgerSourceType.JOURNAL`, `SupplierLedgerEntryType.JOURNAL`,
    `SupplierLedgerSourceType.JOURNAL`. The columns are varchar with no CHECK, so no migration is needed.
- Reversing such a journal writes the swapped party rows (`REVERSAL`) as the other documents do.
- The control-account reconciliation (GL control vs sum of party rows) stays equal, because both sides are written
  together.
- **Known effect (owner informed):** a journal moves the client's or supplier's balance, but not any single
  invoice's or bill's paid status. Receipts stay the way to settle a given invoice.
- **Blueprint:** Rule 1.3.3 is relaxed for manual journals that name a party. This is recorded as a deliberate
  deviation in `docs/REMEDIATION_PLAN.md` Appendix B.

## 5. Edit a journal, also from the trial balance

**Ruling:** edit in place (like Tally's Alter), keeping the old version in History.

**Change:**
- `PUT /api/accounts/journals/{id}` (owner, accountant) takes the same body as POST.
- It applies only to a MANUAL journal that is POSTED, not reversed, and not itself a reversal. Anything else is
  409 `JOURNAL_NOT_EDITABLE`: "Only a manual journal can be edited - change a system journal through its document".
- The whole posting is validated again with the same rules (balanced, no both-sided line, party rules above).
- The lines are replaced in one transaction: old journal lines and their party ledger rows are deleted, and new ones
  are written. The entry keeps its id and number; its date, narration and booking may change.
- History: `AuditService.recordUpdate(JOURNAL_ENTRY, ...)` with the old and new date, narration and a one-line summary
  per side ("Dr 5620 Bank Charges 500.00; Cr 1110 Bank Accounts 500.00"). `GET /api/audit-log/JOURNAL_ENTRY/{id}`
  is readable by the owner and the accountant.
- **Blueprint:** Rule 1.6.2 ("never edited") is relaxed for manual journals, by owner ruling; this is recorded in
  Appendix B. System journals stay immutable.
- **Frontend:**
  - `JournalEntryModal` gets Edit (owner, accountant, manual and posted only). It opens the journal form pre-filled,
    and saving calls PUT. It also gets a History link.
  - On the Journals page, the row action opens the same modal.
  - **Trial balance:** each account row links to its ledger page (`/accounts/chart-of-accounts/{code}`, with the same
    period). On that page a journal row opens `JournalEntryModal`, so Edit is two clicks from the trial balance.

## 6. Change the markup on the draft invoice

**Ruling:** edit the markup amount. The voucher and booking follow, and GST is recalculated.

**Today:** the line price comes from its voucher. A voucher on a draft invoice is locked, and the voucher edit
re-drafts the supplier bill, which is refused once the bill is approved.

**Change:**
- `PATCH /api/accounts/invoices/{id}/lines/{lineId}/markup {markup}` (owner, accountant):
  - The invoice must be a DRAFT and the line must come from a voucher.
  - The markup is in base, ≥ 0, with 2 decimals, typed as a flat amount.
  - The voucher's markup becomes FLAT at that amount, with selling price = cost + markup. Only the selling side moves:
    the booking's selling price and profit change, but the cost, the supplier bill and its approval don't.
  - The draft is then re-saved through its normal path, so lines, the currency conversion and GST are recalculated.
  - Refused:
    - a voucher already on an issued invoice;
    - a Voyra booking's own ticket (its markup is set from the Voyra card);
    - a price below what is already invoiced for the booking.
  - Audited on the booking ("Voucher PNR1: markup") through `auditVoucher`.
- **Frontend:** in `InvoiceDetail`, on a draft, each voucher line's "Markup ₹X" becomes an editable amount. It saves
  on Enter or blur and reloads the invoice. "Markup (GST on this)" in the totals then follows.

## Review findings folded in (adversarial review, 2026-12-30)

1. **Plan gate:** the ledger endpoints are ACCOUNTS_GST. The client page shows the Ledger block only when the plan has
   it (Lite owners don't get a 402 button).
2. **PDF conversion source:** invoice lines and taxes are stored in the invoice's own currency only. Printed amount =
   stored amount x invoice `fxRateToInr` / typed rate, rounded to 2 decimals per printed figure. Totals are the
   converted stored totals, not a re-sum, so a row may differ from the total by a paisa; the band says "converted
   for reference". The base currency is allowed as a target, with the rate fixed at 1, so a USD invoice can be printed
   in INR.
3. **Agent access to invoices:** `findAccessibleInvoice` checks `invoice.agentId`, which goes stale when a booking is
   reassigned. An agent may open an invoice when they can access any booking it covers (`accessibleToAgent`). A
   view-only agent still can't, since the Invoices card is not shown and the endpoint checks access, not view.
4. **Accountant reads journal History:** `AuditLogController` lets the accountant read BOOKING only. Add
   JOURNAL_ENTRY to that rule.
5. **Edit across financial years:** the journal number comes from its date's financial year. An edit may move the
   date only within the same financial year (400 "Move a journal within its financial year - reverse it and post a
   new one instead").
6. **Concurrent edit or reverse:** both take a row lock (`SELECT ... FOR UPDATE`) on the journal entry and re-check
   its status, so an edit after a reversal is refused (409 `JOURNAL_NOT_EDITABLE`).
7. **Edit of a reversed journal's partner:** the reversal journal (has `reversesEntryId`) is not editable, and neither
   is a journal marked REVERSED. Covered by the 409.
8. **Party ledger on edit:** party rows whose `source_type = JOURNAL` and `source_id = journal id` are deleted and
   rewritten in the same transaction. Their REVERSAL rows exist only after a reversal, and a reversed journal can't
   be edited, so nothing dangles.
9. **Party must be live:** the client or supplier on a JV line must exist and not be soft-deleted. The Walk-in client
   is allowed.
10. **Two client control accounts in one JV** (e.g. Dr Client Advances, Cr Accounts Receivable for the same client)
    write two party rows that net to zero. This is correct, and the client statement shows both with the narration.
11. **Markup on a foreign-currency voucher:** the markup is typed in base. The voucher's purchase currency and rate
    stay; only the selling price and markup (FLAT, base) change. The booking's display selling currency is left as is.
12. **Markup and client credit:** raising the price can push a B2B client over the credit limit. The check is the same
    as the voucher edit's (`ClientCreditService`), and a refusal is shown on the line.
13. **Markup on lines with a fare breakdown:** the accountant's fare breakdown (`charges`) stays. The markup is the
    price above the charges, so it is still shown as price minus charges.

## Order and checks

- **Order:** 1, then 2, then 3+4 together, then 5, then 6. Each step is its own commit, with the backend at 100 %
  coverage and the audit, and the frontend at 100 % coverage, tsc, lint and build.
- **E2e:** `e2e/accounts-round-30-dec.spec.ts` covers:
  - a client statement download from the client page;
  - an issued invoice in USD (agent from the booking page);
  - a JV to a client showing in their ledger with its narration;
  - editing that JV from the trial balance;
  - a markup change on a draft changing its GST.
- **Data:** Dummy QA only, with no Tripjack calls.
- **Docs:** root `CLAUDE.md`, `travel-crm/CLAUDE.md`, `PROGRESS.md`.

## Not in this round

- Editing system journals.
- Applying a journal to a specific invoice's paid status.
- Ledgers for agents.
- Saving the typed rate for an issued invoice.
