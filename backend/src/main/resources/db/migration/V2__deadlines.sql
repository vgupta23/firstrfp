-- One row per reminder actually sent: the unique key makes "send each (rfi, vendor, kind) once" a database guarantee.
CREATE TABLE reminder_log (
    rfi_id    uuid NOT NULL REFERENCES rfis (id),
    vendor_id uuid NOT NULL REFERENCES vendors (id),
    kind      varchar(8) NOT NULL CHECK (kind IN ('3D','1D')),
    sent_at   timestamptz NOT NULL,
    PRIMARY KEY (rfi_id, vendor_id, kind)
);
