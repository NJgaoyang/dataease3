package io.dataease.api.chart.request;

import io.dataease.extensions.view.dto.ChartExtRequest;
import io.dataease.extensions.view.dto.ChartViewDTO;
import lombok.Data;

import java.io.Serial;
import java.util.List;
import java.util.Map;

/**
 * @Author wangjiahao
 */
@Data
public class ChartExcelRequest extends ChartExcelRequestInner {
    @Serial
    private static final long serialVersionUID = 3829386417457449431L;

    private String dvId;

    private String busiFlag;

    private String viewId;

    private String viewName;

    private ChartViewDTO viewInfo;

    private List<ChartExcelRequestInner> multiInfo;

    /** Ordered dashboard sheets. The server loads the published chart definitions. */
    private List<SheetRequest> sheets;

    @Data
    public static class SheetRequest implements java.io.Serializable {
        private Long viewId;
        private Long tableId;
        private String sheetName;
        private ChartExtRequest chartExtRequest;
    }

    private boolean dataEaseBi = false;

    private String downloadType;

    private Map<String, Object> data;

}
