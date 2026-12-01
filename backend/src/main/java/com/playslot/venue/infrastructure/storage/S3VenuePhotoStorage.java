package com.playslot.venue.infrastructure.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import com.playslot.venue.application.port.out.VenuePhotoStorage;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

@Component
@ConditionalOnProperty(name = "playslot.media.storage", havingValue = "s3")
class S3VenuePhotoStorage implements VenuePhotoStorage {

    private final S3Client client;
    private final String bucket;

    S3VenuePhotoStorage(@Value("${playslot.media.bucket}") String bucket) {
        if (bucket.isBlank()) throw new IllegalArgumentException("A venue media bucket is required.");
        this.bucket = bucket;
        this.client = S3Client.builder().overrideConfiguration(config -> config
            .apiCallAttemptTimeout(Duration.ofSeconds(5)).apiCallTimeout(Duration.ofSeconds(12))).build();
    }

    @Override
    public void write(UUID key, String contentType, byte[] body) {
        client.putObject(request -> request.bucket(bucket).key(path(key)).contentType(contentType),
            RequestBody.fromBytes(body));
    }

    @Override
    public Optional<byte[]> read(UUID key) {
        try (var input = client.getObject(request -> request.bucket(bucket).key(path(key)))) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IllegalStateException("Stored photo exceeds its size limit.");
            return Optional.of(bytes);
        } catch (S3Exception exception) {
            if (exception.statusCode() == 404) return Optional.empty();
            throw exception;
        } catch (IOException exception) {
            throw new UncheckedIOException("Unable to read venue photo.", exception);
        }
    }

    @Override
    public void delete(UUID key) {
        client.deleteObject(request -> request.bucket(bucket).key(path(key)));
    }

    private static String path(UUID key) { return "venue-photos/" + key; }

    @PreDestroy
    void close() { client.close(); }
}
