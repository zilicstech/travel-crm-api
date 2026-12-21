-- Client 2026-12-15 (CRM Visa requirements): a visa expiring within 15 days is shown on the dashboard; once the client is
-- told, what they want (extension, visa change, country exit) is a follow-up until it is marked accomplished. Completed,
-- never deleted: who informed the client and who finished it are the record.
CREATE TABLE visa_follow_up (
    id              varchar(36)  PRIMARY KEY,
    visa_id         varchar(36)  NOT NULL REFERENCES visa (id),
    visa_expiry     date         NOT NULL, -- the expiry the client was told about: an extended visa is reminded again
    outcome         varchar(20)  NOT NULL CHECK (outcome IN ('EXTENSION', 'VISA_CHANGE', 'COUNTRY_EXIT')),
    note            varchar(500),
    due_date        date,
    status          varchar(10)  NOT NULL CHECK (status IN ('OPEN', 'DONE')),
    created_by      varchar(36)  NOT NULL,
    created_by_name varchar(150) NOT NULL,
    created_at      timestamp    NOT NULL,
    done_by         varchar(36),
    done_by_name    varchar(150),
    done_at         timestamp
);
CREATE INDEX idx_visa_follow_up_visa ON visa_follow_up (visa_id);
CREATE INDEX idx_visa_follow_up_open ON visa_follow_up (status, due_date);
