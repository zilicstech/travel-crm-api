# Flight reissue (client 2026-12-15) - design

## Why

When an airline ticket is reissued (new travel date), the agency wants to find the ticket by its PNR, enter the new
travel date and the new purchase and selling price, and be done, from a Reissue button on the ticket, the way their
supplier's cart offers Cancel and Reissue on every ticket.

## Ruling

**Owner ruling 2026-12-15, option B: a reissue replaces the ticket's fare.** The ticket's purchase price and selling price
become the new totals typed in, and the old ones survive only in the booking's history. (Option A, a separate charge
line on top of the old fare, was not taken.)

## What it does

- **Reissue** button on each e-ticket card of an agency-logged flight booking (Confirmed or Completed). Next to it, a
  **Cancel** button opens the existing Cancel passengers window.
- **Reissue by PNR** on the Bookings list: type a PNR, the matching ticket opens in the same Reissue window (none found or
  more than one: says so and lists the matches to pick from).
- **The Reissue window** shows the ticket as it is (PNR, passengers, each flight with its date) and asks:
  - the new travel date of each flight (required; at least one must change), optionally new flight no. and times;
  - the new PNR (optional, blank keeps the old one);
  - the new purchase price (in the ticket's purchase currency) and new selling price (both required);
  - the supplier (defaults to the ticket's own);
  - a reason (optional).
  A summary shows old and new before Save.
- **On save** (`POST /api/bookings/{id}/documents/{docId}/reissue`, owner, agent and accountant as for voucher edits):
  the ticket is changed through the ordinary voucher edit (`BookingDocumentService.updateDocument`), so the supplier
  bill, the booking's cost, price and profit, the boarding-pass dates and the audit history all follow as they do for any
  voucher edit. The markup becomes a flat figure (selling - purchase). The booking's activity gets one line:
  "Reissued ticket ABC123: DEL → DXB 12 Jan → 20 Jan; purchase ₹10,000 → ₹12,500; selling ₹11,000 → ₹14,000 (reason)".

## Limits (from option B)

- Refused once the ticket is **invoiced** or on a **draft invoice** (409, "This ticket is invoiced - reissue it after
  Accounts raises a credit note"), and once its **supplier bill is approved** (the voucher edit's own rule). These are
  the existing voucher-edit rules; a reissue cannot change a fare the client or supplier has already been billed.
- Not on Voyra-booked tickets (Voyra manages them), not on a cancelled booking, and the whole ticket only (no
  per-passenger reissue).
- The new selling price may not be below the purchase price (the voucher edit already refuses a negative markup).

## Not in this

- Fetching fares or dates from the airline or Tripjack: everything is typed in.
- Reissuing an invoiced ticket (needs the credit-note step in Accounts first).
- A "reissued" badge or reissue count stored on the ticket: the activity line and history record it.

## Pieces

- Backend: `ReissueRequest` DTO, `TicketReissueService` (builds the edit like `PassengerCancellationService.lowered`,
  checks the limits, calls `updateDocument`, records `booking_activity` kind `TICKET_REISSUED`), endpoint on
  `BookingDocumentController`. No migration.
- Frontend: `ReissueTicketModal`, Reissue and Cancel buttons on the e-ticket card in `BookingDocuments`, Reissue by PNR on
  the Bookings list (existing search by PNR).
- Tests: service and controller tests (limits, edit built right, activity), component tests at 100 %, one e2e journey
  (log a flight, reissue it by PNR, check the new date and money, then invoice and see reissue refused).
