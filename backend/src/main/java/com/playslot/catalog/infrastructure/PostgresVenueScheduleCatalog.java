package com.playslot.catalog.infrastructure;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;

import com.playslot.catalog.application.port.in.VenueScheduleCatalog;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
class PostgresVenueScheduleCatalog implements VenueScheduleCatalog {

    private static final String GENERATION_COURTS = """
        SELECT c.id, c.venue_id, v.time_zone, c.status = 'ACTIVE' AND EXISTS (
            SELECT 1 FROM catalog.court_sports cs
            JOIN catalog.sports s ON s.id = cs.sport_id AND s.enabled
            WHERE cs.court_id = c.id AND cs.enabled
        ) AS eligible
        FROM catalog.courts c
        JOIN catalog.venues v ON v.id = c.venue_id
        """;
    private static final RowMapper<GenerationCourt> GENERATION_COURT = (row, index) -> new GenerationCourt(
        row.getObject(1, UUID.class), row.getObject(2, UUID.class), row.getString(3), row.getBoolean(4));

    private final JdbcTemplate jdbc;

    PostgresVenueScheduleCatalog(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public Optional<GenerationCourt> generationCourt(UUID courtId) {
        return jdbc.query(GENERATION_COURTS + " WHERE c.id = ?", GENERATION_COURT, courtId).stream().findFirst();
    }

    @Override
    public List<GenerationCourt> generationCourts() {
        return jdbc.query(GENERATION_COURTS + " ORDER BY c.id", GENERATION_COURT);
    }

    @Override
    public Optional<PublicVenue> publicVenue(UUID venueId, UUID courtId) {
        return jdbc.query("""
            SELECT v.id, v.time_zone FROM catalog.venues v
            WHERE v.publication_state = 'PUBLISHED' AND v.approval_state = 'APPROVED'
              AND (CAST(? AS uuid) IS NULL OR v.id = ?)
              AND (CAST(? AS uuid) IS NULL OR EXISTS (
                  SELECT 1 FROM catalog.courts c WHERE c.id = ? AND c.venue_id = v.id
              ))
            """, (row, index) -> new PublicVenue(row.getObject(1, UUID.class), row.getString(2)),
            venueId, venueId, courtId, courtId).stream().findFirst();
    }

    @Override
    public List<PublicCourt> publicCourts(UUID venueId, UUID courtId) {
        return jdbc.query("""
            SELECT c.id, array_agg(s.id ORDER BY s.id) AS sports
            FROM catalog.courts c
            JOIN catalog.court_sports cs ON cs.court_id = c.id AND cs.enabled
            JOIN catalog.sports s ON s.id = cs.sport_id AND s.enabled
            WHERE c.venue_id = ? AND c.status = 'ACTIVE' AND (CAST(? AS uuid) IS NULL OR c.id = ?)
            GROUP BY c.id ORDER BY c.id
            """, (row, index) -> new PublicCourt(row.getObject(1, UUID.class),
                List.of((UUID[]) row.getArray(2).getArray())), venueId, courtId, courtId);
    }

    @Override
    public long addSchedule(UUID venue, LocalDate effectiveFrom, String zone, List<Window> windows) {
        UUID schedule = UUID.randomUUID();
        var revisions = jdbc.queryForList("""
            INSERT INTO catalog.venue_schedules (id, venue_id, revision, effective_from, time_zone)
            SELECT ?, ?, coalesce(max(revision), 0) + 1, ?, ? FROM catalog.venue_schedules WHERE venue_id = ?
            ON CONFLICT (venue_id, effective_from) DO NOTHING RETURNING revision
            """, Long.class, schedule, venue, effectiveFrom, zone, venue);
        if (revisions.isEmpty()) return 0;
        jdbc.batchUpdate("""
            INSERT INTO catalog.schedule_windows (schedule_id, iso_weekday, opens_minute, closes_minute)
            VALUES (?, ?, ?, ?)
            """, windows.stream().map(window -> new Object[] {
                schedule, window.day(), window.startMinute(), window.endMinute()
            }).toList());
        return revisions.getFirst();
    }

    @Override
    public Optional<LocalDate> nextScheduleDate(UUID venue, LocalDate date) {
        return jdbc.queryForList("""
            SELECT effective_from FROM catalog.venue_schedules
            WHERE venue_id = ? AND effective_from > ? ORDER BY effective_from LIMIT 1
            """, LocalDate.class, venue, date).stream().findFirst();
    }

    @Override
    public void putException(UUID venue, LocalDate date, boolean closed, List<Window> windows) {
        jdbc.update("""
            INSERT INTO catalog.venue_date_exceptions (venue_id, local_date, closed) VALUES (?, ?, ?)
            ON CONFLICT (venue_id, local_date) DO UPDATE SET closed = excluded.closed, updated_at = now()
            """, venue, date, closed);
        jdbc.update("DELETE FROM catalog.venue_exception_windows WHERE venue_id = ? AND local_date = ?", venue, date);
        jdbc.batchUpdate("""
            INSERT INTO catalog.venue_exception_windows (venue_id, local_date, opens_minute, closes_minute)
            VALUES (?, ?, ?, ?)
            """, windows.stream().map(window -> new Object[] {
                venue, date, window.startMinute(), window.endMinute()
            }).toList());
    }

    @Override
    public boolean hasException(UUID venue, LocalDate date) {
        return !jdbc.queryForList("SELECT closed FROM catalog.venue_date_exceptions WHERE venue_id = ? AND local_date = ?",
            Boolean.class, venue, date).isEmpty();
    }

    @Override
    public List<Window> hours(UUID venue, LocalDate date, boolean exception) {
        int day = date.getDayOfWeek().getValue();
        String sql = exception ? """
            SELECT opens_minute, closes_minute FROM catalog.venue_exception_windows
            WHERE venue_id = ? AND local_date = ? ORDER BY opens_minute
            """ : """
            SELECT opens_minute, closes_minute FROM catalog.schedule_windows
            WHERE schedule_id = (SELECT id FROM catalog.venue_schedules WHERE venue_id = ? AND effective_from <= ?
                ORDER BY effective_from DESC LIMIT 1) AND iso_weekday = ? ORDER BY opens_minute
            """;
        Object[] args = exception ? new Object[]{venue, date} : new Object[]{venue, date, day};
        return jdbc.query(sql, (row, index) -> new Window(day, row.getInt(1), row.getInt(2)), args);
    }

    @Override
    public Optional<List<Window>> courtException(UUID court, LocalDate date) {
        if (jdbc.queryForList("SELECT 1 FROM catalog.court_date_exceptions WHERE court_id = ? AND local_date = ?",
            Integer.class, court, date).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(jdbc.query("""
            SELECT opens_minute, closes_minute FROM catalog.court_exception_windows
            WHERE court_id = ? AND local_date = ? ORDER BY opens_minute
            """, (row, index) -> new Window(date.getDayOfWeek().getValue(), row.getInt(1), row.getInt(2)), court, date));
    }

    @Override
    public Map<UUID, List<Window>> courtExceptions(List<UUID> courts, LocalDate date) {
        return new NamedParameterJdbcTemplate(jdbc).query("""
            SELECT e.court_id, w.opens_minute, w.closes_minute
            FROM catalog.court_date_exceptions e
            LEFT JOIN catalog.court_exception_windows w USING (court_id, local_date)
            WHERE e.court_id IN (:courts) AND e.local_date = :date
            ORDER BY e.court_id, w.opens_minute
            """, Map.of("courts", courts, "date", date), rows -> {
                var result = new HashMap<UUID, List<Window>>();
                while (rows.next()) {
                    var windows = result.computeIfAbsent(rows.getObject(1, UUID.class), ignored -> new ArrayList<>());
                    if (rows.getObject(2) != null) {
                        windows.add(new Window(date.getDayOfWeek().getValue(), rows.getInt(2), rows.getInt(3)));
                    }
                }
                return result;
            });
    }

    @Override
    public void putCourtException(UUID court, LocalDate date, List<Window> windows) {
        jdbc.update("""
            INSERT INTO catalog.court_date_exceptions (court_id, local_date) VALUES (?, ?)
            ON CONFLICT (court_id, local_date) DO UPDATE SET updated_at = now()
            """, court, date);
        jdbc.update("DELETE FROM catalog.court_exception_windows WHERE court_id = ? AND local_date = ?", court, date);
        jdbc.batchUpdate("""
            INSERT INTO catalog.court_exception_windows (court_id, local_date, opens_minute, closes_minute)
            VALUES (?, ?, ?, ?)
            """, windows.stream().map(window -> new Object[] {court, date, window.startMinute(), window.endMinute()}).toList());
    }

    @Override
    public boolean deleteCourtException(UUID court, LocalDate date) {
        return jdbc.update("DELETE FROM catalog.court_date_exceptions WHERE court_id = ? AND local_date = ?", court, date) == 1;
    }

    @Override
    public boolean changeZone(UUID venue, String zone) {
        return jdbc.update("""
            UPDATE catalog.venues SET time_zone = ?, version = version + 1, submitted_version = NULL,
                approval_state = CASE WHEN approval_state = 'APPROVED' THEN 'NOT_SUBMITTED' ELSE approval_state END,
                updated_at = greatest(updated_at, now())
            WHERE id = ? AND publication_state <> 'PUBLISHED' AND approval_state NOT IN ('IN_REVIEW', 'SUSPENDED')
              AND NOT EXISTS (SELECT 1 FROM catalog.venue_schedules WHERE venue_id = ?)
              AND NOT EXISTS (SELECT 1 FROM catalog.venue_date_exceptions WHERE venue_id = ?)
              AND NOT EXISTS (SELECT 1 FROM catalog.venue_closures WHERE venue_id = ?)
            """, zone, venue, venue, venue, venue) == 1;
    }

    @Override
    public boolean addClosure(UUID venue, Closure closure) {
        return jdbc.update("""
            INSERT INTO catalog.venue_closures (id, venue_id, court_id, starts_at, ends_at, reason)
            VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
            """, closure.id(), venue, closure.courtId(), utc(closure.startsAt()), utc(closure.endsAt()), closure.reason()) == 1;
    }

    @Override
    public List<Closure> closures(UUID venue, Instant from, Instant to) {
        return jdbc.query("""
            SELECT id, court_id, starts_at, ends_at, reason FROM catalog.venue_closures
            WHERE venue_id = ? AND cancelled_at IS NULL AND starts_at < ? AND ends_at > ? ORDER BY starts_at, id
            """, (row, index) -> new Closure(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
            row.getObject(3, OffsetDateTime.class).toInstant(), row.getObject(4, OffsetDateTime.class).toInstant(),
            row.getString(5)), venue, utc(to), utc(from));
    }

    @Override
    public Optional<Closure> cancelClosure(UUID venue, UUID closure) {
        return jdbc.query("""
            UPDATE catalog.venue_closures SET cancelled_at = now()
            WHERE venue_id = ? AND id = ? AND cancelled_at IS NULL
            RETURNING id, court_id, starts_at, ends_at, reason
            """, (row, index) -> new Closure(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
                row.getObject(3, OffsetDateTime.class).toInstant(), row.getObject(4, OffsetDateTime.class).toInstant(),
                row.getString(5)), venue, closure).stream().findFirst();
    }

    @Override
    public boolean hasClosure(UUID venue, UUID closure) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM catalog.venue_closures WHERE venue_id = ? AND id = ?)
            """, Boolean.class, venue, closure));
    }

    private static OffsetDateTime utc(Instant instant) { return instant.atOffset(ZoneOffset.UTC); }
}
