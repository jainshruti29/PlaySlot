package com.playslot.notification.application.port.in;

import java.util.UUID;

public interface QueueVenueDecisionEmail {
    void queue(long decisionId, UUID venueId);
}
