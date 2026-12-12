package com.medqueue.scheduling.application;

import java.time.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScheduleInputTest {
    private static final Instant NOW=Instant.parse("2030-01-01T00:00:00Z");
    private static final ZoneId ZONE=ZoneId.of("Asia/Kolkata");
    private static final OffsetDateTime START=OffsetDateTime.parse("2030-01-02T09:00:00+05:30");
    @Test void acceptsCompleteFutureGrid() { assertDoesNotThrow(()->ScheduleInput.validate(START,START.plusHours(1),15,ZONE,NOW)); }
    @Test void rejectsNonDivisibleAndNonPositiveGrid() { assertThrows(IllegalArgumentException.class,()->ScheduleInput.validate(START,START.plusMinutes(61),15,ZONE,NOW));assertThrows(IllegalArgumentException.class,()->ScheduleInput.validate(START,START,15,ZONE,NOW)); }
    @Test void rejectsLocalMidnightAndOutsidePublicationWindow() { var late=START.withHour(23);assertThrows(IllegalArgumentException.class,()->ScheduleInput.validate(late,late.plusHours(1),15,ZONE,NOW));assertThrows(IllegalArgumentException.class,()->ScheduleInput.validate(START.plusDays(100),START.plusDays(100).plusHours(1),15,ZONE,NOW)); }
    @Test void rejectsPastAndFractionalMinutes() { assertThrows(IllegalArgumentException.class,()->ScheduleInput.validate(START.minusDays(3),START.minusDays(3).plusHours(1),15,ZONE,NOW));assertThrows(IllegalArgumentException.class,()->ScheduleInput.validate(START.plusSeconds(1),START.plusHours(1).plusSeconds(1),15,ZONE,NOW)); }
    @Test void validatesInputWithoutLenientNormalization() { assertEquals("Medicine",ScheduleInput.name(" Medicine "));assertThrows(IllegalArgumentException.class,()->ScheduleInput.name(String.valueOf((char)0)));assertThrows(IllegalArgumentException.class,()->ScheduleInput.minutes(4));assertThrows(IllegalArgumentException.class,()->ScheduleInput.date("2030-02-30"));assertThrows(IllegalArgumentException.class,()->ScheduleInput.timestamp("2030-01-02T09:00:00")); }
}
