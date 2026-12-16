package net.thevpc.nuts.time;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Cron expression parser, validator and matcher.
 * <p>
 * Supports the classic five field syntax ({@code minute hour day-of-month month
 * day-of-week}) and, when six fields are given, an optional leading seconds
 * field. Each field accepts:
 * <ul>
 *     <li>{@code *} (any value) and {@code ?} (any value, day fields only);</li>
 *     <li>single values: {@code 5}, {@code MON}, {@code JAN};</li>
 *     <li>ranges: {@code 1-5}, {@code MON-FRI};</li>
 *     <li>lists: {@code 1,15,30};</li>
 *     <li>steps: <code>&#42;/15</code>, <code>0-30/10</code>, <code>5/10</code>
 *     (starting at 5);</li>
 *     <li>the macros {@code @yearly}, {@code @annually}, {@code @monthly},
 *     {@code @weekly}, {@code @daily}, {@code @midnight}, {@code @hourly}.</li>
 * </ul>
 * Day of week accepts {@code 0} or {@code 7} for Sunday, {@code 1} for Monday,
 * and the names {@code SUN}..{@code SAT}. When both day-of-month and day-of-week
 * are restricted the classic cron OR semantics apply; otherwise they are ANDed.
 * <p>
 * Unsupported Quartz style extensions ({@code L}, {@code W}, {@code #}) are
 * rejected with a clear message rather than silently ignored.
 *
 * @author thevpc
 * @since 1.2.0
 */
public final class NCron {

    private static final Map<String, Integer> MONTH_NAMES = names(
            "JAN", 1, "FEB", 2, "MAR", 3, "APR", 4, "MAY", 5, "JUN", 6,
            "JUL", 7, "AUG", 8, "SEP", 9, "OCT", 10, "NOV", 11, "DEC", 12);

    private static final Map<String, Integer> DAY_NAMES = names(
            "SUN", 0, "MON", 1, "TUE", 2, "WED", 3, "THU", 4, "FRI", 5, "SAT", 6);

    private final String expression;
    private final boolean hasSeconds;
    private final boolean dayOfMonthRestricted;
    private final boolean dayOfWeekRestricted;
    private final Field seconds;
    private final Field minutes;
    private final Field hours;
    private final Field daysOfMonth;
    private final Field months;
    private final Field daysOfWeek;

    private NCron(String expression, Field seconds, Field minutes, Field hours,
                  Field daysOfMonth, Field months, Field daysOfWeek) {
        this.expression = expression;
        this.seconds = seconds;
        this.hasSeconds = seconds != null;
        this.minutes = minutes;
        this.hours = hours;
        this.daysOfMonth = daysOfMonth;
        this.months = months;
        this.daysOfWeek = daysOfWeek;
        this.dayOfMonthRestricted = !daysOfMonth.unrestricted;
        this.dayOfWeekRestricted = !daysOfWeek.unrestricted;
    }

    /**
     * Parses a cron expression.
     *
     * @param expression cron expression
     * @return parsed expression
     * @throws IllegalArgumentException when the expression is invalid
     */
    public static NCron of(String expression) {
        return parse(expression);
    }

    /**
     * Parses a cron expression.
     *
     * @param expression cron expression
     * @return parsed expression
     * @throws IllegalArgumentException when the expression is invalid
     */
    public static NCron parse(String expression) {
        if (expression == null || expression.trim().isEmpty()) {
            throw new IllegalArgumentException("invalid cron expression: expression is required");
        }
        String normalized = expandMacro(expression.trim());
        String[] parts = normalized.trim().split("\\s+");
        if (parts.length != 5 && parts.length != 6) {
            throw error(expression, "expected 5 or 6 fields but found " + parts.length);
        }
        try {
            int index = 0;
            Field seconds = null;
            if (parts.length == 6) {
                seconds = parseField(parts[index++], "second", 0, 59, null, false);
            }
            Field minutes = parseField(parts[index++], "minute", 0, 59, null, false);
            Field hours = parseField(parts[index++], "hour", 0, 23, null, false);
            Field daysOfMonth = parseField(parts[index++], "day-of-month", 1, 31, null, true);
            Field months = parseField(parts[index++], "month", 1, 12, MONTH_NAMES, false);
            Field daysOfWeek = parseField(parts[index], "day-of-week", 0, 7, DAY_NAMES, true);
            return new NCron(expression.trim(), seconds, minutes, hours,
                    daysOfMonth, months, daysOfWeek);
        } catch (IllegalArgumentException ex) {
            throw error(expression, ex.getMessage());
        }
    }

    /**
     * Checks whether a cron expression is valid.
     *
     * @param expression cron expression
     * @return true when {@link #parse(String)} would succeed
     */
    public static boolean isValid(String expression) {
        try {
            parse(expression);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static IllegalArgumentException error(String expression, String detail) {
        return new IllegalArgumentException("invalid cron expression '" + expression + "': " + detail);
    }

    private static String expandMacro(String expression) {
        if (!expression.startsWith("@")) {
            return expression;
        }
        switch (expression.toLowerCase(Locale.ROOT)) {
            case "@yearly":
            case "@annually":
                return "0 0 1 1 *";
            case "@monthly":
                return "0 0 1 * *";
            case "@weekly":
                return "0 0 * * 0";
            case "@daily":
            case "@midnight":
                return "0 0 * * *";
            case "@hourly":
                return "0 * * * *";
            default:
                throw new IllegalArgumentException("invalid cron expression '" + expression
                        + "': unknown macro");
        }
    }

    private static Field parseField(String text, String name, int min, int max,
                                    Map<String, Integer> names, boolean allowQuestion) {
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " field is empty");
        }
        boolean unrestricted = trimmed.equals("*") || (allowQuestion && trimmed.equals("?"));
        boolean[] values = new boolean[max + 1];
        for (String item : trimmed.split(",", -1)) {
            String token = item.trim();
            if (token.isEmpty()) {
                throw new IllegalArgumentException(name + " field has an empty element");
            }
            if (token.equals("*") || token.equals("?")) {
                if (token.equals("?") && !allowQuestion) {
                    throw new IllegalArgumentException("'?' is only allowed for day fields");
                }
                for (int v = min; v <= max; v++) {
                    set(values, v, name, min, max);
                }
                continue;
            }
            if (token.indexOf('L') >= 0 || token.indexOf('W') >= 0 || token.indexOf('#') >= 0) {
                throw new IllegalArgumentException(name + " field does not support 'L', 'W' or '#'");
            }
            int step = 1;
            String base = token;
            int slash = token.indexOf('/');
            if (slash >= 0) {
                base = token.substring(0, slash).trim();
                String stepText = token.substring(slash + 1).trim();
                if (stepText.isEmpty()) {
                    throw new IllegalArgumentException(name + " field step is missing");
                }
                step = parseInt(stepText, name);
                if (step < 1) {
                    throw new IllegalArgumentException(name + " field step must be positive");
                }
                if (base.isEmpty()) {
                    throw new IllegalArgumentException(name + " field range is missing");
                }
            }
            int from;
            int to;
            int dash = base.indexOf('-');
            if (base.equals("*") || base.equals("?")) {
                if (base.equals("?") && !allowQuestion) {
                    throw new IllegalArgumentException("'?' is only allowed for day fields");
                }
                from = min;
                to = max;
            } else if (dash > 0) {
                from = valueOf(base.substring(0, dash), name, names, min, max);
                to = valueOf(base.substring(dash + 1), name, names, min, max);
                if (from > to) {
                    throw new IllegalArgumentException(name + " field range "
                            + base + " is descending (wrap-around ranges are not supported,"
                            + " use a comma list)");
                }
            } else {
                from = valueOf(base, name, names, min, max);
                to = slash >= 0 ? max : from;
            }
            for (int v = from; v <= to; v += step) {
                set(values, v, name, min, max);
            }
        }
        Field field = new Field(values, unrestricted);
        return field;
    }

    private static void set(boolean[] values, int value, String name, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " value " + value
                    + " out of range " + min + "-" + max);
        }
        int normalized = value;
        if ("day-of-week".equals(name) && normalized == 7) {
            normalized = 0;
        }
        values[normalized] = true;
    }

    private static int parseInt(String text, String name) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(name + " field has an invalid number '" + text + "'");
        }
    }

    private static int valueOf(String text, String name, Map<String, Integer> names,
                               int min, int max) {
        String token = text.trim().toUpperCase(Locale.ROOT);
        if (token.isEmpty()) {
            throw new IllegalArgumentException(name + " field has an empty value");
        }
        if (names != null) {
            Integer named = names.get(token);
            if (named != null) {
                return named;
            }
        }
        int value = parseInt(token, name);
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " value " + value
                    + " out of range " + min + "-" + max);
        }
        return value;
    }

    /**
     * Original (trimmed) expression.
     *
     * @return expression
     */
    public String expression() {
        return expression;
    }

    /**
     * True when the expression carries a leading seconds field.
     *
     * @return true for six field expressions
     */
    public boolean hasSeconds() {
        return hasSeconds;
    }

    /**
     * Checks that the given date/time matches the expression. When the
     * expression has no seconds field the second value is ignored.
     *
     * @param dateTime date/time to test
     * @return true on match
     */
    public boolean matches(LocalDateTime dateTime) {
        if (dateTime == null) {
            return false;
        }
        if (!minutes.contains(dateTime.getMinute())
                || !hours.contains(dateTime.getHour())
                || !months.contains(dateTime.getMonthValue())) {
            return false;
        }
        if (!dayMatches(dateTime.getDayOfMonth(), dateTime.getDayOfWeek().getValue())) {
            return false;
        }
        return !hasSeconds || seconds.contains(dateTime.getSecond());
    }

    /**
     * Checks that the given date/time matches the expression.
     *
     * @param dateTime date/time to test
     * @return true on match
     */
    public boolean matches(ZonedDateTime dateTime) {
        return dateTime != null && matches(dateTime.toLocalDateTime());
    }

    /**
     * Checks that the given instant matches the expression in the given zone.
     *
     * @param instant instant to test
     * @param zone    zone used to interpret the instant
     * @return true on match
     */
    public boolean matches(Instant instant, ZoneId zone) {
        return instant != null && matches(ZonedDateTime.ofInstant(instant, zone));
    }

    /**
     * Next matching instant strictly after {@code from}, in the given zone.
     *
     * @param from reference instant
     * @param zone zone used for the calendar fields
     * @return next matching instant
     * @throws IllegalArgumentException when nothing matches within five years
     */
    public Instant nextAfter(Instant from, ZoneId zone) {
        if (from == null) {
            throw new IllegalArgumentException("reference instant is required");
        }
        ZonedDateTime t = ZonedDateTime.ofInstant(from, zone);
        t = hasSeconds
                ? t.truncatedTo(ChronoUnit.SECONDS).plusSeconds(1)
                : t.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1);
        ZonedDateTime limit = t.plusYears(5);
        while (t.isBefore(limit)) {
            if (!months.contains(t.getMonthValue())) {
                t = t.toLocalDate().withDayOfMonth(1).atStartOfDay(zone).plusMonths(1);
                continue;
            }
            if (!dayMatches(t.getDayOfMonth(), t.getDayOfWeek().getValue())) {
                t = t.toLocalDate().plusDays(1).atStartOfDay(zone);
                continue;
            }
            if (!hours.contains(t.getHour())) {
                t = t.truncatedTo(ChronoUnit.HOURS).plusHours(1);
                continue;
            }
            if (!minutes.contains(t.getMinute())) {
                t = t.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1);
                continue;
            }
            if (hasSeconds && !seconds.contains(t.getSecond())) {
                t = t.truncatedTo(ChronoUnit.SECONDS).plusSeconds(1);
                continue;
            }
            return t.toInstant();
        }
        throw new IllegalArgumentException("cron expression '" + expression
                + "' has no occurrence within five years of " + from);
    }

    /**
     * Next matching instant strictly after {@code from}, in the system zone.
     *
     * @param from reference instant
     * @return next matching instant
     */
    public Instant nextAfter(Instant from) {
        return nextAfter(from, ZoneId.systemDefault());
    }

    private boolean dayMatches(int dayOfMonth, int javaDayOfWeek) {
        int cronDayOfWeek = javaDayOfWeek % 7;
        boolean dom = daysOfMonth.contains(dayOfMonth);
        boolean dow = daysOfWeek.contains(cronDayOfWeek);
        if (dayOfMonthRestricted && dayOfWeekRestricted) {
            return dom || dow;
        }
        return dom && dow;
    }

    @Override
    public String toString() {
        return expression;
    }

    private static Map<String, Integer> names(Object... entries) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            map.put((String) entries[i], (Integer) entries[i + 1]);
        }
        return map;
    }

    private static final class Field {

        private final boolean[] values;
        private final boolean unrestricted;

        private Field(boolean[] values, boolean unrestricted) {
            this.values = values;
            this.unrestricted = unrestricted;
        }

        private boolean contains(int value) {
            return value >= 0 && value < values.length && values[value];
        }
    }
}
