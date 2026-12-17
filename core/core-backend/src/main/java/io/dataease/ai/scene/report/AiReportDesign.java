package io.dataease.ai.scene.report;

import io.dataease.api.ai.conversation.AiReportPlan;
import java.util.ArrayList;
import java.util.List;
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
                List.copyOf(positions), unmatched == null ? List.of() : List.copyOf(unmatched));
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
