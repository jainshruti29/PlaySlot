package com.playslot.search.infrastructure;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.playslot.search.application.port.in.LocationProvider;
import tools.jackson.databind.ObjectMapper;

final class MapboxLocationProvider implements LocationProvider {

    private final URI endpoint;
    private final String encodedToken;
    private final Duration timeout;
    private final HttpClient http;
    private final ObjectMapper json;

    MapboxLocationProvider(URI endpoint, String token, Duration timeout, ObjectMapper json) {
        this.endpoint = endpoint;
        this.encodedToken = encode(token);
        this.timeout = timeout;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public Optional<Place> geocode(AddressQuery query) {
        return lookup("forward?q=" + encode(query.text()) + "&autocomplete=false&limit=1");
    }

    @Override
    public Optional<Place> reverseGeocode(Coordinates coordinates) {
        return lookup("reverse?longitude=" + coordinates.longitude() + "&latitude=" + coordinates.latitude());
    }

    @Override
    public URI mapLink(Coordinates coordinates) {
        return LocationMapLinks.marker(coordinates);
    }

    private Optional<Place> lookup(String relativeQuery) {
        URI uri = endpoint.resolve(relativeQuery + "&access_token=" + encodedToken);
        var request = HttpRequest.newBuilder(uri).timeout(timeout).header("Accept", "application/json").GET().build();
        var response = send(request);
        return switch (response.statusCode()) {
            case 200 -> decode(response.body());
            case 400, 422 -> throw new LookupException(Failure.INVALID_LOCATION);
            case 429 -> throw new LookupException(Failure.QUOTA_EXCEEDED);
            case 408, 504 -> throw new LookupException(Failure.TIMEOUT);
            default -> throw new LookupException(Failure.UNAVAILABLE);
        };
    }

    private HttpResponse<String> send(HttpRequest request) {
        var pending = http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            return pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new LookupException(Failure.TIMEOUT);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new LookupException(Failure.UNAVAILABLE);
        } catch (ExecutionException e) {
            throw new LookupException(e.getCause() instanceof HttpTimeoutException
                ? Failure.TIMEOUT : Failure.UNAVAILABLE);
        }
    }

    private Optional<Place> decode(String body) {
        try {
            var features = json.readTree(body).path("features");
            if (!features.isArray()) {
                throw new LookupException(Failure.UNAVAILABLE);
            }
            if (features.isEmpty()) {
                return Optional.empty();
            }
            var feature = features.path(0);
            var point = feature.path("geometry").path("coordinates");
            if (!point.isArray() || !point.path(0).isNumber() || !point.path(1).isNumber()) {
                throw new LookupException(Failure.UNAVAILABLE);
            }
            var properties = feature.path("properties");
            String label = properties.path("full_address").asText("");
            if (label.isBlank()) {
                label = properties.path("name").asText("");
            }
            return Optional.of(new Place(label, new Coordinates(point.path(1).doubleValue(), point.path(0).doubleValue())));
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException e) {
            throw new LookupException(Failure.UNAVAILABLE);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
