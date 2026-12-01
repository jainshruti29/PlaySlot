package com.playslot.venue.infrastructure.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Optional;
import java.util.UUID;

import com.playslot.venue.application.port.out.VenuePhotoStorage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "playslot.media.storage", havingValue = "local", matchIfMissing = true)
class LocalVenuePhotoStorage implements VenuePhotoStorage {

    private final Path directory;

    LocalVenuePhotoStorage(@Value("${playslot.media.local-directory}") String directory) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
    }

    @Override
    public void write(UUID key, String contentType, byte[] body) {
        try {
            Files.createDirectories(directory);
            Files.write(directory.resolve(key.toString()), body, StandardOpenOption.CREATE_NEW);
        } catch (IOException exception) {
            throw new UncheckedIOException("Unable to write venue photo.", exception);
        }
    }

    @Override
    public Optional<byte[]> read(UUID key) {
        try (var input = Files.newInputStream(directory.resolve(key.toString()))) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IllegalStateException("Stored photo exceeds its size limit.");
            return Optional.of(bytes);
        } catch (NoSuchFileException exception) {
            return Optional.empty();
        } catch (IOException exception) {
            throw new UncheckedIOException("Unable to read venue photo.", exception);
        }
    }

    @Override
    public void delete(UUID key) {
        try {
            Files.deleteIfExists(directory.resolve(key.toString()));
        } catch (IOException exception) {
            throw new UncheckedIOException("Unable to remove venue photo.", exception);
        }
    }
}
