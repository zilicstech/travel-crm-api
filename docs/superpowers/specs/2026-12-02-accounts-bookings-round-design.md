# Accounts bookings round (client, 2026-12-02) - plan

Source: the client's WhatsApp notes (Hinglish) forwarded by the owner on 2026-12-02. Owner rulings of the same day are marked
**ruling**; the rest are my calls.

## What the client asked

| # | Client's words | What it means |
|---|---|---|
| 1 | "seat and booking karte time bank add karne ka option aye ki kaha se payment paid hua h" | On a voucher (a booking's ticket, a seat add-on), say how the supplier was paid |
| 2 | Column list for the bookings sheet (accounts) | The Accounts bookings list in his order, with a Bank / Card column |
| 3 | "Verified and non verified ka option alag chahiye" | Verified and unverified bookings apart |
| 4 | "Overall editing option for accountant, and logs: when edited and by whom" | Accountants edit bookings; a change log they can read |
| 5 | "If we scroll down the heading should not move from its place" | The table's header row stays pinned while scrolling |

## 1. Payment mode and UTR on a voucher (**ruling**: record only, both optional)

- Tenant `V13__voucher_payment.sql`: `booking_document.payment_mode` varchar(20) and `payment_ref` varchar(60), nullable.
- Modes: Bank transfer, Card, UPI, Cash (the existing `PaymentMode` values `BANK_TRANSFER`, `CARD`, `UPI`, `CASH`; any other
  value is refused with 400 "Pick bank transfer, card, UPI or cash"). The reference is labelled "UTR / reference", trimmed, blank = none.
- On every voucher type (e-ticket, hotel, ancillary seat / meal / baggage, insurance, other), in the voucher form under the
  price: "Paid to supplier by" (dropdown, empty allowed) and "UTR / reference". Shown on the voucher card.
- Nothing moves in the books: the supplier bill and its payments stay Accounts' work in Payables. Voyra's own vouchers carry none.

## 2. Accounts bookings list columns (**ruling**: his order, then Verified and Status)

On `/accounts/bookings` only (owner and agent lists keep theirs):
Booking no., Date, Sale type, Account name, Accountant remark, Pax name, Travel date, Class, Selling currency, Selling price,
Purchase currency, Purchase price, Remarks, **Bank / Card** (new), Paid / received, Issued by, Assign by, Vendor name, then
Verified and Status · next step. PNR / Ref and Actioned by are left off this list (search still finds PNRs).
Bank / Card: each voucher's mode and UTR, one line each ("UPI · 4521..."), "—" when none.

## 3. To verify / Verified / All tabs (**ruling**)

Tabs above the Accounts list replace the "Verified or not" dropdown there, opening on **To verify**:
- To verify: not verified, confirmed or completed (what can be verified now). New list filter value `verified=TO_VERIFY`.
- Verified: `verified=YES` (marked or invoiced). All: no filter.
Each tab shows its count. The owner's list keeps the dropdown.

## 4. Accountant edits everything on a booking, with its history (**ruling**: everything, vouchers included)

- The accountant may edit what the owner can: the booking (`PUT /api/bookings/{id}`, the issue details, cost components) and its
  vouchers (add, edit, delete, including supplier, cost and markup; the supplier bill follows as today). Not given: delete
  booking, cancel, cancel passengers (unchanged: owner and agents).
- Frontend: the accountant's Manage page shows the same Edit buttons and voucher actions as the owner's.
- History: `GET /api/audit-log/BOOKING/{id}` opens to the accountant (other entity types stay owner-only), and the History
  button shows for them. Voucher add / edit / delete are recorded in the booking's history (today they are not), with
  the changed fields, who and when.

## 5. Pinned header row

The bookings table scrolls inside its own box (height of the window less the page header), so the header row sticks at its top
while the booking no. stays pinned on the left; the ticked-bookings bar stays above it.

## Tests and release

Backend `./mvnw -o verify` (100 %, audit), frontend vitest 100 %, tsc, the bookings e2e specs, regression-tester pre-merge
before pushing. Docs: root `CLAUDE.md`, `travel-crm/CLAUDE.md`, `PROGRESS.md`. Next tenant migration after this is V14.
