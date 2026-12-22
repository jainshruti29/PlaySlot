package com.playslot.availability.infrastructure;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.playslot.availability.application.port.in.GenerateSlots.Result;
import com.playslot.availability.application.port.out.SlotProjection;
import com.playslot.availability.domain.SlotGrid.Interval;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
class PostgresSlotProjection implements SlotProjection {

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final ObjectProvider<RedisSlotDayCache> cache;

    PostgresSlotProjection(JdbcTemplate jdbc, ObjectProvider<RedisSlotDayCache> cache) {
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
        this.cache = cache;
    }

    @Override
    public int durationMinutes(UUID courtId, LocalDate date) {
        return jdbc.queryForObject("""
            SELECT coalesce((
                SELECT duration_minutes FROM availability.court_slot_grids
                WHERE court_id = ? AND effective_from <= ?
                ORDER BY effective_from DESC LIMIT 1
            ), 60)
            """, Integer.class, courtId, date);
    }

    @Override
    public Map<UUID, Integer> durations(List<UUID> courts, LocalDate date) {
        return namedJdbc.query("""
            SELECT DISTINCT ON (court_id) court_id, duration_minutes
            FROM availability.court_slot_grids
            WHERE court_id IN (:courts) AND effective_from <= :date
            ORDER BY court_id, effective_from DESC
            """, Map.of("courts", courts, "date", date), rows -> {
                var result = new HashMap<UUID, Integer>();
                while (rows.next()) {
                    result.put(rows.getObject(1, UUID.class), rows.getInt(2));
                }
                return result;
            });
    }

    @Override
    public Map<UUID, List<StoredSlot>> active(List<UUID> courts, Instant from, Instant to) {
        return namedJdbc.query("""
            SELECT court_id, id, starts_at, ends_at FROM availability.slots
            WHERE court_id IN (:courts) AND status = 'ACTIVE'
              AND starts_at >= :from AND starts_at < :to AND ends_at <= :to
            ORDER BY court_id, starts_at, id
            """, Map.of("courts", courts, "from", utc(from), "to", utc(to)), rows -> {
                var result = new HashMap<UUID, List<StoredSlot>>();
                while (rows.next()) {
                    result.computeIfAbsent(rows.getObject(1, UUID.class), ignored -> new ArrayList<>())
                        .add(new StoredSlot(rows.getObject(2, UUID.class),
                            new Interval(rows.getObject(3, OffsetDateTime.class).toInstant(),
                                rows.getObject(4, OffsetDateTime.class).toInstant())));
                }
                return result;
            });
    }

    @Override
    public List<StoredSlot> active(UUID courtId, Instant from, Instant to) {
        return jdbc.query("""
            SELECT id, starts_at, ends_at FROM availability.slots
            WHERE court_id = ? AND status = 'ACTIVE'
              AND starts_at >= ? AND starts_at < ? AND ends_at <= ?
            ORDER BY starts_at, id
            """, (row, index) -> new StoredSlot(row.getObject(1, UUID.class),
                new Interval(row.getObject(2, OffsetDateTime.class).toInstant(),
                    row.getObject(3, OffsetDateTime.class).toInstant())), courtId, utc(from), utc(to), utc(to));
    }

    @Override
    public List<StoredSlot> selected(UUID courtId, List<UUID> ids) {
        return namedJdbc.query("""
            SELECT id, starts_at, ends_at FROM availability.slots
            WHERE court_id = :court AND status = 'ACTIVE' AND id IN (:ids)
            ORDER BY starts_at, id
            FOR UPDATE
            """, Map.of("court", courtId, "ids", ids), (row, index) ->
            new StoredSlot(row.getObject(1, UUID.class),
                new Interval(row.getObject(2, OffsetDateTime.class).toInstant(),
                    row.getObject(3, OffsetDateTime.class).toInstant())));
    }

    @Override
    public List<StoredSlot> activeDay(UUID courtId, Interval day) {
        var redis = cache.getIfAvailable();
        if (redis == null) {
            return active(courtId, day.start(), day.end());
        }
        var versions = jdbc.queryForList("""
            SELECT version FROM availability.court_slot_cache_versions WHERE court_id = ?
            """, UUID.class, courtId);
        if (versions.isEmpty()) {
            return active(courtId, day.start(), day.end());
        }
        return redis.read(courtId, versions.getFirst(), day, () -> active(courtId, day.start(), day.end()));
    }

    @Override
    public Result reconcile(UUID courtId, LocalDate date, Interval day, List<Interval> desired,
                            List<Interval> reservations, Instant now) {
        var protectedIntervals = jdbc.query("""
            SELECT starts_at, ends_at FROM availability.slots
            WHERE court_id = ? AND status = 'ACTIVE' AND starts_at < ? AND ends_at > ?
              AND (generated_on IS DISTINCT FROM ? OR starts_at <= ?)
            """, (row, index) -> new Interval(row.getObject(1, OffsetDateTime.class).toInstant(),
                row.getObject(2, OffsetDateTime.class).toInstant()),
            courtId, utc(day.end()), utc(day.start()), date, utc(now));
        var eligible = desired.stream().filter(cell -> protectedIntervals.stream().noneMatch(cell::overlaps)
            && reservations.stream().noneMatch(cell::overlaps)).toList();
        var expected = new HashSet<>(eligible);
        var existing = jdbc.query("""
            SELECT id, starts_at, ends_at FROM availability.slots
            WHERE court_id = ? AND generated_on = ? AND status = 'ACTIVE' AND starts_at > ?
            """, (row, index) -> new Existing(row.getObject(1, UUID.class),
                new Interval(row.getObject(2, OffsetDateTime.class).toInstant(),
                    row.getObject(3, OffsetDateTime.class).toInstant())), courtId, date, utc(now));
        int withdrawn = 0;
        for (var slot : existing) {
            if (!expected.remove(slot.interval()) && reservations.stream().noneMatch(slot.interval()::overlaps)) {
                withdrawn += jdbc.update("""
                    UPDATE availability.slots
                    SET status = 'WITHDRAWN', withdrawn_at = greatest(clock_timestamp(), created_at),
                        updated_at = greatest(clock_timestamp(), updated_at)
                    WHERE id = ?
                    """, slot.id());
            }
        }
        int activated = 0;
        for (var cell : eligible) {
            if (expected.contains(cell)) {
                activated += jdbc.update("""
                    INSERT INTO availability.slots (id, court_id, starts_at, ends_at, generated_on)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT (court_id, starts_at, ends_at) DO UPDATE
                    SET status = 'ACTIVE', withdrawn_at = NULL,
                        updated_at = greatest(clock_timestamp(), availability.slots.updated_at)
                    WHERE availability.slots.status = 'WITHDRAWN'
                      AND availability.slots.generated_on = excluded.generated_on
                    """, UUID.randomUUID(), courtId, utc(cell.start()), utc(cell.end()), date);
            }
        }
        return new Result(activated, withdrawn);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private record Existing(UUID id, Interval interval) {}
}
