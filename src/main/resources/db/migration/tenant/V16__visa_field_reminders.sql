-- Client 2026-12-12: a Date visa field may put its cases on the dashboard the day before and on the day
-- (fingerprint appointment, A2A date). Visa types per field are V15 (visa_type, visa_field.visa_types).
ALTER TABLE visa_field ADD COLUMN remind_before boolean NOT NULL DEFAULT false;
