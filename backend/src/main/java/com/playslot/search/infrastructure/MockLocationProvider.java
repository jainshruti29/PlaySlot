package com.playslot.search.infrastructure;

import java.net.URI;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;

import com.playslot.search.application.port.in.LocationProvider;

final class MockLocationProvider implements LocationProvider {

    private static final Place BENGALURU = new Place("Bengaluru, Karnataka, India", new Coordinates(12.9716, 77.5946));
    private static final Place MUMBAI = new Place("Mumbai, Maharashtra, India", new Coordinates(19.076, 72.8777));
    private static final Map<String, Place> PLACES = Map.of("bengaluru", BENGALURU, "mumbai", MUMBAI);

    @Override
    public Optional<Place> geocode(AddressQuery query) {
        return Optional.ofNullable(PLACES.get(query.text().toLowerCase(Locale.ROOT)));
    }

    @Override
    public Optional<Place> reverseGeocode(Coordinates coordinates) {
        return PLACES.values().stream().filter(place -> place.coordinates().equals(coordinates)).findFirst();
    }

    @Override
    public URI mapLink(Coordinates coordinates) {
        return LocationMapLinks.marker(coordinates);
    }
}
