ALTER TABLE catalog.venue_media
    ADD COLUMN content_type varchar(16) CHECK (content_type IN ('image/jpeg', 'image/png'));
