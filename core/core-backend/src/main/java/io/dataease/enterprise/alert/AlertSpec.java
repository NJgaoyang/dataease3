package io.dataease.enterprise.alert;

import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;

public record AlertSpec(String name, String chartId, String metricId, String dateId, String groupId,
                        Period period, Condition condition, BigDecimal threshold, int consecutive,
                        String time, String channelId, boolean recovery) {
    public enum Period { TODAY, YESTERDAY, WEEK, MONTH, LAST_WEEKDAY, ALL }
    public enum Condition { ABOVE, BELOW, RISE, FALL, EMPTY }
    record Window(LocalDate start, LocalDate end) {
        String label() {
            if (start == null) return "全部时间";
            return start.equals(end) ? start.toString() : start + " 至 " + end;
        }
    }

    void validate() {
        check(name != null && !name.isBlank() && name.length() <= 80 && name.chars().noneMatch(Character::isISOControl));
        check(period != null && condition != null && consecutive >= 1 && consecutive <= 7);
        check(time != null && time.matches("([01][0-9]|2[0-3]):[0-5][0-9]"));
        id(chartId);
        id(channelId);
        if (!"-1".equals(metricId)) id(metricId);
        check(groupId == null || groupId.length() <= 19);
        check(dateId == null || dateId.length() <= 19);
        if (grouped()) id(groupId);
        if (period == Period.ALL) check(!relative() && consecutive == 1);
        else id(dateId);
        if (condition == Condition.EMPTY) check(!grouped() && (threshold == null || threshold.signum() == 0));
        else check(threshold != null && threshold.scale() >= -12 && threshold.scale() <= 12
                && threshold.precision() <= 24 && (!relative() || threshold.signum() >= 0));
        if (period == Period.LAST_WEEKDAY) check(relative());
    }

    static Long id(String value) {
        check(value != null && value.matches("[1-9][0-9]{0,18}"));
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException ex) {
            throw invalid();
        }
    }

    static DEException invalid() {
        return DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
    }

    static void check(boolean valid) {
        if (!valid) throw invalid();
    }

    boolean grouped() { return groupId != null && !groupId.isBlank(); }
    boolean relative() { return condition == Condition.RISE || condition == Condition.FALL; }

    Window window(LocalDate today, int offset) {
        return switch (period) {
            case ALL -> new Window(null, null);
            case WEEK -> {
                LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(offset + 1);
                yield new Window(monday, monday.plusDays(6));
            }
            case MONTH -> {
                LocalDate first = today.withDayOfMonth(1).minusMonths(offset + 1);
                yield new Window(first, first.plusMonths(1).minusDays(1));
            }
            default -> {
                LocalDate date = today.minusDays((period == Period.TODAY ? 0 : 1) + offset);
                yield new Window(date, date);
            }
        };
    }

    java.time.ZonedDateTime scheduledToday(java.time.ZonedDateTime now) {
        return now.toLocalDate().atTime(LocalTime.parse(time)).atZone(now.getZone());
    }

    long next(java.time.ZonedDateTime now) {
        var at = scheduledToday(now);
        return (at.isAfter(now) ? at : at.plusDays(1)).toInstant().toEpochMilli();
    }
}
