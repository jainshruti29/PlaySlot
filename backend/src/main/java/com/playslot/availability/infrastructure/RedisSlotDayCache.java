package com.playslot.availability.infrastructure;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import com.playslot.availability.application.port.out.SlotProjection.StoredSlot;
import com.playslot.availability.domain.SlotGrid.Interval;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import redis.clients.jedis.ConnectionPoolConfig;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.RedisClient;
import redis.clients.jedis.exceptions.JedisException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "playslot.slots.cache.enabled", havingValue = "true")
class RedisSlotDayCache {

    private static final String METRIC = "playslot.slots.cache.reads";
    private final RedisClient redis;
    private final ObjectMapper json;
    private final MeterRegistry metrics;
    private final int ttlSeconds;
    private final AtomicLong bypassUntil = new AtomicLong(System.currentTimeMillis());

    RedisSlotDayCache(@Value("${playslot.slots.cache.host}") String host,
                      @Value("${playslot.slots.cache.port}") int port,
                      @Value("${playslot.slots.cache.password}") String password,
                      @Value("${playslot.slots.cache.tls}") boolean tls,
                      @Value("${playslot.slots.cache.ttl-seconds}") int ttlSeconds,
                      @Value("${playslot.slots.cache.timeout-ms}") int timeoutMs,
                      ObjectMapper json, MeterRegistry metrics) {
        if (ttlSeconds < 1 || ttlSeconds > 30) {
            throw new IllegalArgumentException("Availability cache TTL must be 1 to 30 seconds");
        }
        if (timeoutMs < 1 || timeoutMs > 2000) {
            throw new IllegalArgumentException("Availability cache timeout must be 1 to 2000 ms");
        }
        var pool = new ConnectionPoolConfig();
        pool.setMaxTotal(8);
        pool.setBlockWhenExhausted(false);
        var client = DefaultJedisClientConfig.builder().connectionTimeoutMillis(timeoutMs).socketTimeoutMillis(timeoutMs).ssl(tls);
        if (!password.isEmpty()) {
            client.password(password);
        }
        this.redis = RedisClient.builder().hostAndPort(host, port).clientConfig(client.build()).poolConfig(pool).build();
        this.json = json;
        this.metrics = metrics;
        this.ttlSeconds = ttlSeconds;
    }

    List<StoredSlot> read(UUID court, UUID version, Interval day, Supplier<List<StoredSlot>> database) {
        if (System.currentTimeMillis() < bypassUntil.get()) {
            record("bypass");
            return database.get();
        }
        String key = "playslot:availability:slots:v1:" + court + ":" + version + ":"
            + day.start().getEpochSecond() + ":" + day.end().getEpochSecond();
        try {
            String value = redis.get(key);
            if (value != null) {
                List<StoredSlot> cached = json.readerForListOf(StoredSlot.class).readValue(value);
                if (cached != null) {
                    var result = List.copyOf(cached);
                    record("hit");
                    return result;
                }
            }
            record("miss");
        } catch (JedisException failure) {
            unavailable();
            return database.get();
        } catch (JacksonException | NullPointerException invalidCacheEntry) {
            record("invalid");
        }
        var result = database.get();
        try {
            redis.setex(key, ttlSeconds, json.writeValueAsString(result));
        } catch (JedisException failure) {
            unavailable();
        } catch (JacksonException invalidCacheEntry) {
            record("invalid");
        }
        return result;
    }

    private void unavailable() {
        bypassUntil.set(System.currentTimeMillis() + Duration.ofSeconds(2).toMillis());
        record("unavailable");
    }

    private void record(String outcome) {
        metrics.counter(METRIC, "outcome", outcome).increment();
    }

    @PreDestroy
    void close() {
        redis.close();
    }
}
