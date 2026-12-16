package net.thevpc.nuts.time;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class NCronTest {

    @Test
    public void parsesClassicExpression() {
        NCron cron = NCron.parse("0 3 * * *");

        assertFalse(cron.hasSeconds());
        assertEquals("0 3 * * *", cron.expression());
        assertTrue(cron.matches(LocalDateTime.of(2026, 1, 1, 3, 0)));
        assertFalse(cron.matches(LocalDateTime.of(2026, 1, 1, 3, 1)));
        assertFalse(cron.matches(LocalDateTime.of(2026, 1, 1, 4, 0)));
    }

    @Test
    public void acceptsValidExpressions() {
        String[] valid = {
                "* * * * *",
                "0 3 * * *",
                "*/15 9-17 * * MON-FRI",
                "0 0 1 JAN *",
                "5/10 * * * *",
                "0 0 * * 7",
                "0 0 ? * MON",
                "0 0 1,15 * *",
                "0 0 1 jan-mar *",
                "@daily",
                "@hourly",
                "@weekly",
                "@monthly",
                "@yearly",
                "@annually",
                "@midnight",
                "*/30 * * * * *"
        };
        for (String expression : valid) {
            assertTrue(NCron.isValid(expression), expression);
        }
    }

    @Test
    public void rejectsInvalidExpressions() {
        String[] invalid = {
                "",
                "   ",
                "* * * *",
                "* * * * * * *",
                "60 * * * *",
                "* 24 * * *",
                "* * 0 * *",
                "* * 32 * *",
                "* * * 13 *",
                "* * * * 8",
                "*/0 * * * *",
                "5-1 * * * *",
                "* * * * MON-",
                "wat * * * *",
                "* * * * * L",
                "* * L * *",
                "* * * * *#",
                "@nope"
        };
        for (String expression : invalid) {
            assertFalse(NCron.isValid(expression), expression);
        }
    }

    @Test
    public void errorMessagesNameTheOffendingField() {
        IllegalArgumentException minute = assertThrows(IllegalArgumentException.class,
                () -> NCron.parse("61 * * * *"));
        assertTrue(minute.getMessage().contains("minute"), minute.getMessage());
        assertTrue(minute.getMessage().contains("61"), minute.getMessage());

        IllegalArgumentException fields = assertThrows(IllegalArgumentException.class,
                () -> NCron.parse("* * * *"));
        assertTrue(fields.getMessage().contains("5 or 6 fields"), fields.getMessage());
    }

    @Test
    public void dayOfWeekAcceptsNamesAndSundaySeven() {
        NCron named = NCron.parse("0 0 * * MON-FRI");
        assertTrue(named.matches(LocalDateTime.of(2026, 3, 2, 0, 0)));   // Monday
        assertTrue(named.matches(LocalDateTime.of(2026, 3, 6, 0, 0)));   // Friday
        assertFalse(named.matches(LocalDateTime.of(2026, 3, 7, 0, 0)));  // Saturday

        NCron sunday = NCron.parse("0 0 * * 7");
        assertTrue(sunday.matches(LocalDateTime.of(2026, 3, 1, 0, 0)));  // Sunday
        assertTrue(sunday.matches(LocalDateTime.of(2026, 3, 8, 0, 0)));  // Sunday
        assertFalse(sunday.matches(LocalDateTime.of(2026, 3, 2, 0, 0))); // Monday
    }

    @Test
    public void dayOfMonthAndWeekAreOredWhenBothRestricted() {
        NCron cron = NCron.parse("0 0 13 * FRI");

        assertTrue(cron.matches(LocalDateTime.of(2026, 3, 13, 0, 0)));  // Friday 13th
        assertTrue(cron.matches(LocalDateTime.of(2026, 3, 6, 0, 0)));   // a Friday
        assertTrue(cron.matches(LocalDateTime.of(2026, 4, 13, 0, 0)));  // the 13th (Monday)
        assertFalse(cron.matches(LocalDateTime.of(2026, 4, 14, 0, 0))); // neither
    }

    @Test
    public void dayFieldsAreAndedWhenOnlyOneIsRestricted() {
        NCron cron = NCron.parse("0 0 13 * ?");
        assertTrue(cron.matches(LocalDateTime.of(2026, 4, 13, 0, 0)));
        assertFalse(cron.matches(LocalDateTime.of(2026, 4, 14, 0, 0)));
    }

    @Test
    public void secondsFieldIsHonoured() {
        NCron cron = NCron.parse("30 * * * * *");

        assertTrue(cron.hasSeconds());
        assertTrue(cron.matches(LocalDateTime.of(2026, 1, 1, 10, 5, 30)));
        assertFalse(cron.matches(LocalDateTime.of(2026, 1, 1, 10, 5, 31)));
    }

    @Test
    public void nextAfterWalksFieldsEfficiently() {
        assertEquals(Instant.parse("2026-01-02T03:00:00Z"),
                NCron.parse("0 3 * * *")
                        .nextAfter(Instant.parse("2026-01-01T04:00:00Z"), ZoneOffset.UTC));
        assertEquals(Instant.parse("2026-01-01T10:15:00Z"),
                NCron.parse("*/15 * * * *")
                        .nextAfter(Instant.parse("2026-01-01T10:07:00Z"), ZoneOffset.UTC));
        assertEquals(Instant.parse("2026-01-01T10:00:10Z"),
                NCron.parse("*/10 * * * * *")
                        .nextAfter(Instant.parse("2026-01-01T10:00:05Z"), ZoneOffset.UTC));
    }

    @Test
    public void nextAfterHandlesLeapDay() {
        assertEquals(Instant.parse("2028-02-29T00:00:00Z"),
                NCron.parse("0 0 29 2 *")
                        .nextAfter(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    public void macrosExpandToClassicExpressions() {
        NCron weekly = NCron.parse("@weekly");
        assertTrue(weekly.matches(LocalDateTime.of(2026, 3, 1, 0, 0)));   // Sunday
        assertFalse(weekly.matches(LocalDateTime.of(2026, 3, 2, 0, 0)));  // Monday

        NCron hourly = NCron.parse("@hourly");
        assertTrue(hourly.matches(LocalDateTime.of(2026, 3, 1, 12, 0)));
        assertFalse(hourly.matches(LocalDateTime.of(2026, 3, 1, 12, 1)));
    }
}
