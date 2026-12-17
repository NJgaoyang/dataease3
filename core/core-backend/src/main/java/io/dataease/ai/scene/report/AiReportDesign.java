package io.dataease.ai.scene.report;

import io.dataease.api.ai.conversation.AiReportPlan;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Finite visual design shared by text and screenshot generation. No CSS, URLs or executable objects. */
final class AiReportDesign {
    private AiReportDesign() {}
    static final int WIDTH = 72, HEIGHT = 48;

    static AiReportPlan.Design validate(AiReportPlan.Design design, List<AiReportPlan.Chart> charts) {
        if (design == null) return null; // Preserve legacy plan behavior.
        if (design.theme() == null || !Set.of("light", "dark").contains(design.theme()))
            throw invalid();
        var palette = design.palette();
        if (palette != null && (palette.isEmpty() || palette.size() > 8
                || palette.stream().anyMatch(c -> c == null || !c.matches("#[0-9a-fA-F]{6}"))))
            throw invalid();
        var unmatched = design.unmatched();
        if (unmatched != null && (unmatched.size() > 12 || unmatched.stream().anyMatch(text ->
                text == null || text.isBlank() || text.length() > 120
                        || text.codePoints().anyMatch(c -> Character.isISOControl(c) || c == '<' || c == '>'))))
            throw invalid();
        var positions = design.positions();
        if (positions == null || positions.isEmpty()) positions = auto(charts);
        if (positions.size() != charts.size()) throw invalid();
        for (int i = 0; i < positions.size(); i++) {
            var r = positions.get(i);
            if (r == null || r.x() < 0 || r.y() < 0 || r.width() < 8 || r.height() < 4
                    || r.x() > WIDTH - r.width() || r.y() > HEIGHT - r.height()
                    || Boolean.TRUE.equals(r.donut()) && !"pie".equals(charts.get(i).type()))
                throw invalid();
            for (int j = 0; j < i; j++) {
                var other = positions.get(j);
                if (r.x() < other.x() + other.width() && other.x() < r.x() + r.width()
                        && r.y() < other.y() + other.height() && other.y() < r.y() + r.height())
                    throw invalid();
            }
        }
        return new AiReportPlan.Design(design.theme(), palette == null ? null : List.copyOf(palette),
                List.copyOf(positions), unmatched == null ? List.of() : List.copyOf(unmatched),
                skin(design.skin(), "dark".equals(design.theme()), positions));
    }

    private static String color(String value, String fallback) {
        if (value == null) return fallback;
        if (!value.matches("#[0-9a-fA-F]{6}")) throw invalid();
        return value;
    }

    private static AiReportPlan.Skin skin(AiReportPlan.Skin input, boolean dark,
                                          List<AiReportPlan.Position> positions) {
        if (input == null) return null;
        var size = Objects.requireNonNullElse(input.titleSize(), 16);
        var radius = Objects.requireNonNullElse(input.radius(), 0);
        var font = Objects.requireNonNullElse(input.font(), "PingFang");
        var align = Objects.requireNonNullElse(input.align(), "left");
        var frame = Objects.requireNonNullElse(input.frame(), "plain");
        if (size < 12 || size > 32 || radius < 0 || radius > 24
                || !Set.of("PingFang", "Microsoft YaHei").contains(font)
                || !Set.of("left", "center", "right").contains(align)
                || !Set.of("plain", "line", "board").contains(frame)) throw invalid();
        var groups = new ArrayList<List<Integer>>();
        var assigned = new HashSet<Integer>();
        var bounds = new ArrayList<AiReportPlan.Position>();
        if (input.groups() != null) {
            if (input.groups().size() > 12) throw invalid();
            for (var members : input.groups()) {
                if (members == null || members.size() < 2 || members.size() > positions.size()) throw invalid();
                int left = WIDTH, top = HEIGHT, right = 0, bottom = 0;
                for (var i : members) {
                    if (i == null || i < 0 || i >= positions.size() || !assigned.add(i)) throw invalid();
                    var p = positions.get(i);
                    left = Math.min(left, p.x());
                    top = Math.min(top, p.y());
                    right = Math.max(right, p.x() + p.width());
                    bottom = Math.max(bottom, p.y() + p.height());
                }
                // A native group owns its whole bounding box, including gaps between its children.
                // Never cover an unrelated chart or another group's interactive region.
                for (int i = 0; i < positions.size() + bounds.size(); i++) {
                    if (i < positions.size() && members.contains(i)) continue;
                    var p = i < positions.size() ? positions.get(i) : bounds.get(i - positions.size());
                    if (left < p.x() + p.width() && p.x() < right
                            && top < p.y() + p.height() && p.y() < bottom) throw invalid();
                }
                bounds.add(new AiReportPlan.Position(left, top, right - left, bottom - top, false));
                groups.add(members.stream().sorted().toList());
            }
        }
        return new AiReportPlan.Skin(color(input.background(), dark ? "#020408" : "#f5f6f7"),
                color(input.panel(), dark ? "#111d30" : "#ffffff"),
                color(input.titleColor(), dark ? "#ffffff" : "#1f2329"), size, font, align,
                Objects.requireNonNullElse(input.bold(), true), radius, frame,
                Boolean.TRUE.equals(input.heading()), List.copyOf(groups));
    }

    /** Deterministic fallback, compact KPI rows followed by full-width tables or paired charts. */
    static List<AiReportPlan.Position> auto(List<AiReportPlan.Chart> charts) {
        if (charts.isEmpty() || charts.size() > 24) throw invalid();
        var rows = new ArrayList<List<Integer>>();
        for (int index = 0; index < charts.size();) {
            String kind = charts.get(index).type();
            int max = "indicator".equals(kind) ? 4 : kind.startsWith("table-") ? 1 : 2;
            var row = new ArrayList<Integer>();
            while (index < charts.size() && row.size() < max) {
                String next = charts.get(index).type();
                if (!row.isEmpty() && ("indicator".equals(kind) != "indicator".equals(next)
                        || next.startsWith("table-"))) break;
                row.add(index++);
            }
            rows.add(row);
        }
        // Preserve the minimum tile height even for long mixed plans and tables.
        if (rows.size() > HEIGHT / 4) {
            rows.clear();
            for (int i = 0; i < charts.size(); i += 2) {
                rows.add(i + 1 < charts.size() ? List.of(i, i + 1) : List.of(i));
            }
        }
        int sum = rows.stream().mapToInt(row -> "indicator".equals(charts.get(row.getFirst()).type()) ? 1 : 2).sum();
        int y = 0;
        var output = new ArrayList<AiReportPlan.Position>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            int height = i == rows.size() - 1 ? HEIGHT - y :
                    Math.max(4, ("indicator".equals(charts.get(row.getFirst()).type()) ? 1 : 2) * HEIGHT / sum);
            // Reserve four rows for every remaining group.
            height = Math.min(height, HEIGHT - y - (rows.size() - i - 1) * 4);
            int x = 0;
            for (int column = 0; column < row.size(); column++) {
                int width = column == row.size() - 1 ? WIDTH - x : WIDTH / row.size();
                output.add(new AiReportPlan.Position(x, y, width, height, false));
                x += width;
            }
            y += height;
        }
        return output;
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("invalid design"); }
}
