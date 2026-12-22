# Reissue: old version kept on the ticket, class-only and same-date reissues (2026-12-22)

## Why

The client's reissue feedback (22 Dec):

1. After a reissue the old ticket should still be visible, with the new one below it.
2. A ticket can be reissued without a date change, for example to change the class only (Economy to Business).
3. A reissue can be confirmed on the same date.

Today a reissue overwrites the e-ticket in place: the old dates, flights and fare survive only as one line of
booking activity. The server refuses a reissue unless a travel date moves (`TicketReissueService`, "Change at
least one travel date"), the form blocks the same, and the form has no class field, so the old class is kept.

## Goals

- The ticket card shows each earlier version (route and dates, class, flight no., PNR, supplier, fare, who
  reissued it and when, the reason), greyed and marked "Reissued on <date>", above the current ticket. Several
  reissues stack oldest first.
- A reissue may keep every date; it must change at least one thing: a date, a class, a flight no., a time,
  the PNR, the supplier (a different supplier id), the purchase price or the selling price (prices compared by
  value, so 5500 and 5500.00 are the same).
- The reissue form has a Class choice per flight (Economy, Premium Economy, Business, First).

## Non-goals

- No change to money or accounting: the reissue still replaces the ticket's fare through the ordinary voucher
  edit, so the supplier bill, booking money, boarding-pass dates and audit follow as today.
- No second voucher, no reversal of the old supplier bill (the owner chose option (a) over a real second ticket).
- No reissue of Voyra bookings, invoiced tickets or tickets on a draft invoice (unchanged).

## Approaches

- **(a) Old version kept on the ticket (chosen).** Store a snapshot of the ticket before each reissue and show it
  on the card. The money path is untouched, so the books cannot drift.
- (b) A real second ticket: keep the old voucher marked reissued and add a new one. Needs a new supplier bill
  and a reversal of the old one, and changes invoicing; more risk for the same look.

## Design

- **Data**: tenant `V19__ticket_reissue_history.sql` adds `booking_document.reissue_history jsonb` (nullable).
  Each reissue appends one entry: `reissuedAt`, `byId`, `byName`, `reason`, and the ticket as it was: `legs` (with
  cabin), `travellers`, `referenceNumber`, `vendorName`, `purchasePrice` + `purchaseCurrency` (as entered),
  `netCost` (base), `sellingPrice`. Appended under the booking row lock the reissue already takes (`lockForVoucher`),
  so two reissues at once cannot lose an entry. The column is nullable and unknown to an older server, which never
  writes it, so a rolling deploy keeps the history. Its own Java record (`TicketVersion`), so no Java type is mapped both as JSON and as an array.
- **Rule**: `TicketReissueService` drops "Change at least one travel date" and refuses with "Change something on
  the ticket - a date, class, flight, time, PNR, supplier or price" when nothing differs. The route rule, the
  invoice rules and the price rules stay.
- **Activity**: the `TICKET_REISSUED` line names what changed, class included ("Economy → Business"), says
  "same dates" when no date moved, and is cut to the 500 characters `booking_activity.text` holds.
- **Class values**: the Class select uses the cabin values the voucher form already stores, so history and card
  read the same.
- **Response**: `BookingDocumentResponse.reissueHistory` (oldest first). A view-only agent gets the history with
  the purchase price, its currency and the base cost removed, as for the ticket itself (`BookingViewOnly`).
- **Screens**: the e-ticket card lists the earlier versions above the current details, greyed, each "Reissued on
  22 Dec by Dana: DEL → BOM 19 Dec, Economy, PNR AB12, ₹5,500". The reissue modal (and Reissue by PNR, which opens
  it) gets a Class select per flight, and the "Change at least one travel date" block becomes the new rule.

## Left to the builder

- Exact card layout within the existing voucher card style (`UI_BLUEPRINT.md`).
- Old reissues done before V19 have no snapshot; their card shows only the current ticket (the activity line
  still records them).
- Only Reissue adds to the history: a plain Edit voucher still changes the ticket in place, as today.
