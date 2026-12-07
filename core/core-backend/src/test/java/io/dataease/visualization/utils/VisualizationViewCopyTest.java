package io.dataease.visualization.utils;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class VisualizationViewCopyTest {
    @Test void remapsOnlyViewIdsAndFilterBindingsInNestedCanvas() throws Exception {
        String source = """
                [{"component":"Group","propValue":[
                  {"component":"UserView","id":"12","title":"12","tableId":"12"},
                  {"component":"DeTabs","propValue":[{"componentData":[
                    {"component":"UserView","id":34},
                    {"component":"VQuery","id":"56","propValue":[{
                      "id":"12","checkedFields":["12","34","120"],
                      "checkedFieldsMap":{"12":"12","34":"field"},
                      "checkedFieldsMapArr":{"12":["12","34"]},
                      "field":{"id":"12","chartId":"34"},
                      "defaultValue":"12","valueSource":["12","34"]
                    }]}
                  ]}]}
                ]},{"component":"VText","id":"12","propValue":"12 120"}]
                """;
        var root = new ObjectMapper().readTree(VisualizationUtils.remapCanvasViewIds(source,
                Map.of(12L,34L,34L,99L,56L,77L)));
        var chart = root.get(0).path("propValue").get(0);
        assertEquals("34", chart.path("id").asText());
        assertEquals("12", chart.path("title").asText());
        assertEquals("12", chart.path("tableId").asText());
        var children = root.get(0).path("propValue").get(1).path("propValue").get(0).path("componentData");
        assertEquals(99L, children.get(0).path("id").longValue());
        var query = children.get(1);
        assertEquals("77", query.path("id").asText());
        var condition = query.path("propValue").get(0);
        assertEquals("12", condition.path("id").asText());
        assertEquals("34", condition.path("checkedFields").get(0).asText());
        assertEquals("99", condition.path("checkedFields").get(1).asText());
        assertEquals("120", condition.path("checkedFields").get(2).asText());
        assertEquals("12", condition.path("checkedFieldsMap").path("34").asText());
        assertEquals("field", condition.path("checkedFieldsMap").path("99").asText());
        assertEquals("12", condition.path("checkedFieldsMapArr").path("34").get(0).asText());
        assertEquals("99", condition.path("field").path("chartId").asText());
        assertEquals("12", condition.path("field").path("id").asText());
        assertEquals("12", condition.path("defaultValue").asText());
        assertEquals("12", condition.path("valueSource").get(0).asText());
        assertEquals("12 120", root.get(1).path("propValue").asText());
    }
    @Test void screenPagesAreIncludedInBothAuthorizationInventoryAndCopy() throws Exception {
        String source = """
                [{"component":"DeScreen","propValue":[{"componentData":[
                    {"component":"UserView","id":"12"},
                    {"component":"VQuery","id":"56","propValue":[{"checkedFields":["12"]}]}
                ]}]}]
                """;
        assertEquals(java.util.Set.of(12L), VisualizationUtils.activeChartIds(source));
        assertEquals(java.util.Set.of(12L,56L), VisualizationUtils.canvasViewIds(source));
        String copied = VisualizationUtils.remapCanvasViewIds(source, Map.of(12L,99L,56L,77L));
        assertEquals(java.util.Set.of(99L), VisualizationUtils.activeChartIds(copied));
        assertEquals(java.util.Set.of(99L,77L), VisualizationUtils.canvasViewIds(copied));
        var children = new ObjectMapper().readTree(copied).get(0).path("propValue").get(0).path("componentData");
        assertEquals("99", children.get(1).path("propValue").get(0).path("checkedFields").get(0).asText());
    }
}
