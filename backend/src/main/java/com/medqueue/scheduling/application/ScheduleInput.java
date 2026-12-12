package com.medqueue.scheduling.application;

import java.time.*;

public final class ScheduleInput {
    private ScheduleInput() {}
    public static String name(String raw) {
        if (raw == null || raw.length() > 100 || raw.codePoints().anyMatch(c -> Character.isISOControl(c) || c >= 0xd800 && c <= 0xdfff))
            throw new IllegalArgumentException();
        String value = raw.strip();
        if (value.isBlank() || value.codePoints().allMatch(Character::isSpaceChar)) throw new IllegalArgumentException();
        return value;
    }
    public static int minutes(int value) {
        if (value < 5 || value > 120) throw new IllegalArgumentException();
        return value;
    }
    public static OffsetDateTime timestamp(String raw) {
        if (raw == null) throw new IllegalArgumentException();
        try { return OffsetDateTime.parse(raw); }
        catch (DateTimeException e) { throw new IllegalArgumentException(); }
    }
    public static LocalDate date(String raw) {
        if (raw == null || !raw.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new IllegalArgumentException();
        try { return LocalDate.parse(raw); } catch (DateTimeException e) { throw new IllegalArgumentException(); }
    }
    public static void validate(OffsetDateTime start, OffsetDateTime end, int length, ZoneId zone, Instant now) {
        minutes(length);
        var duration = Duration.between(start, end);
        if (start.getSecond()!=0 || end.getSecond()!=0 || start.getNano()!=0 || end.getNano()!=0
                || !start.toInstant().isAfter(now) || start.toInstant().isAfter(now.plus(Duration.ofDays(90)))
                || duration.isNegative() || duration.isZero() || duration.compareTo(Duration.ofDays(1))>0
                || duration.getSeconds() % (length*60L)!=0
                || !start.atZoneSameInstant(zone).toLocalDate().equals(end.atZoneSameInstant(zone).toLocalDate()))
            throw new IllegalArgumentException();
    }
}
