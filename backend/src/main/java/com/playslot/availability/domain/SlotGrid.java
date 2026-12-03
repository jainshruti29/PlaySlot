package com.playslot.availability.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

public final class SlotGrid {

    private SlotGrid() {}

    public record Window(int startMinute, int endMinute) {
        boolean contains(int minute) {
            return minute >= startMinute && minute < endMinute;
        }
    }

    public record Interval(Instant start, Instant end) {
        public boolean overlaps(Interval other) {
            return start.isBefore(other.end) && other.start.isBefore(end);
        }

        public boolean contains(Interval other) {
            return !other.start.isBefore(start) && !other.end.isAfter(end);
        }
    }

    public static List<Interval> cells(LocalDate date, ZoneId zone, int durationMinutes, List<Window> windows,
                                       List<Interval> closures, Instant now) {
        if (durationMinutes != 15 && durationMinutes != 30 && durationMinutes != 60) {
            throw new IllegalArgumentException("Slot duration must be 15, 30 or 60 minutes");
        }
        Instant start = date.atStartOfDay(zone).toInstant();
        Instant end = date.plusDays(1).atStartOfDay(zone).toInstant();
        if (!start.isBefore(end) || windows.isEmpty()) {
            return List.of();
        }
        var opening = openingIntervals(date, zone, windows);
        var result = new ArrayList<Interval>();
        var duration = Duration.ofMinutes(durationMinutes);
        for (Instant cellStart = start, cellEnd = start.plus(duration);
             !cellEnd.isAfter(end); cellStart = cellEnd, cellEnd = cellEnd.plus(duration)) {
            var cell = new Interval(cellStart, cellEnd);
            if (cellStart.isAfter(now) && opening.stream().anyMatch(interval -> interval.contains(cell))
                && closures.stream().noneMatch(interval -> interval.overlaps(cell))) {
                result.add(cell);
            }
        }
        return List.copyOf(result);
    }

    public static List<Interval> openingIntervals(LocalDate date, ZoneId zone, List<Window> windows) {
        Instant start = date.atStartOfDay(zone).toInstant();
        Instant end = date.plusDays(1).atStartOfDay(zone).toInstant();
        if (!start.isBefore(end) || windows.isEmpty()) {
            return List.of();
        }
        var cuts = new TreeSet<Instant>(List.of(start, end));
        var rules = zone.getRules();
        for (var transition = rules.nextTransition(start);
             transition != null && transition.getInstant().isBefore(end);
             transition = rules.nextTransition(transition.getInstant())) {
            cuts.add(transition.getInstant());
        }
        for (var window : windows) {
            for (int minute : new int[] {window.startMinute(), window.endMinute()}) {
                var local = date.atStartOfDay().plusMinutes(minute);
                for (var offset : rules.getValidOffsets(local)) {
                    Instant boundary = local.toInstant(offset);
                    if (boundary.isAfter(start) && boundary.isBefore(end)) {
                        cuts.add(boundary);
                    }
                }
            }
        }
        var opening = new ArrayList<Interval>();
        Instant previous = cuts.pollFirst();
        for (Instant current : cuts) {
            var local = previous.atZone(zone);
            int minute = (int) ChronoUnit.MINUTES.between(date.atStartOfDay(), local.toLocalDateTime());
            if (windows.stream().anyMatch(window -> window.contains(minute))) {
                if (!opening.isEmpty() && opening.getLast().end.equals(previous)) {
                    previous = opening.removeLast().start;
                }
                opening.add(new Interval(previous, current));
            }
            previous = current;
        }
        return opening;
    }
}
