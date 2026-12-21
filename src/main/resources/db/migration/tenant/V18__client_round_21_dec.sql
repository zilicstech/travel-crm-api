-- Client round 2026-12-21. The currency a booking is sold in (selling_currency, V3) gets its rate: what 1 unit is in base.
-- Show only: every stored amount stays in base; a draft invoice starts in it.
ALTER TABLE booking ADD COLUMN selling_rate numeric(18,6);

-- The agency's own hotel names (agency_setting kind HOTEL), started from the names already on its bookings and vouchers:
-- one per name ignoring case, the most used spelling.
INSERT INTO agency_setting (id, kind, name, is_active, is_default, sort_order, created_at)
SELECT gen_random_uuid()::text, 'HOTEL', name, true, false, row_number() OVER (ORDER BY lower(name)) - 1, CURRENT_TIMESTAMP
FROM (
    SELECT DISTINCT ON (lower(name)) name
    FROM (
        SELECT name, count(*) AS used
        FROM (
            SELECT trim(hotel_name) AS name FROM booking WHERE type = 'HOTEL' AND deleted_at IS NULL
            UNION ALL
            SELECT trim(details ->> 'hotelName') FROM booking_document WHERE deleted_at IS NULL
        ) every_name
        WHERE name <> '' AND length(name) <= 150
        GROUP BY name
    ) spelled
    ORDER BY lower(name), used DESC, name
) one_each;
