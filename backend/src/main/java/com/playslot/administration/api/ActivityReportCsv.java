package com.playslot.administration.api;

import java.text.Normalizer;

import com.playslot.administration.application.port.in.ReadActivityReport.Report;
import com.playslot.administration.application.port.in.ReadActivityReport.Totals;

final class ActivityReportCsv {
    private ActivityReportCsv() {}

    static String write(Report report) {
        var csv = new StringBuilder("row_type,from,until,time_zone,currency,venue_id,venue_name,court_id,court_name,"
            + "bookings,pending,confirmed,completed,cancelled,expired,booked_slots,bookable_slots,gross_paise,refunds,refunded_paise\r\n");
        String period = report.from() + "," + report.until() + "," + cell(report.timeZone()) + "," + report.currency();
        appendTotals(csv.append("TOTAL,").append(period).append(",,,,"), report.totals());
        for (var court : report.courts()) {
            appendTotals(csv.append("COURT,").append(period).append(',').append(court.venueId())
                .append(',').append(cell(court.venueName())).append(',').append(court.courtId())
                .append(',').append(cell(court.courtName())), court.totals());
        }
        return csv.toString();
    }

    private static void appendTotals(StringBuilder csv, Totals totals) {
        csv.append(',').append(totals.bookings()).append(',').append(totals.pending())
            .append(',').append(totals.confirmed()).append(',').append(totals.completed())
            .append(',').append(totals.cancelled()).append(',').append(totals.expired())
            .append(',').append(totals.bookedSlots()).append(',').append(totals.bookableSlots())
            .append(',').append(totals.grossPaise()).append(',').append(totals.refunds())
            .append(',').append(totals.refundedPaise()).append("\r\n");
    }

    static String cell(String value) {
        var normalized = Normalizer.normalize(value, Normalizer.Form.NFKC);
        boolean dangerous = normalized.startsWith("\t") || normalized.startsWith("\r") || normalized.startsWith("\n");
        int first = normalized.codePoints()
            .dropWhile(c -> Character.isWhitespace(c) || Character.isSpaceChar(c)
                || Character.isISOControl(c) || Character.getType(c) == Character.FORMAT)
            .findFirst().orElse(-1);
        dangerous |= first >= 0 && "=+-@".indexOf(first) >= 0;
        return "\"" + (dangerous ? "'" : "") + value.replace("\"", "\"\"") + "\"";
    }
}
