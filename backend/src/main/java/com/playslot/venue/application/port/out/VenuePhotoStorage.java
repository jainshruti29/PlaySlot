package com.playslot.venue.application.port.out;

import java.util.Optional;
import java.util.UUID;

public interface VenuePhotoStorage {
    int MAX_BYTES = 8 * 1024 * 1024;

    void write(UUID key, String contentType, byte[] body);
    Optional<byte[]> read(UUID key);
    void delete(UUID key);
}
