package io.dataease.ai.scene.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.view.dto.ChartViewDTO;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AiReportSelectorTest {
    private static final Map<String, AiReportValidator.Field> FIELDS = Map.of(
            "11", new AiReportValidator.Field("11", "地区", 0, "d", ""),
            "12", new AiReportValidator.Field("12", "金额", 3, "q", ""),
            "13", new AiReportValidator.Field("13", "日期", 1, "d", ""));
    private static final List<String> BUTTONS = List.of("sure", "reset", "clear");

    private static AiReportPlan.Chart chart(String dataset) {
        return new AiReportPlan.Chart("indicator", "收入", List.of(),
                List.of(new AiReportPlan.Metric("12", "sum")), null, null, null, null, dataset);
    }

    private static DatasetTableFieldDTO field(String id) {
        var field = new DatasetTableFieldDTO();
        field.setId(Long.valueOf(id));
        field.setName("地区");
        field.setDeType(0);
        return field;
    }

    private static ChartViewDTO view(long id, long dataset) {
        var view = new ChartViewDTO();
        view.setId(id);
        view.setTableId(dataset);
        return view;
    }

    @Test void dropdownUsesNativeAuthorizedOptionsWithConfiguredButtons() throws Exception {
        var selector = new AiReportPlan.Selector("11", "select", null, null, "desc", true, true);
        var plan = new AiReportPlan("销售", List.of(chart(null)), null, List.of(selector), null, null, BUTTONS);
        var json = new ObjectMapper();
        var verified = AiReportValidator.parse(json.writeValueAsString(plan), FIELDS);
        assertEquals(plan, verified);
        var query = AiReportQueryComponent.buildScoped(200L, 1L, verified.selectors(),
                Map.of("1", Map.of("11", field("11"))), Map.of(100L, view(100L, 1L)), verified.selectorButtons());
        var component = json.valueToTree(query.component());
        var condition = component.path("propValue").get(0);
        assertEquals("VQuery", component.path("component").asText());
        assertEquals("desc", condition.path("sort").asText());
        assertEquals("11", condition.path("sortId").asText());
        assertEquals(1, condition.path("optionValueSource").asInt());
        assertTrue(condition.path("multiple").asBoolean());
        assertTrue(condition.path("defaultValueFirstItem").asBoolean());
        assertTrue(condition.path("defaultValueCheck").asBoolean());
        assertFalse(condition.has("defaultValue"));
        assertTrue(condition.path("valueSource").isEmpty());
        assertEquals(json.valueToTree(BUTTONS), json.valueToTree(query.view().getCustomStyle()).at("/component/btnList"));
    }

    @Test void legacySelectorsKeepCurrentDefaults() {
        var selector = new AiReportPlan.Selector("11", "select");
        var plan = new AiReportPlan("销售", List.of(chart(null)), null, List.of(selector));
        assertEquals(plan, AiReportValidator.validate(plan, FIELDS));
        var query = AiReportQueryComponent.buildScoped(200L, 1L, plan.selectors(),
                Map.of("1", Map.of("11", field("11"))), Map.of(100L, view(100L, 1L)));
        var json = new ObjectMapper();
        var condition = json.valueToTree(query.component()).at("/propValue/0");
        assertEquals("asc", condition.path("sort").asText());
        assertFalse(condition.path("multiple").asBoolean(true));
        assertFalse(condition.path("defaultValueCheck").asBoolean(true));
        assertEquals(json.valueToTree(List.of("sure", "clear")),
                json.valueToTree(query.view().getCustomStyle()).at("/component/btnList"));
    }

    @Test void scopedSelectorsPreserveValidatedOptionsAndCannotBypassValidation() {
        var bindings = List.of(new AiReportPlan.SelectorBinding(0, "11"), new AiReportPlan.SelectorBinding(1, "21"));
        var scopes = Map.of("1", FIELDS, "2", Map.of("12", FIELDS.get("12"),
                "21", new AiReportValidator.Field("21", "地区", 0, "d", "")));
        var charts = List.of(chart("1"), chart("2"));
        var selector = new AiReportPlan.Selector("11", "select", 0, bindings, "asc", true, false);
        var plan = new AiReportPlan("销售", charts, 1, List.of(selector), null, null, BUTTONS);
        var verified = AiReportValidator.validateScoped(plan, "1", scopes);
        assertEquals(plan, verified);
        var views = new LinkedHashMap<Long, ChartViewDTO>();
        views.put(100L, view(100L, 1L));
        views.put(101L, view(101L, 2L));
        var query = AiReportQueryComponent.buildScoped(200L, 1L, verified.selectors(),
                Map.of("1", Map.of("11", field("11")), "2", Map.of("21", field("21"))), views, verified.selectorButtons());
        var condition = new ObjectMapper().valueToTree(query.component()).at("/propValue/0");
        assertEquals("21", condition.at("/checkedFieldsMap/101").asText());
        assertTrue(condition.path("multiple").asBoolean());
        var invalid = new AiReportPlan.Selector("11", "select", 0, bindings, "customSort", false, false);
        assertThrows(IllegalArgumentException.class, () -> AiReportValidator.validateScoped(
                new AiReportPlan("销售", charts, 1, List.of(invalid)), "1", scopes));
    }

    @Test void rejectsUnsupportedOptionsAndUntrustedNativeProperties() {
        String input = """
                {"name":"销售","charts":[{"type":"indicator","title":"金额","dimensions":[],
                "metrics":[{"fieldId":"12","aggregation":"sum"}]}],"selectors":[%s]}
                """;
        for (String selector : List.of(
                "{\"fieldId\":\"13\",\"kind\":\"date\",\"multiple\":true}",
                "{\"fieldId\":\"13\",\"kind\":\"date\",\"sort\":\"desc\"}",
                "{\"fieldId\":\"12\",\"kind\":\"select\",\"defaultFirst\":true}",
                "{\"fieldId\":\"11\",\"kind\":\"select\",\"defaultValue\":\"南京\"}",
                "{\"fieldId\":\"11\",\"kind\":\"select\",\"sortId\":\"12\"}",
                "{\"fieldId\":\"11\",\"kind\":\"select\",\"multiple\":1}",
                "{\"fieldId\":\"11\",\"kind\":\"select\",\"multiple\":\"false\"}"))
            assertThrows(IllegalArgumentException.class, () -> AiReportValidator.parse(input.formatted(selector), FIELDS));
        assertThrows(IllegalArgumentException.class, () -> AiReportValidator.parse(
                input.formatted("").replace("\"selectors\":[]", "\"columns\":1.9"), FIELDS));
        var selectors = List.of(new AiReportPlan.Selector("11", "select"));
        for (var buttons : List.of(List.of("clear"), List.of("sure", "reset", "reset"), List.of("sure", "delete")))
            assertThrows(IllegalArgumentException.class, () -> AiReportValidator.validate(
                    new AiReportPlan("销售", List.of(chart(null)), null, selectors, null, null, buttons), FIELDS));
        assertThrows(IllegalArgumentException.class, () -> AiReportValidator.validate(
                new AiReportPlan("销售", List.of(chart(null)), null, null, null, null, BUTTONS), FIELDS));
    }
}
