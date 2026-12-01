ALTER TABLE identity.users ADD COLUMN display_name varchar(80);
ALTER TABLE identity.users ADD CONSTRAINT users_display_name_check
    CHECK (display_name IS NULL OR (display_name = btrim(display_name) AND display_name <> ''));
