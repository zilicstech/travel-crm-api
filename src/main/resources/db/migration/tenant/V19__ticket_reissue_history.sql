-- 2026-12-22, client feedback on reissue: each reissue keeps the ticket as it was, shown above the current one.
ALTER TABLE booking_document ADD COLUMN reissue_history jsonb;
