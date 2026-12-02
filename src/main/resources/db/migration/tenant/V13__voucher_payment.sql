-- How the supplier was paid for a voucher (client 2026-12-02): record only, both optional. Nothing posts from them;
-- supplier payments stay Accounts' work in Payables.
ALTER TABLE booking_document ADD COLUMN payment_mode varchar(20);
ALTER TABLE booking_document ADD COLUMN payment_ref varchar(60);
