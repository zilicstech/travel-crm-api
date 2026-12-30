# Accounts round Implementation Plan

> For agentic workers: executed inline (Native), task by task.

**Goal:** Ship the six client points of 2026-12-30: client ledger downloads, issued invoices in another currency for
accountants and agents, journals on client and supplier accounts with their narration in the party ledger, editable
manual journals (also from the trial balance), and an editable markup on draft invoices.

**Architecture:** This extends the existing services (`CustomerLedgerService`, `InvoiceDocumentService` and its PDF
renderers, `JournalService`, `BookingDocumentService`) and screens (`ClientDetail`, `InvoiceDetail`, `BookingManage`,
the journals page, `JournalEntryView`, reports › Trial Balance). There are no new tables. The new party-ledger enum
values go into varchar columns.

**Tech Stack:** Spring Boot 3.3 / Java 17 / JPA / OpenPDF; Next.js 15 / React 19 / vitest / Playwright.

**Spec:** `travel-crm-backend/docs/superpowers/specs/2026-12-30-accounts-round-design.md`

## Global Constraints

- Backend `./mvnw -o clean verify`: JaCoCo 100 % lines, branches and methods, plus `blueprint-audit.sh` COMPLIANT.
- Frontend `npm run test:coverage`: 100 %, plus `tsc`, `eslint` and `npm run build`.
- UI follows `travel-crm/UI_BLUEPRINT.md` (components/ui primitives).
- Money is exact (scale 2). Amounts in base are the `*Inr` figures. Never round to the rupee.
- Local data is Dummy QA only, with no Tripjack calls. Commit locally; push only when the user asks.

## Review Focus

- A Lite owner on the client page must not see ledger buttons that answer 402. Test in Task 1.
- A USD invoice printed in INR (base as target, rate 1), and an invoice already in base printed in USD. Test in Task 2.
- An agent whose booking was reassigned to them opens its invoice PDF. Test in Task 2.
- A journal edit that moves the date into another financial year is refused, and an edit racing a reverse is refused.
  Test in Task 4.
- A markup raise over a B2B client's credit limit is refused on the line. Test in Task 5.

---

### Task 1: Client ledger downloads (design point 1)

**Files:** `travel-crm/components/clients/ClientDetail.tsx` (+ test), `travel-crm/app/accounts/ledger/page.tsx` (+ test).

- [ ] **ClientDetail:** add a "Ledger" block with PDF and Excel buttons. It shows only for an owner or accountant whose
  entitlements include ACCOUNTS_GST (`useEntitlements`). The buttons call `ledgerApi.exportStatement(client.id, f,
  { partyName: client.name })`, and an error shows inline.
- [ ] **Ledger page:** the buttons always render, disabled with the title "Pick a client or supplier" when
  `!single`.
- [ ] **Tests:** the buttons show for an owner on Suite and are hidden for an agent and on Lite; disabled with no
  party. Commit.

### Task 2: Invoice in another currency; agents' Invoices card (design point 2)

**Files:**
- `InvoiceDocumentController.pdf` takes `currency` and `rate`.
- `InvoiceDocumentService.getPdf(id, PrintCurrency)`.
- New record `util/PrintCurrency(String code, BigDecimal rate)` with `convert(BigDecimal invoiceAmount, BigDecimal
  invoiceFx)`.
- `InvoicePdfRenderer` / `AirInvoicePdfRenderer` take a nullable `PrintCurrency`.
- `findAccessibleInvoice` agent rule.
- `BookingController` `GET /api/bookings/{id}/invoices` returning `List<BookingInvoiceRow(id, invoiceNumber,
  invoiceDate, grandTotal, currencyCode, status)>`.
- Frontend: `lib/api/services/invoiceDocuments.viewInvoicePdf(id, print?)`, `components/accounts/InvoiceCurrencyModal.tsx`
  (new), `InvoiceDetail`, a new `components/bookings/BookingInvoicesCard.tsx` in `BookingManage`.

- [ ] **Backend tests:**
  - conversion maths: invoice in INR to USD at 85, invoice in USD (fx 85) to INR at rate 1, and to AED at 23.1;
  - 400 on only one of currency and rate, an unknown code, a rate ≤ 0 or more than 6 decimals, or the same currency
    as the invoice;
  - 409 `INVOICE_CANCELLED`;
  - the draft refused (400 "A draft prints in its own currency - change it on the draft");
  - the band text in the PDF text: "Reference copy: amounts in USD at 1 USD = ₹85.00. Tax invoice issued in INR.";
  - agent access through `bookingService.accessibleToAgent` for any covered booking (reassigned booking passes,
    unrelated booking 403);
  - bookings invoices endpoint: issued, non-cancelled only, with the booking access check.
- [ ] **Implement:** everything printed goes through `PrintCurrency` when present; otherwise the output is
  byte-for-byte as today.
- [ ] **Frontend:**
  - The modal has a currency select (`CurrencySelect`) and a rate, pre-filled from the booking's `sellingCurrency` /
    `sellingRate`. The rate input hides and is fixed at 1 when base is picked.
  - `InvoiceDetail` shows the action when the invoice is not a draft.
  - The card lists the booking's invoices with Download PDF and Download in another currency. It is hidden for
    `viewOnly`.
  - Tests. Commit.

### Task 3: Journals on control accounts, party ledger rows with narration (design points 3+4)

**Files:**
- `JournalService.postManual` / `post` control rule.
- New `JournalPartyLedgerWriter`, a small `@Component` used by post, reverse and edit:
  - `write(JournalEntry, List<JournalLine>)`;
  - `reverse(JournalEntry original, JournalEntry reversal)`;
  - `delete(String journalId)`.
- Enums `LedgerEntryType.JOURNAL`, `LedgerSourceType.JOURNAL`, `SupplierLedgerEntryType.JOURNAL`,
  `SupplierLedgerSourceType.JOURNAL`.
- Repositories: `deleteBySourceTypeAndSourceId`.
- Frontend: `app/accounts/journals/page.tsx` form shows all active accounts, with a party picker (`ClientPicker` /
  `VendorPicker`) on control lines; `docs/REMEDIATION_PLAN.md` Appendix B entry.

- [ ] **Tests:**
  - AR line without a party: 400 "Pick the client for Accounts Receivable"; AP without: "Pick the supplier for
    Accounts Payable";
  - a supplier on AR is refused, an unknown or deleted party is refused, and a party on a non-control line is refused;
  - AR Dr client 1,000 / Bank Cr writes one customer row (JOURNAL, journal number, narration = line narration, else
    the journal's);
  - Supplier Advances writes a supplier row;
  - reverse writes swapped REVERSAL party rows;
  - Client Advances + AR for the same client writes two rows netting zero.
- [ ] **Implement, then the frontend:** the account select lists every active account (grouped by type). A control
  account adds a party picker and the request sends `partyType` / `partyId`. Tests. Commit.

### Task 4: Edit a manual journal; trial balance drill-down (design point 5)

**Files:**
- `JournalController` `PUT /{id}` and `JournalService.editManual(String id, JournalPostRequest)`.
- `JournalEntryRepository.findByIdForUpdate` (PESSIMISTIC_WRITE), also used by `reverseManual`.
- `AuditLogController` accountant rule adds JOURNAL_ENTRY.
- Frontend: `JournalEntryView` (Edit, History), journals page form reuse (prefill and PUT), reports Trial Balance rows
  link to `/accounts/chart-of-accounts/{code}?from&to`, and the account ledger page opens `JournalEntryModal` on a
  journal row.

- [ ] **Tests:**
  - an edit replaces the lines and party rows, keeps the id and number, and audits date, narration and line summary
    "Dr 5620 Bank Charges 500.00; Cr 1110 Bank Accounts 500.00";
  - 409 `JOURNAL_NOT_EDITABLE` for a system journal, a reversed journal or a reversal entry;
  - 400 on another financial year;
  - an unbalanced edit is refused and leaves the original untouched;
  - the accountant may read JOURNAL_ENTRY audit.
- [ ] **Implement:** delete the old lines and party rows, then insert the new ones using the post path's validation
  (extract `buildLines(posting)` shared by post and edit). Frontend and tests. Commit.

### Task 5: Editable markup on a draft invoice line (design point 6)

**Files:**
- `InvoiceDocumentController` `PATCH /{id}/lines/{lineId}/markup` with `InvoiceLineMarkupRequest(BigDecimal markup)`.
- `InvoiceDocumentService.setLineMarkup`.
- `BookingDocumentService.setMarkup(bookingId, docId, BigDecimal markup)`: selling-only, no bill change, audit
  "Voucher X: markup", credit check, invoiced-price check.
- Frontend: `InvoiceDetail` line markup input and `lib/api/services/invoiceDocuments.setLineMarkup`.

- [ ] **Tests:**
  - markup 500 on a 10,000 cost voucher gives selling 10,500, the booking price and profit up, the supplier bill
    untouched (also when it is approved), and the draft's taxable and GST recalculated;
  - refused on:
    - a non-draft;
    - a line without a voucher;
    - a negative markup or more than 2 decimals;
    - a Voyra ticket (409 `MANAGED_FROM_PLATFORM`);
    - a price below what is invoiced;
    - over the client's credit limit.
- [ ] **Implement and frontend:** Enter or blur saves, Esc restores, and an error shows on the line. Tests. Commit.

### Final

- [ ] Full backend verify and frontend coverage, tsc, lint and build.
- [ ] New `e2e/accounts-round-30-dec.spec.ts`.
- [ ] Restart the local servers and run a Chrome pass of the five journeys as owner, accountant and agent.
- [ ] Docs: `CLAUDE.md`, `travel-crm/CLAUDE.md`, `PROGRESS.md`.
- [ ] Pre-merge `regression-tester`.
- [ ] Report, and ask before pushing.
