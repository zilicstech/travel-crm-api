# Client round 21 Dec 2026: six points

Approved by the owner on 2026-12-21 ("go ahead" to the design as presented): other agents' bookings are view only, with cost
and profit hidden.

## Goals and decisions

1. **Airline list.** The voucher's Airline is a searchable dropdown of known airlines plus the agency's own. A missing one is
   added in place ("Add X") by whoever is typing (owner, agent, accountant) and kept for the whole agency. Flight no. is typed.
2. **Hotel name list.** The same dropdown for Hotel name on the hotel voucher and Edit details, seeded once from the hotel names
   already on the agency's bookings and vouchers. New Booking still asks city and dates only.
3. **Every agent sees every booking and cancellation**, view only. Who may change a booking is unchanged
   (`BookingAccessChecker`). On a booking an agent may not change, cost, profit, markup, supplier charges, commission, payment
   details, uploaded files and money-bearing activity are removed by the server; the selling price shows. Dashboards, reminders
   and sidebar counts stay the agent's own.
4. **Visa-only agents** (manageable services exactly Visa) get a dashboard of visa counts, reminders, expiring visas,
   follow-ups and recent cases. Any other agent keeps today's.
5. **Selling currency.** The voucher form asks the currency the client is sold in and its rate (1 unit in base). It belongs to
   the booking, as Domestic / International does, because the booking goes on one invoice. The selling price is shown in it with
   the base under it; every stored amount, ledger and profit stays in base. A draft invoice starts in that currency and rate.
6. **Visa checklist for a client.** Download checklist takes an optional client and one of their travellers; the PDF names them.

## Backend

- Tenant `V18__client_round_21_dec.sql`: `booking.selling_rate numeric(18,6)`; hotel names seeded into `agency_setting`
  (kind `HOTEL`), one per name ignoring case.
- `AgencySettingKind.AIRLINE`, `HOTEL` ("saved names"). `GET` and `POST /api/agency/settings` open to the accountant; an
  agent or accountant may read any kind as before (accountant: saved names only) and add only saved names, else 403. Adding a
  name already there returns it (reactivated if switched off) instead of failing.
- `GET /api/bookings?page=&everyone=true` and `GET /api/cancellations?everyone=true`: for an agent, no narrowing; without the
  flag every list is as today, so counts, dashboards and old clients do not change.
- `BookingService.findReadableBooking` (any agency user) replaces `findAccessibleBooking` in exactly three reads: the booking,
  its boarding passes, its cancellation detail. Every write and every other read keeps `findAccessibleBooking`, so a missed
  call site refuses rather than leaks. Redaction is one class, `BookingViewOnly`; responses say `viewOnly: true`.
- Selling currency: `BookingDocumentCreateRequest.sellingCurrency` / `sellingRate`; null leaves the booking's, the base currency
  clears it, another needs a rate above 0. Refused once the booking is on a draft or issued invoice (as the trip type is). Issue
  details changing the currency drops a rate that belonged to the old one. `BookingResponse.sellingRate`.
- `InvoiceDocumentService.createDrafts` starts in the bookings' selling currency and rate when all of them share both; else base.
- `GET /api/visa-fields/checklist?clientId=&memberId=`: 404 for an unknown client, 400 for a traveller of another client.

## Not in this round

Editing other agents' bookings; hiding menus from visa agents; receipts or ledgers in the selling currency; airline codes;
hotels per city.

## Risks

- A cost leaking to a view-only agent: pinned by a test that serialises the redacted booking, cancellation row and detail and
  asserts no money key but the selling price and what the client paid.
- Rolling deploy: backend first; the new flags and fields are ignored or absent on the other side.

## Review (2026-12-22), folded in

- `createDrafts` builds its lines and pass-through in base: they are converted to the invoice currency before the draft is made.
- The client page works its totals from the shared booking store: it leaves view-only bookings out.
- Activity kinds `TICKET_REISSUED` and `PASSENGERS_CANCELLED` and Voyra request figures carry money: hidden when view only.
- Uploaded voucher files may show the cost: `hasFile` reads false and the download stays refused.
- Hotel seeding skips blank names, names over 150 characters and ones already saved; a name added twice returns the saved one.
- The voucher form says the selling currency is for the whole booking.
- An agent's `everyone` list can't be sorted by purchase price (400): the order would give away the hidden costs.

## Changes after the pre-merge check (2026-12-22)

- A view-only **cancelled** booking, and every view-only row on Cancellations, shows no amount but the selling price: what was
  invoiced, received or refunded works out to the hidden charges. Its status (refund pending, processed) still shows.
- With `everyone=true` an agent can't filter by purchase currency or pending money, as he can't sort by purchase price (400).
- The selling currency can't be changed from Issue details once the booking is on a draft or issued invoice.
- A selling rate is below 100,000 with at most 6 decimals, so it is never stored as 0.
- Saved names keep single spaces inside, and adding takes a lock per list, so the same name is one row.
