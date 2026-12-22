package com.playslot;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.playslot.catalog.application.port.in.SportsCatalog.Sport;
import com.playslot.search.application.port.in.LocationProvider;
import com.playslot.search.application.port.in.NearbyVenues;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1",
    "management.health.mail.enabled=false",
    "playslot.booking.expiry.enabled=false",
    "playslot.mail.venue-decision-scheduling-enabled=false",
    "playslot.outbox.scheduling-enabled=false",
    "playslot.notification.scheduling-enabled=false",
    "playslot.location.provider=mock",
    "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration"
})
class PlaySlotApplicationTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.administration.application.port.out.SupportCaseStore supportCaseStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.administration.application.port.out.ActivityReportStore activityReportStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.notification.application.port.out.CustomerNotificationWork customerNotificationWork;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.notification.application.port.out.BusinessOutbox businessOutbox;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.notification.application.port.in.QueueVenueDecisionEmail venueDecisionEmails;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.in.ActiveCourtClaims activeCourtClaims;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.out.ReservationStore reservationStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.out.BookingReadStore bookingReadStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.out.OwnerDashboardStore ownerDashboardStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.administration.application.port.out.AdminDashboardStore adminDashboardStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.payment.application.port.out.PaymentHistoryStore paymentHistoryStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.out.CancellationStore cancellationStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.out.CheckoutQuotes checkoutQuotes;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.pricing.application.port.out.CourtRates courtRates;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.availability.application.port.out.SlotProjection slotProjection;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private NearbyVenues nearbyVenues;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.catalog.application.port.in.VenueScheduleCatalog venueScheduleCatalog;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.in.CourtInventoryGates courtInventoryGates;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.venue.application.port.out.OnboardingStore onboardingStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.catalog.application.port.in.VenueReviewCatalog venueReviewCatalog;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.identity.application.port.in.GrantPartnerRole grantPartnerRole;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.catalog.application.port.out.SportStore sportStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.identity.application.port.out.ProfileStore profileStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.identity.application.port.out.RecoveryStore recoveryStore;

    @org.springframework.test.context.DynamicPropertySource
    static void signingKey(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestSigningKey.configure(registry);
    }

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.identity.application.port.out.AuthenticationSessions sessions;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.identity.application.port.out.CustomerAccounts accounts;

    @LocalServerPort
    private int port;

    @Autowired
    private LocationProvider locations;

    @Test
    void looksUpLocationsWithTheConfiguredMockProvider() {
        var place = locations.geocode(new LocationProvider.AddressQuery("  Bengaluru ")).orElseThrow();
        assertThat(place.coordinates()).isEqualTo(new LocationProvider.Coordinates(12.9716, 77.5946));
        assertThat(locations.reverseGeocode(place.coordinates())).contains(place);
        assertThat(locations.mapLink(place.coordinates()).toString())
            .isEqualTo("https://www.openstreetmap.org/?mlat=12.9716&mlon=77.5946#map=15/12.9716/77.5946");
        assertThat(locations.geocode(new LocationProvider.AddressQuery("Unknown place"))).isEmpty();
    }

    @Test
    void servesAnonymousDiscoveryUsingCoordinatesAndEnabledSports() throws Exception {
        var sportId = UUID.randomUUID();
        when(sportStore.list()).thenReturn(List.of(new Sport(sportId, "tennis", "Tennis", true),
            new Sport(UUID.randomUUID(), "cricket", "Cricket", false)));
        when(nearbyVenues.find(new NearbyVenues.Query(12.9716, 77.5946, 5000, sportId, 20, null)))
            .thenReturn(new NearbyVenues.Page(List.of(
                new NearbyVenues.Venue(UUID.randomUUID(), "Test Courts", 500, null, 12.97, 77.59)), null));
        String origin = "http://127.0.0.1:" + port + "/api/v1/discovery/";
        try (var client = HttpClient.newHttpClient()) {
            var categories = client.send(HttpRequest.newBuilder(URI.create(origin + "sports")).build(),
                HttpResponse.BodyHandlers.ofString());
            assertThat(categories.statusCode()).isEqualTo(200);
            List<String> names = JsonPath.read(categories.body(), "$[*].name");
            assertThat(names).containsExactly("Tennis");

            var response = client.send(HttpRequest.newBuilder(URI.create(origin
                + "venues?latitude=12.9716&longitude=77.5946&radiusMeters=5000&sportId=" + sportId)).build(),
                HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat((String) JsonPath.read(response.body(), "$.items[0].name")).isEqualTo("Test Courts");

            var invalid = client.send(HttpRequest.newBuilder(URI.create(origin + "venues?latitude=91&longitude=0")).build(),
                HttpResponse.BodyHandlers.ofString());
            assertThat(invalid.statusCode()).isEqualTo(400);
        }
    }

    @Test
    void startsWithPublicHealthAndDeniesOtherRequests() throws Exception {
        URI server = URI.create("http://127.0.0.1:" + port);
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> health = client.send(
                HttpRequest.newBuilder(server.resolve("/actuator/health")).build(),
                HttpResponse.BodyHandlers.ofString());

            assertThat(health.statusCode()).isEqualTo(200);
            String status = JsonPath.read(health.body(), "$.status");
            assertThat(status).isEqualTo("UP");

            HttpResponse<Void> info = client.send(
                HttpRequest.newBuilder(server.resolve("/actuator/info")).build(),
                HttpResponse.BodyHandlers.discarding());

            assertThat(info.statusCode()).isEqualTo(403);
        }
    }
}
