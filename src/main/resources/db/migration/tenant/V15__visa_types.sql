-- Visa types (ALL countries or selected countries) and per-visa-type applicability on configured visa fields.
CREATE TABLE visa_type (
    id varchar(36) PRIMARY KEY,
    name varchar(50) NOT NULL,
    scope varchar(10) NOT NULL CHECK (scope IN ('ALL', 'COUNTRIES')),
    countries text[],
    sort_order integer NOT NULL DEFAULT 0,
    active boolean NOT NULL DEFAULT true,
    created_at timestamp NOT NULL,
    created_by varchar(36),
    updated_at timestamp,
    updated_by varchar(36),
    CHECK ((scope = 'ALL') = (countries IS NULL))
);

CREATE UNIQUE INDEX ux_visa_type_name ON visa_type (lower(name)) WHERE active;

-- Default visa type (for all pre-existing fields and visa applications) plus generic common visa types across all countries.
INSERT INTO visa_type (id, name, scope, countries, sort_order, active, created_at) VALUES
    ('vt-default', 'Default', 'ALL', NULL, 0, true, CURRENT_TIMESTAMP),
    ('vt-tourist', 'Tourist', 'ALL', NULL, 1, true, CURRENT_TIMESTAMP),
    ('vt-business', 'Business', 'ALL', NULL, 2, true, CURRENT_TIMESTAMP),
    ('vt-transit', 'Transit', 'ALL', NULL, 3, true, CURRENT_TIMESTAMP),
    ('vt-evisa', 'e-Visa', 'ALL', NULL, 4, true, CURRENT_TIMESTAMP),
    ('vt-student', 'Student', 'ALL', NULL, 5, true, CURRENT_TIMESTAMP),
    ('vt-work', 'Work', 'ALL', NULL, 6, true, CURRENT_TIMESTAMP);

-- Null or empty means all visa types; backfill existing configured fields and existing visa applications to "Default".
ALTER TABLE visa_field ADD COLUMN visa_types text[];
UPDATE visa_field SET visa_types = ARRAY['Default'];
UPDATE visa SET visa_type = 'Default';
