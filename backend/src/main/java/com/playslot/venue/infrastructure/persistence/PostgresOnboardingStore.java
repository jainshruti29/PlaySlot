package com.playslot.venue.infrastructure.persistence;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

import com.playslot.venue.application.port.out.OnboardingStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PostgresOnboardingStore implements OnboardingStore {
    private final JdbcTemplate jdbc;

    PostgresOnboardingStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean apply(UUID userId) {
        return jdbc.update("""
            INSERT INTO venue.owner_applications (user_id, status, submitted_at)
            VALUES (?, 'PENDING', now()) ON CONFLICT (user_id) DO NOTHING
            """, userId) == 1;
    }

    @Override
    public Optional<String> application(UUID userId, boolean lock) {
        return jdbc.query("SELECT status FROM venue.owner_applications WHERE user_id = ?" + (lock ? " FOR UPDATE" : ""),
            (row, index) -> row.getString(1), userId).stream().findFirst();
    }

    @Override
    public void decideApplication(UUID userId, UUID reviewer, String status) {
        jdbc.update("""
            UPDATE venue.owner_applications SET status = ?, decided_by = ?, decided_at = greatest(submitted_at, now())
            WHERE user_id = ?
            """, status, reviewer, userId);
    }

    @Override
    public boolean reviewer(UUID userId) {
        return !jdbc.queryForList("SELECT user_id FROM venue.onboarding_reviewers WHERE user_id = ? FOR SHARE",
            UUID.class, userId).isEmpty();
    }

    @Override
    public Optional<String> membership(UUID venueId, UUID userId) {
        return membership(venueId, userId, " FOR SHARE");
    }

    @Override
    public Optional<String> currentMembership(UUID venueId, UUID userId) {
        return membership(venueId, userId, "");
    }

    private Optional<String> membership(UUID venueId, UUID userId, String lockClause) {
        return jdbc.query("""
            SELECT venue_role FROM venue.venue_memberships
            WHERE venue_id = ? AND user_id = ? AND revoked_at IS NULL
            """ + lockClause, (row, index) -> row.getString(1), venueId, userId).stream().findFirst();
    }

    @Override
    public void addOwner(UUID venueId, UUID userId) {
        jdbc.update("""
            INSERT INTO venue.venue_memberships (venue_id, user_id, venue_role, granted_by, created_at, updated_at)
            VALUES (?, ?, 'OWNER', ?, now(), now())
            """, venueId, userId, userId);
    }

    @Override
    public List<UUID> venuesFor(UUID userId) {
        return jdbc.queryForList("""
            SELECT venue_id FROM venue.venue_memberships WHERE user_id = ? AND revoked_at IS NULL ORDER BY venue_id
            """, UUID.class, userId);
    }

    @Override
    public void audit(UUID actor, UUID applicant, UUID venue, String action, String reason) {
        jdbc.update("""
            INSERT INTO venue.onboarding_audit (actor_id, applicant_id, venue_id, action, reason_code, recorded_at)
            VALUES (?, ?, ?, ?, ?, now())
            """, actor, applicant, venue, action, reason);
    }

    @Override
    public void auditSchedule(UUID actor, UUID venue, String action, String changeJson) {
        jdbc.update("""
            INSERT INTO venue.onboarding_audit (actor_id, venue_id, action, recorded_at, schedule_change)
            VALUES (?, ?, ?, now(), CAST(? AS jsonb))
            """, actor, venue, action, changeJson);
    }

    @Override
    public boolean reserve(UUID actor, String operation, String key, byte[] hash) {
        return jdbc.update("""
            INSERT INTO venue.onboarding_commands (actor_id, operation, command_key, request_hash)
            VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING
            """, actor, operation, key, hash) == 1;
    }

    @Override
    public Optional<String> response(UUID actor, String operation, String key, byte[] hash) {
        return jdbc.query("""
            SELECT response::text FROM venue.onboarding_commands
            WHERE actor_id = ? AND operation = ? AND command_key = ? AND request_hash = ?
            """, (row, index) -> row.getString(1), actor, operation, key, hash).stream().findFirst();
    }

    @Override
    public void saveResponse(UUID actor, String operation, String key, String response) {
        jdbc.update("""
            UPDATE venue.onboarding_commands SET response = CAST(? AS jsonb)
            WHERE actor_id = ? AND operation = ? AND command_key = ?
            """, response, actor, operation, key);
    }
}
