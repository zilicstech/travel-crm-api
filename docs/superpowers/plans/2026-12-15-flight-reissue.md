# Flight Reissue Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Reissue an agency-logged flight e-ticket: new travel dates, optional new PNR, flights and times, and a new purchase and selling price that replace the old fare (owner ruling B).

**Architecture:** One backend endpoint builds an ordinary voucher edit from the ticket and the request and runs it through `BookingDocumentService.updateDocument`, so bills, money, boarding passes and audit follow as for any edit; it records one `booking_activity` line. The frontend adds a Reissue window opened from the ticket card or found by PNR on the Bookings list.

**Tech Stack:** Spring Boot 3.3 / Java 17 (JUnit 5, Mockito, JaCoCo 100 %), Next.js 15 / React 19 (vitest 100 %), Playwright.

**Spec:** `travel-crm-backend/docs/superpowers/specs/2026-12-15-flight-reissue-design.md`

## Global Constraints

- No migration. Endpoint `POST /api/bookings/{bookingId}/documents/{documentId}/reissue` on `BookingDocumentController` (owner, agent, accountant; already classified CRM_CORE).
- Refusals: not an agency-logged FLIGHT booking that is CONFIRMED or COMPLETED, 409 `NOT_REISSUABLE`; voucher invoiced or on a draft invoice, 409 `ALREADY_INVOICED` "This ticket is invoiced - reissue it after Accounts raises a credit note"; not an E_TICKET, 400; route changed, 400 "A reissue keeps the route - change the dates, flights and times only"; no date changed, 400 "Change at least one travel date"; selling below purchase, 400 "The selling price can't be below the purchase price"; approved supplier bill: the voucher edit's own refusal.
- Activity kind `TICKET_REISSUED`, text: `Reissued ticket <PNR>: <FROM> → <TO> <d MMM> → <d MMM>[, ...][; PNR <old> → <new>]; purchase ₹a → ₹b; selling ₹c → ₹d[ (<reason>)]`.

## Review Focus

- Foreign-currency ticket: the purchase typed is in the ticket's currency and stays so (purchasePrice + rate, never converted twice).
- Cancelled travellers on the ticket keep their `cancelled` mark after the edit.
- A PNR search that finds several tickets or none says so instead of opening the wrong one.
- Blank new PNR or supplier keeps the old one.
- Times and flight numbers left blank stay blank (not copied from a different leg).

---

### Task 1: Backend reissue

**Files:**
- Create: `src/main/java/com/voyra/crm/dto/TicketReissueRequest.java` (`legs` List<VoucherLeg> @NotEmpty, `referenceNumber` ≤50, `purchasePrice` @NotNull ≥0, `sellingPrice` @NotNull ≥0, `vendorId`, `reason` ≤300)
- Create: `src/main/java/com/voyra/crm/service/TicketReissueService.java` — `BookingDocumentResponse reissue(String bookingId, String documentId, TicketReissueRequest request)`
- Modify: `PassengerCancellationService.lowered` becomes package-visible static `editAt(BookingDocument, BigDecimal netCost, BigDecimal price)` and keeps travellers' `cancelled` marks via the existing flow
- Modify: `BookingDocumentController` adds the endpoint
- Test: `TicketReissueServiceTest`, `BookingDocumentControllerTest` (endpoint and roles)

- [ ] Write the service tests (each refusal above; edit built with new legs, PNR, vendor, FLAT markup, foreign purchase kept in currency; activity text; cancelled marks kept), run, see them fail
- [ ] Implement, run `./mvnw -o verify` green (JaCoCo 100 %, audit COMPLIANT)

### Task 2: Frontend reissue window and buttons

**Files:**
- Create: `components/bookings/ReissueTicketModal.tsx` (props `{ booking: BookingResponse; doc: BookingDocument; onClose(): void; onDone(): void }`), test
- Modify: `lib/api/services/bookings.ts` `reissueTicket(bookingId, documentId, body): Promise<BookingDocumentResponse>`, `lib/api/types.ts` `TicketReissueRequest`
- Modify: `components/lead/BookingDocuments.tsx` — Reissue and Cancel buttons on an E_TICKET card when the booking is an agency-logged FLIGHT, CONFIRMED or COMPLETED, not read-only, voucher not invoiced, not on a draft, bill not approved; Cancel only when `splittableTickets` holds the ticket
- Modify: `components/bookings/BookingsList.tsx` — "Reissue by PNR" button and `ReissueByPnrModal` (search bookings by the PNR, keep E_TICKETs whose reference equals it ignoring case; one opens the window, several are listed to pick, none says "No ticket with that PNR")
- [ ] Tests first, then code; `vitest --coverage` 100 %, `tsc`, lint

### Task 3: e2e and docs

- [ ] `e2e/flight-reissue.spec.ts`: log a flight with an e-ticket, reissue it by PNR, check new date and money, draft an invoice, see Reissue refused
- [ ] Root `CLAUDE.md`, `travel-crm/CLAUDE.md`, `PROGRESS.md` sections
