package io.dataease.ai.scene.report;

import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.extensions.view.dto.ChartViewDTO;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** A deliberately finite subset of the native editor's chart inventory. Never trust a model component ID. */
final class AiReportNativeComponents {
    private AiReportNativeComponents() {}

    // Only shapes representable by our normal xAxis/yAxis assembly. For stacked series the
    // metrics are separate y axes. No guessed extStack, auxiliary fields or plugin IDs.
    private record Axes(int minDimensions, int maxDimensions, int minMetrics, int maxMetrics) {
        boolean accepts(int dimensions, int metrics) {
            return dimensions >= minDimensions && dimensions <= maxDimensions
                    && metrics >= minMetrics && metrics <= maxMetrics;
        }
        String describe() {
            return "dimensions " + range(minDimensions, maxDimensions) + ", metrics " + range(minMetrics, maxMetrics);
        }
        private static String range(int min, int max) {
            return min == max ? Integer.toString(min) : min + "-" + max;
        }
    }

    private static final Map<String, Axes> REGISTRY;
    static final Set<String> PLAN_TYPES;
    static {
        var registry = new LinkedHashMap<String, Axes>();
        registry.put("indicator", new Axes(0, 0, 1, 1));
        for (var type : List.of("bar", "bar-horizontal", "line", "area", "scatter"))
            registry.put(type, new Axes(1, 1, 1, 4));
        for (var type : List.of("bar-stack", "bar-stack-horizontal", "area-stack"))
            registry.put(type, new Axes(1, 1, 2, 4));
        for (var type : List.of("pie", "pie-rose", "pie-donut-rose", "funnel", "waterfall", "circle-packing"))
            registry.put(type, new Axes(1, 1, 1, 1));
        registry.put("table-info", new Axes(1, 12, 0, 0));
        registry.put("table-normal", new Axes(1, 8, 1, 4));
        REGISTRY = Collections.unmodifiableMap(registry);
        PLAN_TYPES = REGISTRY.keySet();
    }

    static boolean acceptsAxes(String type, int dimensions, int metrics) {
        var axes = REGISTRY.get(type);
        return axes != null && axes.accepts(dimensions, metrics);
    }

    static String capabilities() {
        var grouped = new LinkedHashMap<Axes, List<String>>();
        REGISTRY.forEach((type, axes) -> grouped.computeIfAbsent(axes, ignored -> new ArrayList<>()).add(type));
        return grouped.entrySet().stream().map(e -> String.join("/", e.getValue()) + ": " + e.getKey().describe())
                .collect(Collectors.joining("; "));
    }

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
     * Check each nested option against the editor defaults as well as the renderer pairing.
     * The AI influences only the independently validated design intent and chart plan. */
    static void requireAppearance(AiReportPlan plan, List<AiReportDraftService.Appearance> appearances) {
        if (appearances == null || appearances.size() != plan.charts().size()) throw invalid();
        for (int index = 0; index < appearances.size(); index++) {
            var appearance = appearances.get(index);
            String nativeType = type(plan, index);
            if (appearance == null || !nativeType.equals(appearance.nativeType()) || !render(nativeType).equals(appearance.nativeRender())
                    || !groups(appearance.customAttr(), ATTR_GROUPS, false) || !groups(appearance.customStyle(), STYLE_GROUPS, false)
                    || !groups(appearance.senior(), SENIOR_GROUPS, true)) throw invalid();
            requireDefault("customAttr", appearance.customAttr());
            requireDefault("customStyle", appearance.customStyle());
            requireDefault("senior", appearance.senior());
            var basic = (Map<?, ?>) appearance.customAttr().get("basicStyle");
            if (("pie-donut".equals(nativeType) || "pie-donut-rose".equals(nativeType))
                    && (!(basic.get("innerRadius") instanceof Number radius)
                    || radius.doubleValue() != 60)) throw invalid();
            if (plan.design() != null && plan.design().palette() != null
                    && !plan.design().palette().equals(basic.get("colors"))) throw invalid();
        }
    }

    private static boolean groups(Map<String, Object> value, Set<String> expected, boolean senior) {
        return value != null && value.keySet().equals(expected) && value.entrySet().stream().allMatch(entry ->
                senior && "useGlobalAreaMapping".equals(entry.getKey()) ? entry.getValue() instanceof Boolean : entry.getValue() instanceof Map<?, ?>);
    }

    private static final Pattern KEY = Pattern.compile("[a-zA-Z][a-zA-Z0-9]*");
    private static final Pattern COLOR = Pattern.compile("#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})");

    // Compare every supplied path, including the shape of nested arrays. Empty default arrays
    // cannot introduce series, field bindings, auxiliary SQL, custom formatters or callbacks.
    // Load only when an external appearance is checked, not for internal server-built queries.
    private static final class DefaultSchema {
        static final Properties RULES = read();
        private static Properties read() {
            var rules = new Properties();
            try (var stream = AiReportNativeComponents.class.getResourceAsStream("/ai/report-native-defaults.properties")) {
                if (stream == null) throw new IllegalStateException("Missing AI chart defaults");
                rules.load(stream);
                return rules;
            } catch (IOException failure) {
                throw new IllegalStateException("Cannot load AI chart defaults", failure);
            }
        }
    }

    private static void requireDefault(String path, Object value) {
        String rule = DefaultSchema.RULES.getProperty(path);
        if (rule == null || value == null) throw invalid();
        if (value instanceof Map<?, ?> map) {
            if (!"object".equals(rule)) throw invalid();
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key) || key.length() > 80 || !KEY.matcher(key).matches())
                    throw invalid();
                requireDefault(path + "." + key, entry.getValue());
            }
            return;
        }
        if (value instanceof List<?> list) {
            if ("palette".equals(rule)) {
                if (list.isEmpty() || list.size() > 16 || list.stream().anyMatch(item -> !color(item))) throw invalid();
            } else {
                if (!rule.equals("array:" + list.size())) throw invalid();
                for (int i = 0; i < list.size(); i++) requireDefault(path + "[" + i + "]", list.get(i));
            }
            return;
        }
        if (value instanceof Boolean flag) {
            if (!"toggle".equals(rule) && !rule.equals("boolean:" + flag)) throw invalid();
            return;
        }
        if (value instanceof Number number) {
            if (!rule.startsWith("number:") || !Double.isFinite(number.doubleValue())
                    || new BigDecimal(number.toString()).compareTo(new BigDecimal(rule.substring(7))) != 0)
                throw invalid();
            return;
        }
        if (!(value instanceof String text) || text.length() > 160) throw invalid();
        if ("label".equals(rule) && !text.isBlank() && text.codePoints().noneMatch(c ->
                Character.isISOControl(c) || c == '<' || c == '>')) return;
        if ("color".equals(rule) && color(text)) return;
        if (rule.equals("string:" + text)) return;
        if ("customAttr.label.position".equals(path) && Set.of("outer", "middle").contains(text)) return;
        if ("senior.functionCfg.emptyDataStrategy".equals(path) && "ignoreData".equals(text)) return;
        throw invalid();
    }

    private static boolean color(Object value) {
        return value instanceof String text && text.length() <= 9 && COLOR.matcher(text).matches();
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
