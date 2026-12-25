package io.dataease.enterprise.alert;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import static io.dataease.enterprise.alert.AlertSpec.*;

record AlertEvaluation(boolean matched, boolean complete, String detail) {
    interface Reader {
        Map<String, BigDecimal> read(Window period) throws Exception;
    }

    static AlertEvaluation evaluate(AlertSpec spec, LocalDate date, Reader reader) throws Exception {
        var samples = new HashMap<Integer, Map<String, BigDecimal>>();
        Set<String> matches = null;
        Map<String, String> details = new LinkedHashMap<>();
        boolean complete = true;
        int shift = spec.period() == Period.LAST_WEEKDAY ? 7 : 1;
        for (int i = 0; i < spec.consecutive(); i++) {
            if (!samples.containsKey(i)) samples.put(i, reader.read(spec.window(date, i)));
            var current = samples.get(i);
            var hits = new LinkedHashSet<String>();
            if (spec.condition() == Condition.EMPTY) {
                if (current.isEmpty()) hits.add("汇总");
                if (i == 0) details.put("汇总", current.isEmpty() ? "无数据" : "有数据");
            } else {
                if (spec.relative() && !samples.containsKey(i + shift)) {
                    samples.put(i + shift, reader.read(spec.window(date, i + shift)));
                }
                var previous = samples.get(i + shift);
                if (current.isEmpty() || spec.relative() && !current.keySet().equals(previous.keySet())) complete = false;
                for (var entry : current.entrySet()) {
                    var key = entry.getKey();
                    var value = entry.getValue();
                    var base = spec.relative() ? previous.get(key) : null;
                    if (value == null || spec.relative() && (base == null || base.signum() == 0)) {
                        complete = false;
                        continue;
                    }
                    String line = key + " " + format(value);
                    BigDecimal measured = value;
                    BigDecimal threshold = spec.threshold();
                    if (spec.relative()) {
                        measured = value.subtract(base).movePointRight(2);
                        threshold = threshold.multiply(base.abs());
                        line += "，对比值 " + format(base) + "，变化 " +
                                measured.divide(base.abs(), 2, RoundingMode.HALF_UP).toPlainString() + "%";
                    }
                    if (i == 0) details.put(key, line);
                    if (switch (spec.condition()) {
                        case ABOVE, RISE -> measured.compareTo(threshold) > 0;
                        case BELOW -> measured.compareTo(threshold) < 0;
                        case FALL -> measured.compareTo(threshold.negate()) < 0;
                        default -> false;
                    }) hits.add(key);
                }
            }
            if (matches == null) matches = hits;
            else matches.retainAll(hits);
        }
        boolean matched = matches != null && !matches.isEmpty();
        var keys = matched ? matches : details.keySet();
        String label = switch (spec.condition()) {
            case ABOVE -> "大于 " + spec.threshold();
            case BELOW -> "小于 " + spec.threshold();
            case RISE -> "上升超过 " + spec.threshold() + "%";
            case FALL -> "下降超过 " + spec.threshold() + "%";
            case EMPTY -> "无数据";
        };
        String range = spec.window(date, 0).label();
        if (spec.relative()) range += " 对比 " + spec.window(date, shift).label();
        StringBuilder text = new StringBuilder(range).append("\n条件 ").append(label);
        if (spec.consecutive() > 1) text.append("，连续 ").append(spec.consecutive()).append(" 期");
        if (spec.grouped()) text.append("，命中 ").append(matches.size()).append(" 组");
        if (!complete) text.append("\n部分数据缺失或对比基数为零，跳过相应判断");
        for (String key : keys.stream().limit(8).toList()) text.append("\n").append(details.get(key));
        return new AlertEvaluation(matched, complete, text.toString());
    }

    private static String format(BigDecimal number) {
        return number.round(MathContext.DECIMAL64).stripTrailingZeros().toPlainString();
    }
}
