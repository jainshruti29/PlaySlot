ALTER TABLE catalog.courts
    ADD COLUMN surface varchar(80) CHECK (surface = btrim(surface) AND surface <> ''),
    ADD COLUMN capacity integer CHECK (capacity BETWEEN 1 AND 10000),
    ADD COLUMN indoor boolean,
    ADD COLUMN resource_type varchar(16) NOT NULL DEFAULT 'COURT' CHECK (resource_type IN ('COURT', 'TURF'));

ALTER TABLE catalog.courts DROP CONSTRAINT courts_status_check;
ALTER TABLE catalog.courts ADD CONSTRAINT courts_status_check CHECK (status IN ('ACTIVE', 'INACTIVE', 'RETIRED'));
