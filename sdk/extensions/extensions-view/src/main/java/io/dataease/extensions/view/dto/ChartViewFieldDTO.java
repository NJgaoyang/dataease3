package io.dataease.extensions.view.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 维度、指标、过滤器
 */
@Data
public class ChartViewFieldDTO extends ChartViewFieldBaseDTO implements Serializable {
    /**
     * 过滤
     */
    private List<ChartViewFieldFilterDTO> filter;

    /**
     * 排序
     */
    private List<String> customSort;

    private String busiType;

    private boolean isAgg;

    private boolean hide;

    /**
     * 字段来源
     */
    @JsonIgnore
    private FieldSource source;

    /**
     * 汇总项显隐
     */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private Boolean show;

    private String field;

    /** Ephemeral server-issued authority to create an AI chart-local field on native draft save.
     * Cleared before chart snapshot serialization. Never grants query or publication authority. */
    @JsonProperty(access = JsonProperty.Access.READ_WRITE)
    private String aiFormulaTicket;
}
