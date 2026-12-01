package com.playslot.venue.application;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

import com.playslot.venue.application.port.in.OwnerOnboarding;
import com.playslot.venue.application.port.out.VenuePhotoStorage;

final class VenueImageValidation {
    private static final int MAX_DIMENSION = 4096;
    private static final long MAX_PIXELS = 12_000_000;

    private VenueImageValidation() {}

    static byte[] normalize(String contentType, byte[] bytes) {
        if (bytes.length == 0 || bytes.length > VenuePhotoStorage.MAX_BYTES) {
            throw new OwnerOnboarding.Rejected(OwnerOnboarding.Failure.MEDIA_SIZE);
        }
        String format = switch (contentType == null ? "" : contentType) {
            case "image/jpeg" -> "jpeg";
            case "image/png" -> "png";
            default -> throw invalid();
        };
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw invalid();
            var reader = readers.next();
            try {
                if (!format.equals(reader.getFormatName().toLowerCase(Locale.ROOT))) throw invalid();
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > MAX_DIMENSION || height > MAX_DIMENSION
                    || (long) width * height > MAX_PIXELS) throw invalid();
                BufferedImage decoded = reader.read(0);
                var output = new ByteArrayOutputStream();
                if (decoded == null || !ImageIO.write(decoded, format, output)) throw invalid();
                if (output.size() > VenuePhotoStorage.MAX_BYTES) {
                    throw new OwnerOnboarding.Rejected(OwnerOnboarding.Failure.MEDIA_SIZE);
                }
                return output.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private static OwnerOnboarding.Rejected invalid() {
        return new OwnerOnboarding.Rejected(OwnerOnboarding.Failure.INVALID_MEDIA);
    }
}
