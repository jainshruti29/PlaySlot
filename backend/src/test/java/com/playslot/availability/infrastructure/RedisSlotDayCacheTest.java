package com.playslot.availability.infrastructure;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.playslot.availability.application.port.out.SlotProjection.StoredSlot;
import com.playslot.availability.domain.SlotGrid.Interval;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

class RedisSlotDayCacheTest {

    @Test
    void unavailableRedisReturnsTheDatabaseResultAndSkipsImmediateRepeatedAttempts() throws Exception {
        int port;
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        var metrics = new SimpleMeterRegistry();
        var cache = new RedisSlotDayCache("127.0.0.1", port, "", false, 10, 100, new ObjectMapper(), metrics);
        var day = new Interval(Instant.EPOCH, Instant.EPOCH.plusSeconds(86400));
        var slots = List.of(new StoredSlot(UUID.randomUUID(), day));
        UUID court = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        try {
            assertThat(cache.read(court, version, day, () -> slots)).isEqualTo(slots);
            assertThat(cache.read(court, version, day, List::of)).isEmpty();
            assertThat(metrics.get("playslot.slots.cache.reads").tag("outcome", "unavailable").counter().count())
                .isEqualTo(1);
            assertThat(metrics.get("playslot.slots.cache.reads").tag("outcome", "bypass").counter().count()).isEqualTo(1);
        } finally {
            cache.close();
        }
    }
}
