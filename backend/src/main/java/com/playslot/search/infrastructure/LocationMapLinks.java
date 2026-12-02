package com.playslot.search.infrastructure;

import java.net.URI;

import com.playslot.search.application.port.in.LocationProvider.Coordinates;

final class LocationMapLinks {

    private LocationMapLinks() {}

    static URI marker(Coordinates point) {
        return URI.create("https://www.openstreetmap.org/?mlat=" + point.latitude()
            + "&mlon=" + point.longitude() + "#map=15/" + point.latitude() + "/" + point.longitude());
    }
}
