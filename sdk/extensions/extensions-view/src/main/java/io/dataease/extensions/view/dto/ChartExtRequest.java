package io.dataease.extensions.view.dto;


import lombok.Data;

import java.util.List;

/**
 * @Author gin
 */
@Data
public class ChartExtRequest {
    private List<ChartExtFilterDTO> filter;

    private List<ChartExtFilterDTO> linkageFilters;

    private List<ChartExtFilterDTO> outerParamsFilters;

    private List<ChartExtFilterDTO> webParamsFilters;

    private List<ChartDrillRequest> drill;

    private String queryFrom;

    private String resultMode;

    private Integer resultCount;

    private boolean cache = true;

    private Long user = null;

    private Long goPage;

    private Long pageSize;

    // 移动指标卡首批请求需要跨页总计时提供城市维度的 dataeaseName。
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String mobileCityKey;

    private Boolean excelExportFlag = false;

}
