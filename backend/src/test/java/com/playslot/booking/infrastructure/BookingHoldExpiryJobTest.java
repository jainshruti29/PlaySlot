package com.playslot.booking.infrastructure;

import com.playslot.booking.application.port.in.ExpireBookingHolds;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BookingHoldExpiryJobTest {

    @Test
    void boundsWorkPerTickAndStopsWhenNoHoldIsDue() {
        var holds = mock(ExpireBookingHolds.class);
        when(holds.expireNext()).thenReturn(true, true, false);
        var metrics = new SimpleMeterRegistry();
        var job = new BookingHoldExpiryJob(holds, metrics, 2);

        job.releaseExpiredHolds();
        verify(holds, times(2)).expireNext();
        job.releaseExpiredHolds();
        verify(holds, times(3)).expireNext();
        assertThat(metrics.counter("playslot.booking.expiry.released").count()).isEqualTo(2);
    }

    @Test
    void aFailedTickIsRetriedByTheNextTick() {
        var holds = mock(ExpireBookingHolds.class);
        when(holds.expireNext()).thenThrow(new TransientDataAccessResourceException("fixture"))
            .thenReturn(true, false);
        var metrics = new SimpleMeterRegistry();
        var job = new BookingHoldExpiryJob(holds, metrics, 2);

        job.releaseExpiredHolds();
        job.releaseExpiredHolds();
        assertThat(metrics.counter("playslot.booking.expiry.failures").count()).isEqualTo(1);
        assertThat(metrics.counter("playslot.booking.expiry.released").count()).isEqualTo(1);
    }
}
