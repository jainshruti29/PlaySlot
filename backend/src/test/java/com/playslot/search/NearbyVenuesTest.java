package com.playslot.search;

import com.playslot.search.application.port.in.NearbyVenues.Query;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NearbyVenuesTest {

    @Test
    void acceptsWgs84AndRadiusLimits() {
        assertThat(new Query(-90, -180, 1, null, 1, null).radiusMeters()).isEqualTo(1);
        assertThat(new Query(90, 180, 50_000, null, 100, null).radiusMeters()).isEqualTo(50_000);
    }

    @Test
    void rejectsInvalidCoordinatesAndUnboundedQueries() {
        assertThatThrownBy(() -> new Query(Double.NaN, 0, 1, null, 1, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Query(0, Double.POSITIVE_INFINITY, 1, null, 1, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Query(91, 181, 1, null, 1, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Query(0, 0, 0, null, 1, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Query(0, 0, 50_001, null, 1, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Query(0, 0, 1, null, 101, null))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
