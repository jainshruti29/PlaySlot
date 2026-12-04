CREATE INDEX court_claims_due_customer_holds_idx
    ON booking.court_claims (hold_expires_at, booking_id)
    WHERE kind = 'HELD' AND released_at IS NULL AND booking_id IS NOT NULL;
