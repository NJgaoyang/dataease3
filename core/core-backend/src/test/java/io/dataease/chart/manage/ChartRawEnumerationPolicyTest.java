package io.dataease.chart.manage;

import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.exception.DEException;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class ChartRawEnumerationPolicyTest {
    private org.springframework.context.MessageSource previous;
    @org.junit.jupiter.api.BeforeEach void initializeMessages() {
        previous = (org.springframework.context.MessageSource) org.springframework.test.util.ReflectionTestUtils.getField(io.dataease.i18n.Translator.class,"messageSource");
        new io.dataease.i18n.Translator().setMessageSource(new org.springframework.context.support.StaticMessageSource());
    }

    @org.junit.jupiter.api.AfterEach void restoreMessages() {
        new io.dataease.i18n.Translator().setMessageSource(previous);
    }

    @Test void targetMustExistOnRequestedAxis() {
        assertThrows(DEException.class, () -> ChartDataManage.requireEnumerationTarget(List.of(field(1L)),2L));
        assertThrows(DEException.class, () -> ChartDataManage.requireEnumerationTarget(null,1L));
        assertDoesNotThrow(() -> ChartDataManage.requireEnumerationTarget(List.of(field(1L)),1L));
    }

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
    @Test void usesActualDimensionOrderAndNeverReturnsAnotherColumn() {
        assertEquals(1, ChartDataManage.enumerationIndex(List.of(field(5L),field(7L)),7L));
        assertEquals(-1, ChartDataManage.enumerationIndex(List.of(field(5L)),7L));
    }

    @Test void builtInCountIsOnlyAllowedAsCompanionMetric() {
        var view = new ChartViewDTO();
        view.setXAxis(List.of(field(1L)));
        view.setYAxis(List.of(field(-1L)));
        assertDoesNotThrow(() -> ChartDataManage.requireRawEnumerationFields(view,1L,Set.of(1L)));
        assertThrows(DEException.class, () -> ChartDataManage.requireRawEnumerationFields(view,-1L,Set.of(1L)));
        view.setXAxis(List.of(field(-1L)));
        assertThrows(DEException.class, () -> ChartDataManage.requireRawEnumerationFields(view,1L,Set.of(1L)));
    }
}
