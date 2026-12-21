package com.playslot.pricing.infrastructure;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;

import com.playslot.pricing.application.port.in.PricingRules.Peak;
import com.playslot.pricing.application.port.in.PricingRules.CourtSport;
import com.playslot.pricing.application.port.in.PricingRules.Rates;
import com.playslot.pricing.application.port.in.PricingRules.Revision;
import com.playslot.pricing.application.port.out.CourtRates;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
class PostgresCourtRates implements CourtRates {

    private static final String SELECT = """
        SELECT r.id, r.court_id, r.sport_id, r.effective_from, r.duration_minutes, r.base_paise, r.weekday_paise, r.weekend_paise,
               p.iso_weekday, p.start_minute, p.end_minute, p.price_paise
        FROM pricing.court_rate_revisions r
        LEFT JOIN pricing.court_peak_rates p ON p.revision_id = r.id
        WHERE true
        """;
    private static final String ORDER = " ORDER BY r.effective_from DESC, p.iso_weekday, p.start_minute";
    private final NamedParameterJdbcTemplate jdbc;

    PostgresCourtRates(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Revision> find(UUID courtId, UUID sportId, LocalDate effectiveFrom) {
        return read(" AND r.court_id = :court AND r.sport_id = :sport AND r.effective_from = :day",
            scope(courtId, sportId).addValue("day", effectiveFrom))
            .stream().findFirst();
    }

    @Override
    public List<Revision> effective(UUID courtId, UUID sportId, LocalDate firstDate, LocalDate lastDate) {
        return read("""
             AND r.court_id = :court AND r.sport_id = :sport
             AND r.effective_from <= :lastDay AND r.effective_from >= coalesce((
                 SELECT max(effective_from) FROM pricing.court_rate_revisions
                 WHERE court_id = :court AND sport_id = :sport AND effective_from <= :firstDay
             ), :firstDay)
            """, scope(courtId, sportId).addValue("firstDay", firstDate).addValue("lastDay", lastDate));
    }

    @Override
    public Map<CourtSport, List<Revision>> effective(
        List<UUID> courts, List<UUID> sports, LocalDate firstDate, LocalDate lastDate) {
        return readGrouped("""
            AND r.court_id IN (:courts) AND r.sport_id IN (:sports)
            AND r.effective_from <= :lastDay AND r.effective_from >= coalesce((
                SELECT max(prior.effective_from) FROM pricing.court_rate_revisions prior
                WHERE prior.court_id = r.court_id AND prior.sport_id = r.sport_id
                    AND prior.effective_from <= :firstDay
            ), :firstDay)
            """, new MapSqlParameterSource().addValue("courts", courts).addValue("sports", sports)
                .addValue("firstDay", firstDate).addValue("lastDay", lastDate));
    }

    @Override
    public boolean insert(UUID courtId, UUID sportId, Revision revision) {
        var rates = revision.rates();
        int inserted = jdbc.update("""
            INSERT INTO pricing.court_rate_revisions (id, court_id, sport_id, effective_from, duration_minutes,
                base_paise, weekday_paise, weekend_paise)
            VALUES (:id, :court, :sport, :day, :duration, :base, :weekday, :weekend)
            ON CONFLICT (court_id, sport_id, effective_from) DO NOTHING
            """, scope(courtId, sportId).addValue("id", revision.id()).addValue("day", revision.effectiveFrom())
                .addValue("duration", rates.durationMinutes()).addValue("base", rates.basePaise())
                .addValue("weekday", rates.weekdayPaise()).addValue("weekend", rates.weekendPaise()));
        if (inserted == 0) {
            return false;
        }
        var peaks = rates.peaks().stream().map(peak -> new MapSqlParameterSource()
            .addValue("id", revision.id()).addValue("day", peak.isoWeekday()).addValue("start", peak.startMinute())
            .addValue("end", peak.endMinute()).addValue("price", peak.pricePaise())).toArray(MapSqlParameterSource[]::new);
        jdbc.batchUpdate("""
            INSERT INTO pricing.court_peak_rates (revision_id, iso_weekday, start_minute, end_minute, price_paise)
            VALUES (:id, :day, :start, :end, :price)
            """, peaks);
        return true;
    }

    private List<Revision> read(String filter, MapSqlParameterSource parameters) {
        return readGrouped(filter, parameters).getOrDefault(
            new CourtSport((UUID) parameters.getValue("court"), (UUID) parameters.getValue("sport")), List.of());
    }

    private Map<CourtSport, List<Revision>> readGrouped(String filter, MapSqlParameterSource parameters) {
        return jdbc.query(SELECT + filter + ORDER, parameters, rows -> {
            var groups = new HashMap<CourtSport, Map<UUID, Revision>>();
            while (rows.next()) {
                var key = new CourtSport(rows.getObject("court_id", UUID.class), rows.getObject("sport_id", UUID.class));
                var revisions = groups.computeIfAbsent(key, ignored -> new LinkedHashMap<>());
                UUID id = rows.getObject("id", UUID.class);
                var revision = revisions.get(id);
                if (revision == null) {
                    revision = new Revision(id, rows.getObject("effective_from", LocalDate.class),
                        new Rates(rows.getInt("duration_minutes"), rows.getLong("base_paise"),
                            rows.getObject("weekday_paise", Long.class), rows.getObject("weekend_paise", Long.class),
                            new ArrayList<>()));
                    revisions.put(id, revision);
                }
                if (rows.getObject("iso_weekday") != null) {
                    revision.rates().peaks().add(new Peak(rows.getInt("iso_weekday"), rows.getInt("start_minute"),
                        rows.getInt("end_minute"), rows.getLong("price_paise")));
                }
            }
            var result = new HashMap<CourtSport, List<Revision>>();
            groups.forEach((key, revisions) -> result.put(key, revisions.values().stream().map(revision -> {
                    var rates = revision.rates();
                    return new Revision(revision.id(), revision.effectiveFrom(),
                        new Rates(rates.durationMinutes(), rates.basePaise(), rates.weekdayPaise(), rates.weekendPaise(),
                            List.copyOf(rates.peaks())));
                }).toList()));
            return result;
        });
    }

    private static MapSqlParameterSource scope(UUID court, UUID sport) {
        return new MapSqlParameterSource().addValue("court", court).addValue("sport", sport);
    }
}
