package io.dataease.chart.manage;

import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ChartFieldDisplayNameTest {
    private ChartViewFieldDTO field(String name, String alias) {
        var field = new ChartViewFieldDTO();
        field.setId(123L);
        field.setName(name);
        field.setChartShowName(alias);
        field.setOriginName("total_orders");
        field.setDataeaseName("stable_key");
        field.setSummary("sum");
        return field;
    }

    @Test void oldDefaultNameFollowsDatasetWithoutChangingIdentity() {
        for (String alias : new String[]{null, "", "total_orders"}) {
            var axis = field("total_orders", alias);
            ChartDataManage.synchronizeFieldDisplayName(axis, field("总订单数", null));
            assertEquals("总订单数", axis.getName());
            assertNull(axis.getChartShowName());
            assertEquals(123L, axis.getId());
            assertEquals("total_orders", axis.getOriginName());
            assertEquals("stable_key", axis.getDataeaseName());
            assertEquals("sum", axis.getSummary());
        }
    }

    @Test void explicitDistinctAliasIsPreserved() {
        var axis = field("total_orders", "本月订单");
        ChartDataManage.synchronizeFieldDisplayName(axis, field("总订单数", null));
        assertEquals("总订单数", axis.getName());
        assertEquals("本月订单", axis.getChartShowName());
    }

    @Test void missingTrustedNameDoesNotOverwrite() {
        var axis = field("total_orders", null);
        ChartDataManage.synchronizeFieldDisplayName(axis, field(" ", null));
        assertEquals("total_orders", axis.getName());
    }
}
