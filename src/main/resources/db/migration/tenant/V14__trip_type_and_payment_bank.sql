-- Client 2026-12-10: a lead says up front whether the trip is domestic or international (NULL on older leads),
-- and a voucher's supplier payment may name its bank (record only).
ALTER TABLE lead ADD COLUMN international_trip boolean;
ALTER TABLE booking_document ADD COLUMN payment_bank varchar(100);
