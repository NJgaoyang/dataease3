package io.dataease.enterprise.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ChartFieldLineageTest {
    @Test void onlyExplicitAxisAndFilterIdsBecomeDependencies(){
        var refs=ChartFieldLineage.references(new ObjectMapper(),
                List.of("[{\"id\":\"1234567890123456789\",\"name\":\"amount\",\"otherId\":999},{\"id\":-1}]"),
                "{\"items\":[{\"type\":\"tree\",\"subTree\":{\"items\":[{\"type\":\"item\",\"fieldId\":\"5\",\"value\":\"999\"}]}}]}");
        assertTrue(refs.complete());
        assertEquals(Set.of(1234567890123456789L,5L),refs.ids());
    }
    @Test void chartLocalReferencesCannotCrossChartsOrGuessRawSql(){
        var fields=Map.of(10L,new ChartFieldLineage.ChartField(10L,7L,2,"[1]+[2]"),
                11L,new ChartFieldLineage.ChartField(11L,7L,2,"[10]*2"),
                12L,new ChartFieldLineage.ChartField(12L,8L,2,"[1]"),
                13L,new ChartFieldLineage.ChartField(13L,7L,2,"raw_column"));
        assertEquals(Set.of(1L,2L),ChartFieldLineage.datasetDependencies(11L,7L,Set.of(1L,2L),fields).orElseThrow());
        assertTrue(ChartFieldLineage.datasetDependencies(12L,7L,Set.of(1L,2L),fields).isEmpty());
        assertTrue(ChartFieldLineage.datasetDependencies(13L,7L,Set.of(1L,2L),fields).isEmpty());
        assertTrue(ChartFieldLineage.datasetDependencies(11L,7L,Set.of(1L),fields).isEmpty());
    }
}
