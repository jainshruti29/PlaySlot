package com.playslot.availability.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import com.playslot.availability.domain.SlotGrid.Interval;
import com.playslot.availability.domain.SlotGrid.Window;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SlotGridTest {

    private static final Instant BEFORE_FIXTURES = Instant.parse("2020-01-01T00:00:00Z");

    @Test
    void emitsDistinctElapsedCellsAcrossSpringAndFallClockChanges() {
        ZoneId zone = ZoneId.of("America/New_York");
        var windows = List.of(new Window(0, 1440));
        var spring = SlotGrid.cells(LocalDate.of(2027, 3, 14), zone, 60, windows, List.of(), BEFORE_FIXTURES);
        var fall = SlotGrid.cells(LocalDate.of(2027, 11, 7), zone, 60, windows, List.of(), BEFORE_FIXTURES);

        assertThat(spring).hasSize(23).allSatisfy(cell ->
            assertThat(Duration.between(cell.start(), cell.end())).isEqualTo(Duration.ofHours(1)));
        assertThat(fall).hasSize(25);
        assertThat(fall.stream().map(cell -> cell.start().atZone(zone))
            .filter(start -> start.toLocalTime().equals(LocalTime.of(1, 0))).map(start -> start.getOffset().getId()))
            .containsExactly("-04:00", "-05:00");
        assertThat(SlotGrid.cells(LocalDate.of(2011, 12, 30), ZoneId.of("Pacific/Apia"), 60,
            windows, List.of(), Instant.EPOCH)).isEmpty();
    }

    @Test
    void dropsPartialCellsAndBlocksOnlyIntervalsThatOverlapAClosure() {
        LocalDate date = LocalDate.of(2027, 1, 3);
        ZoneId zone = ZoneId.of("UTC");
        var windows = List.of(new Window(550, 600), new Window(600, 680));
        var closure = new Interval(Instant.parse("2027-01-03T10:00:00Z"),
            Instant.parse("2027-01-03T10:10:00Z"));

        assertThat(SlotGrid.cells(date, zone, 30, windows, List.of(closure), BEFORE_FIXTURES))
            .extracting(Interval::start)
            .containsExactly(Instant.parse("2027-01-03T09:30:00Z"), Instant.parse("2027-01-03T10:30:00Z"));
        assertThat(SlotGrid.cells(date, zone, 30, windows, List.of(closure), Instant.parse("2027-01-03T09:30:00Z")))
            .extracting(Interval::start).containsExactly(Instant.parse("2027-01-03T10:30:00Z"));
    }

    @Test
    void appliesACrossMidnightClosureWithoutBlockingAdjacentCells() {
        var date = LocalDate.of(2027, 1, 3);
        var zone = ZoneId.of("Asia/Kolkata");
        var midnight = date.plusDays(1).atStartOfDay(zone).toInstant();
        var closure = new Interval(midnight.minusSeconds(1800), midnight.plusSeconds(1800));
        var before = SlotGrid.cells(date, zone, 30, List.of(new Window(1380, 1440)),
            List.of(closure), BEFORE_FIXTURES);
        var after = SlotGrid.cells(date.plusDays(1), zone, 30, List.of(new Window(0, 60)),
            List.of(closure), BEFORE_FIXTURES);
        assertThat(before).containsExactly(new Interval(midnight.minusSeconds(3600), closure.start()));
        assertThat(after).containsExactly(new Interval(closure.end(), midnight.plusSeconds(3600)));
    }
}
