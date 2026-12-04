CREATE INDEX bookings_court_history_idx ON booking.bookings (court_id, created_at DESC, id DESC);
