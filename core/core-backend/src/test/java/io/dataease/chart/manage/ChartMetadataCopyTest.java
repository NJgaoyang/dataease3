package io.dataease.chart.manage;

import io.dataease.extensions.datasource.dto.CalParam;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ChartMetadataCopyTest {
    @Test void chartConsumersDoNotShareMutableCalculationParameters() {
        var param = new CalParam(); param.setId("p"); param.setName("name"); param.setValue("original");
        var first = ChartViewManege.copyCalParams(List.of(param));
        var second = ChartViewManege.copyCalParams(List.of(param));
        first.getFirst().setValue("changed");
        first.clear();
        assertEquals("original", param.getValue());
        assertEquals("original", second.getFirst().getValue());
        assertEquals("p", second.getFirst().getId());
    }
}
