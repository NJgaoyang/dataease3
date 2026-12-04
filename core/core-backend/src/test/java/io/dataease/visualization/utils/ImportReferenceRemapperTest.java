package io.dataease.visualization.utils;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ImportReferenceRemapperTest {
    private final ImportReferenceRemapper.Ids ids=new ImportReferenceRemapper.Ids(
            Map.of(12L,21L),Map.of(34L,43L),Map.of(56L,65L),Map.of(78L,87L),Map.of(),Map.of());

    @Test void onlyStructuredDatasetAndFieldReferencesAreReplaced() throws Exception {
        String source="""
                [{"currentDs":{"id":"34","datasourceId":"78","datasetGroupId":"12",
                  "tableName":"old_table","name":"34","info":"{\\"tableName\\":\\"old_table\\",\\"sql\\":\\"select 34\\"}"},
                  "currentDsField":["56"],"currentDsFields":[{"id":"56","originName":"56","name":"56"}],
                  "childrenDs":[]}]
                """;
        var root=new ObjectMapper().readTree(ImportReferenceRemapper.datasetTree(source,ids,Map.of(78L,Map.of("old_table","new_table")))).get(0);
        var table=root.path("currentDs");
        assertEquals("43",table.path("id").asText());
        assertEquals("87",table.path("datasourceId").asText());
        assertEquals("21",table.path("datasetGroupId").asText());
        assertEquals("new_table",table.path("tableName").asText());
        assertEquals("34",table.path("name").asText());
        assertEquals("select 34",new ObjectMapper().readTree(table.path("info").asText()).path("sql").asText());
        assertEquals("65",root.path("currentDsField").get(0).asText());
        assertEquals("65",root.path("currentDsFields").get(0).path("id").asText());
        assertEquals("56",root.path("currentDsFields").get(0).path("originName").asText());
    }

    @Test void physicalNamesAreScopedToTheirOriginalDatasource() throws Exception {
        String source="""
                [{"currentDs":{"id":"34","datasourceId":"78","tableName":"same"}},
                 {"currentDs":{"id":"35","datasourceId":"79","tableName":"same"}},
                 {"currentDs":{"id":"36","datasourceId":"80","tableName":"same"}}]
                """;
        var root=new ObjectMapper().readTree(ImportReferenceRemapper.datasetTree(source,ids,
                Map.of(78L,Map.of("same","excel_a"),79L,Map.of("same","excel_b"))));
        assertEquals("excel_a",root.get(0).path("currentDs").path("tableName").asText());
        assertEquals("excel_b",root.get(1).path("currentDs").path("tableName").asText());
        assertEquals("same",root.get(2).path("currentDs").path("tableName").asText());
    }

    @Test void filterDefaultsAndUnrelatedTextRemainUnchanged() throws Exception {
        String source="""
                [{"component":"VQuery","id":"1","propValue":[{"id":"56","dataset":{"id":"12"},
                  "field":{"id":"56"},"displayId":"56","checkedFieldsMap":{"99":"56"},
                  "defaultValue":"56","valueSource":["56"]}],
                  "cascade":[[{"datasetId":"12--query--56"}]]},
                 {"component":"VText","propValue":"12 34 56 78"}]
                """;
        var root=new ObjectMapper().readTree(ImportReferenceRemapper.canvas(source,ids));
        var condition=root.get(0).path("propValue").get(0);
        assertEquals("56",condition.path("id").asText());
        assertEquals("21",condition.path("dataset").path("id").asText());
        assertEquals("65",condition.path("field").path("id").asText());
        assertEquals("65",condition.path("checkedFieldsMap").path("99").asText());
        assertEquals("56",condition.path("defaultValue").asText());
        assertEquals("56",condition.path("valueSource").get(0).asText());
        assertEquals("21--query--65",root.get(0).path("cascade").get(0).get(0).path("datasetId").asText());
        assertEquals("12 34 56 78",root.get(1).path("propValue").asText());
    }

    @Test void formulaReferencesAreNotSubstringReplacements(){
        assertEquals("[65]+[560]+56+'[56]'",ImportReferenceRemapper.expression("[56]+[560]+56+'[56]'",ids.fields()));
    }
}
