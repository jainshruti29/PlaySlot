package com.playslot.venue.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Set;
import java.util.UUID;

import com.playslot.catalog.application.port.in.VenueReviewCatalog;
import com.playslot.venue.application.port.in.OwnerOnboarding.PhotoLink;
import com.playslot.venue.application.port.in.OwnerOnboarding.Rejected;
import com.playslot.venue.application.port.in.VenuePhotos;
import com.playslot.venue.application.port.out.OnboardingStore;
import com.playslot.venue.application.port.out.VenuePhotoStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import static com.playslot.venue.application.port.in.OwnerOnboarding.Failure.*;

@Service
@Transactional
class ManageVenuePhotos implements VenuePhotos {

    private static final Logger LOG = LoggerFactory.getLogger(ManageVenuePhotos.class);
    private final VenueReviewCatalog catalog;
    private final OnboardingStore scope;
    private final VenuePhotoStorage storage;
    private final ObjectMapper json;

    ManageVenuePhotos(VenueReviewCatalog catalog, OnboardingStore scope, VenuePhotoStorage storage, ObjectMapper json) {
        this.catalog = catalog;
        this.scope = scope;
        this.storage = storage;
        this.json = json;
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
    public PhotoLink upload(UUID actor, UUID venueId, String altText, String contentType, byte[] content, String key) {
        var venue = catalog.find(venueId, true).orElseThrow(() -> new Rejected(MISSING));
        String role = scope.membership(venueId, actor).orElseThrow(() -> new Rejected(MISSING));
        if (!Set.of("OWNER", "MANAGER").contains(role)) throw new Rejected(FORBIDDEN);
        String operation = "venue:photo:" + venueId;
        byte[] fingerprint = fingerprint(altText, contentType, content);
        if (!scope.reserve(actor, operation, key, fingerprint)) {
            var response = scope.response(actor, operation, key, fingerprint)
                .orElseThrow(() -> new Rejected(IDEMPOTENCY_MISMATCH));
            return json.readValue(response, PhotoLink.class);
        }
        if ("PUBLISHED".equals(venue.publicationState())
            || Set.of("IN_REVIEW", "SUSPENDED").contains(venue.approvalState())) throw new Rejected(STATE_CONFLICT);

        byte[] normalized = VenueImageValidation.normalize(contentType, content);
        UUID id = UUID.randomUUID();
        catalog.attachPhoto(venueId, id, altText, contentType).orElseThrow(() -> new Rejected(MEDIA_LIMIT));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    try {
                        storage.delete(id);
                    } catch (RuntimeException exception) {
                        LOG.warn("Venue photo cleanup failed for mediaId={}", id);
                    }
                }
            }
        });
        try {
            storage.write(id, contentType, normalized);
        } catch (RuntimeException exception) {
            throw new Rejected(MEDIA_UNAVAILABLE);
        }
        scope.audit(actor, null, venueId, "VENUE_PHOTO_UPLOADED", null);
        var result = new PhotoLink(id, "/api/v1/partner/venues/" + venueId + "/media/" + id, altText);
        scope.saveResponse(actor, operation, key, json.writeValueAsString(result));
        return result;
    }

    private static byte[] fingerprint(String altText, String type, byte[] content) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(altText.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(String.valueOf(type).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            return digest.digest(content);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    @Override
    public Image publicPhoto(UUID venueId, UUID mediaId) {
        var venue = catalog.find(venueId, false).orElseThrow(() -> new Rejected(MISSING));
        if (!"PUBLISHED".equals(venue.publicationState()) || !"APPROVED".equals(venue.approvalState())) {
            throw new Rejected(MISSING);
        }
        return read(venueId, mediaId);
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
    public Image memberPhoto(UUID actor, UUID venueId, UUID mediaId) {
        scope.membership(venueId, actor).orElseThrow(() -> new Rejected(MISSING));
        return read(venueId, mediaId);
    }

    @Override
    @PreAuthorize("@resourceAccess.isAdministrator(authentication) && @resourceAccess.isSelf(authentication, #actor)")
    public Image reviewerPhoto(UUID actor, UUID venueId, UUID mediaId) {
        if (!scope.reviewer(actor)) throw new Rejected(FORBIDDEN);
        return read(venueId, mediaId);
    }

    private Image read(UUID venueId, UUID id) {
        var photo = catalog.photo(venueId, id).orElseThrow(() -> new Rejected(MISSING));
        byte[] bytes;
        try {
            bytes = storage.read(id).orElse(null);
        } catch (RuntimeException exception) {
            throw new Rejected(MEDIA_UNAVAILABLE);
        }
        if (bytes == null) throw new Rejected(MISSING);
        return new Image(photo.contentType(), bytes);
    }
}
