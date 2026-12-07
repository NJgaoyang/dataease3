package io.dataease.chart.manage;

import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.exception.DEException;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class ChartRawEnumerationPolicyTest {
    private ChartViewFieldDTO field(long id) {
        var field=new ChartViewFieldDTO();
        field.setId(id);
        return field;
    }

    @Test void rejectsHiddenOrMaskedTarget() {
        var view=new ChartViewDTO();
        view.setXAxis(List.of(field(1L)));
        assertThrows(DEException.class,
                ()->ChartDataManage.requireRawEnumerationFields(view,2L,Set.of(1L)));
    }

    @Test void rejectsProtectedCompanionAxis() {
        var view=new ChartViewDTO();
        view.setXAxis(List.of(field(1L)));
        view.setYAxis(List.of(field(2L)));
        assertThrows(DEException.class,
                ()->ChartDataManage.requireRawEnumerationFields(view,1L,Set.of(1L)));
    }

    @Test void allowsReadableUnmaskedAxes() {
        var view=new ChartViewDTO();
        view.setXAxis(List.of(field(1L)));
        view.setYAxis(List.of(field(2L)));
        assertDoesNotThrow(()->ChartDataManage.requireRawEnumerationFields(view,1L,Set.of(1L,2L)));
    }
}
