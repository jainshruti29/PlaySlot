CREATE TABLE booking.checkout_quotes (
    id uuid PRIMARY KEY,
    customer_id uuid NOT NULL REFERENCES identity.users(id),
    operation_key varchar(128) NOT NULL CHECK (btrim(operation_key) = operation_key AND operation_key <> ''),
    snapshot jsonb NOT NULL CHECK (jsonb_typeof(snapshot) = 'object'),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (customer_id, operation_key)
);

CREATE TRIGGER checkout_quotes_immutable BEFORE UPDATE OR DELETE ON booking.checkout_quotes
FOR EACH ROW EXECUTE FUNCTION booking.reject_snapshot_change();
