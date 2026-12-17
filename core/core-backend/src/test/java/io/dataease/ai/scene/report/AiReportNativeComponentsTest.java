package io.dataease.ai.scene.report;

import io.dataease.api.ai.conversation.AiReportPlan;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class AiReportNativeComponentsTest {
    @Test void advertisesOnlyAdmittedShapes() {
        var summary = AiReportNativeComponents.capabilities();
        assertEquals(17, AiReportNativeComponents.PLAN_TYPES.size());
        for (var type : AiReportNativeComponents.PLAN_TYPES) {
            assertTrue(summary.contains(type), type);
            assertFalse(AiReportNativeComponents.acceptsAxes(type, -1, 1));
            assertFalse(AiReportNativeComponents.acceptsAxes(type, 1, 5));
        }
        assertFalse(AiReportNativeComponents.acceptsAxes("pie-donut", 1, 1));
        assertFalse(AiReportNativeComponents.acceptsAxes("made-up", 1, 1));
        for (var type : List.of("bar-stack", "bar-stack-horizontal", "area-stack")) {
            assertTrue(AiReportNativeComponents.acceptsAxes(type, 1, 2));
            assertTrue(AiReportNativeComponents.acceptsAxes(type, 1, 4));
            assertFalse(AiReportNativeComponents.acceptsAxes(type, 1, 1));
            assertFalse(AiReportNativeComponents.acceptsAxes(type, 2, 2));
        }
        for (var type : List.of("waterfall", "circle-packing", "pie-rose", "pie-donut-rose", "funnel")) {
            assertTrue(AiReportNativeComponents.acceptsAxes(type, 1, 1));
            assertFalse(AiReportNativeComponents.acceptsAxes(type, 1, 2));
            assertFalse(AiReportNativeComponents.acceptsAxes(type, 0, 1));
        }
        assertTrue(AiReportNativeComponents.acceptsAxes("scatter", 1, 4));
    }

    private static Map<String, Object> groups(String... names) {
        var value = new LinkedHashMap<String, Object>();
        for (var name : names) value.put(name, Map.of());
        return value;
    }

    @Test void rejectsUnknownNestedPropertiesExternalResourcesAndFields() {
        var chart = new AiReportPlan.Chart("bar-stack", "Sales", List.of("1"), List.of(
                new AiReportPlan.Metric("2", "sum"), new AiReportPlan.Metric("3", "sum")));
        var plan = new AiReportPlan("Sales", List.of(chart));
        var attr = groups("basicStyle", "misc", "label", "centerContent", "tooltip", "tableTotal",
                "tableHeader", "tableCell", "indicator", "indicatorName", "map");
        attr.put("basicStyle", Map.of("colors", List.of("#0123fe"), "topNLabel", "其他"));
        attr.put("label", Map.of("showStackQuota", true));
        var style = groups("text", "legend", "xAxis", "yAxis", "yAxisExt", "misc");
        style.put("xAxis", Map.of("axisLabel", Map.of("color", "#dce7f5", "formatter", "{value}")));
        var senior = groups("functionCfg", "assistLineCfg", "threshold", "scrollCfg", "areaMapping", "bubbleCfg");
        senior.put("useGlobalAreaMapping", false);
        senior.put("functionCfg", Map.of("emptyDataStrategy", "ignoreData", "sliderRange", List.of(0, 10)));
        var appearance = new AiReportDraftService.Appearance(attr, style, senior, "bar-stack", "antv");
        Runnable validate = () -> AiReportNativeComponents.requireAppearance(plan, List.of(appearance));
        assertDoesNotThrow(validate::run);
        for (var opt : List.of(Map.of("unknown", 1), Map.of("alpha", "100"), Map.of("alpha", -1),
                Map.of("mapStyleUrl", "https://example.com"), Map.of("colors", List.of("url(external)")),
                Map.of("topNLabel", "<script>"), Map.of("seriesColor", List.of(Map.of("id", "123"))),
                Map.of("mapCenter.longitude", 117.232))) {
            attr.put("basicStyle", opt);
            assertThrows(IllegalArgumentException.class, validate::run);
        }
        attr.put("basicStyle", Map.of("colors", List.of("#ffffff")));
        attr.put("misc", Map.of("gaugeMaxField", Map.of("id", "999", "summary", "sum")));
        assertThrows(IllegalArgumentException.class, validate::run);
        attr.put("misc", Map.of("gaugeMaxField", Map.of("id", "", "summary", "")));
        assertDoesNotThrow(validate::run);
        style.put("xAxis", Map.of("axisLabel", Map.of("callback", "function(){}")));
        assertThrows(IllegalArgumentException.class, validate::run);
        style.put("xAxis", Map.of());
        senior.put("threshold", Map.of("enable", true));
        assertThrows(IllegalArgumentException.class, validate::run);
        senior.put("threshold", Map.of("enable", false, "labelThreshold", List.of()));
        assertDoesNotThrow(validate::run);
        senior.put("functionCfg", Map.of("sliderRange", List.of(0, 10, 20)));
        assertThrows(IllegalArgumentException.class, validate::run);
    }
}
