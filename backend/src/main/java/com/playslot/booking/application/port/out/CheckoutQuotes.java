package com.playslot.booking.application.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.booking.application.port.in.CustomerCheckout.Quote;

public interface CheckoutQuotes {

    record Snapshot(Quote quote, List<UUID> rateRevisionIds) {}

    Optional<Snapshot> byKey(UUID customerId, String key);

    Optional<Snapshot> byId(UUID customerId, UUID quoteId);

    boolean insert(UUID customerId, String key, Snapshot snapshot);
}
