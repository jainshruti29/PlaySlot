package com.playslot.venue.application.port.in;

import java.util.UUID;

public interface VenuePhotos {
    record Image(String contentType, byte[] bytes) {}
    OwnerOnboarding.PhotoLink upload(UUID actor, UUID venueId, String altText, String contentType, byte[] content, String key);
    Image publicPhoto(UUID venueId, UUID mediaId);
    Image memberPhoto(UUID actor, UUID venueId, UUID mediaId);
    Image reviewerPhoto(UUID actor, UUID venueId, UUID mediaId);
}
