package io.dataease.ai.scene.report;

import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.extensions.view.dto.ChartViewDTO;

import java.util.*;

/** A deliberately finite subset of the native editor's chart inventory. Never trust a model component ID. */
final class AiReportNativeComponents {
    private AiReportNativeComponents() {}

    static final Set<String> PLAN_TYPES = Set.of("indicator", "bar", "bar-horizontal", "line", "area", "pie", "table-info", "table-normal");
    private static final Set<String> ATTR_GROUPS = Set.of("basicStyle", "misc", "label", "centerContent", "tooltip", "tableTotal",
            "tableHeader", "tableCell", "indicator", "indicatorName", "map");
    private static final Set<String> STYLE_GROUPS = Set.of("text", "legend", "xAxis", "yAxis", "yAxisExt", "misc");
    private static final Set<String> SENIOR_GROUPS = Set.of("functionCfg", "assistLineCfg", "threshold", "scrollCfg", "areaMapping",
            "useGlobalAreaMapping", "bubbleCfg");

    static String type(AiReportPlan plan, int index) {
        String type = plan.charts().get(index).type();
        if (type == null || !PLAN_TYPES.contains(type)) throw invalid();
        if (plan.design() != null && plan.design().positions() != null && index < plan.design().positions().size()
                && Boolean.TRUE.equals(plan.design().positions().get(index).donut())) {
            if (!"pie".equals(type)) throw invalid();
            return "pie-donut";
        }
        return type;
    }

    static String render(String nativeType) {
        if (nativeType == null || !(PLAN_TYPES.contains(nativeType) || "pie-donut".equals(nativeType))) throw invalid();
        return "indicator".equals(nativeType) ? "custom" : "antv";
    }

    /** The browser builds these defaults from the installed native renderer, not from the model.
     * Require an exact native chart/renderer pairing and the known native top-level default groups.
     * The AI influences only the independently validated design intent and chart plan. */
    static void requireAppearance(AiReportPlan plan, List<AiReportDraftService.Appearance> appearances) {
        if (appearances == null || appearances.size() != plan.charts().size()) throw invalid();
        for (int index = 0; index < appearances.size(); index++) {
            var appearance = appearances.get(index);
            String nativeType = type(plan, index);
            if (appearance == null || !nativeType.equals(appearance.nativeType()) || !render(nativeType).equals(appearance.nativeRender())
                    || !groups(appearance.customAttr(), ATTR_GROUPS, false) || !groups(appearance.customStyle(), STYLE_GROUPS, false)
                    || !groups(appearance.senior(), SENIOR_GROUPS, true)) throw invalid();
            var basic = (Map<?, ?>) appearance.customAttr().get("basicStyle");
            if ("pie-donut".equals(nativeType) && (!(basic.get("innerRadius") instanceof Number radius)
                    || radius.doubleValue() != 60)) throw invalid();
            if (plan.design() != null && plan.design().palette() != null
                    && !plan.design().palette().equals(basic.get("colors"))) throw invalid();
        }
    }

    private static boolean groups(Map<String, Object> value, Set<String> expected, boolean senior) {
        return value != null && value.keySet().equals(expected) && value.entrySet().stream().allMatch(entry ->
                senior && "useGlobalAreaMapping".equals(entry.getKey()) ? entry.getValue() instanceof Boolean : entry.getValue() instanceof Map<?, ?>);
    }

    /** Check the exact native inventory before handing anything to the draft write path or editor. */
    static void requireInventory(AiReportPlan plan, List<Map<String, Object>> components, Map<Long, ChartViewDTO> views) {
        boolean selector = plan.selectors() != null && !plan.selectors().isEmpty();
        int expected = plan.charts().size() + (selector ? 1 : 0);
        if (components.size() != expected || views.size() != expected) throw invalid();
        Set<Long> seen = new HashSet<>();
        int index = 0;
        for (var component : components) {
            String id = Objects.toString(component.get("id"), "");
            Long key;
            try { key = Long.valueOf(id); } catch (NumberFormatException malformed) { throw invalid(); }
            var view = views.get(key);
            if (key <= 0 || !key.toString().equals(id) || !seen.add(key) || view == null || !key.equals(view.getId())
                    || !Boolean.FALSE.equals(component.get("isLock")) || Boolean.TRUE.equals(component.get("isPlugin"))
                    || !Boolean.TRUE.equals(component.get("isShow")) || !Boolean.FALSE.equals(view.getIsPlugin())
                    || !"private".equals(view.getChartType())) throw invalid();
            if (selector && index == 0 && "VQuery".equals(component.get("component"))) {
                if (!"VQuery".equals(component.get("innerType")) || !"VQuery".equals(view.getType()) || !"antv".equals(view.getRender())) throw invalid();
                selector = false;
                continue;
            }
            if (selector || index >= plan.charts().size()) throw invalid();
            String nativeType = type(plan, index++);
            if (!"UserView".equals(component.get("component")) || !Boolean.FALSE.equals(component.get("isPlugin")) || !nativeType.equals(component.get("innerType"))
                    || !nativeType.equals(component.get("icon")) || !render(nativeType).equals(component.get("render"))
                    || !nativeType.equals(view.getType()) || !render(nativeType).equals(view.getRender())
                    || view.getTableId() == null || view.getTableId() <= 0 || !"dataset".equals(view.getDataFrom())) throw invalid();
        }
        if (selector || index != plan.charts().size() || !seen.equals(views.keySet())) throw invalid();
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("invalid native report component"); }
}
