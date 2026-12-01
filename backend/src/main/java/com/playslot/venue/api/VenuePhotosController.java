package com.playslot.venue.api;

import java.io.IOException;
import java.net.URI;
import java.util.UUID;

import com.playslot.venue.application.port.in.OwnerOnboarding;
import com.playslot.venue.application.port.in.VenuePhotos;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
class VenuePhotosController {
    private final VenuePhotos photos;

    VenuePhotosController(VenuePhotos photos) {
        this.photos = photos;
    }

    @PostMapping(path = "/api/v1/partner/venues/{venueId}/media", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<OwnerOnboarding.PhotoLink> upload(Authentication principal, @PathVariable UUID venueId,
        @RequestParam("photo") MultipartFile photo,
        @RequestHeader("Idempotency-Key") String key,
        @RequestParam @NotBlank @Size(max = 160) @Pattern(regexp = "[^\\p{Cc}\\p{Cs}]+") String altText)
        throws IOException {
        var created = photos.upload(UUID.fromString(principal.getName()), venueId, altText.strip(), photo.getContentType(),
            photo.getBytes(), OwnerOnboardingController.key(key));
        return ResponseEntity.created(URI.create(created.url())).cacheControl(CacheControl.noStore()).body(created);
    }

    @GetMapping("/api/v1/partner/venues/{venueId}/media/{mediaId}")
    ResponseEntity<byte[]> memberPhoto(Authentication principal, @PathVariable UUID venueId, @PathVariable UUID mediaId) {
        return image(photos.memberPhoto(UUID.fromString(principal.getName()), venueId, mediaId));
    }

    @GetMapping("/api/v1/admin/venues/{venueId}/media/{mediaId}")
    ResponseEntity<byte[]> reviewerPhoto(Authentication principal, @PathVariable UUID venueId, @PathVariable UUID mediaId) {
        return image(photos.reviewerPhoto(UUID.fromString(principal.getName()), venueId, mediaId));
    }

    @GetMapping("/api/v1/venues/{venueId}/media/{mediaId}")
    ResponseEntity<byte[]> publicPhoto(@PathVariable UUID venueId, @PathVariable UUID mediaId) {
        return image(photos.publicPhoto(venueId, mediaId));
    }

    private static ResponseEntity<byte[]> image(VenuePhotos.Image image) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(MediaType.parseMediaType(image.contentType())).body(image.bytes());
    }
}
