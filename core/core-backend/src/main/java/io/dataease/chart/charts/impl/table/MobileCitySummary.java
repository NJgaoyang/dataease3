package io.dataease.chart.charts.impl.table;

import io.dataease.constant.SQLConstants;
import io.dataease.extensions.datasource.dto.DatasourceRequest;
import io.dataease.extensions.view.dto.AxisFormatResult;
import io.dataease.extensions.view.dto.ChartAxis;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** 对经过权限、筛选、分组和排序的原查询做一次外层聚合，避免移动端遍历所有明细页。 */
final class MobileCitySummary {
    private MobileCitySummary() {}

    private record Metric(String key, String method) {}

    static void append(ChartViewDTO view, AxisFormatResult format, String originSql, DatasourceRequest source,
                       Map<String, Object> result, Function<String, List<String[]>> fetch) {
        var request = view.getChartExtRequest();
        if (request == null || request.getMobileCityKey() == null || Boolean.TRUE.equals(view.getIsExcelExport())
                || !Long.valueOf(1).equals(request.getGoPage()) || request.getPageSize() == null
                || view.getTotalItems() <= request.getPageSize() || request.getPageSize() < 1
                || !"page".equals(format.getContext().get("tablePageMode"))) return;
        if (!(format.getContext().get("desensitizationList") instanceof Map<?, ?> masks)) return;
        if (!(view.getCustomAttr().get("basicStyle") instanceof Map<?, ?> basic)) return;
        var dimensions = format.getAxisMap().get(ChartAxis.xAxis);
        boolean detail = "table-info".equals(view.getType());
        var measures = detail ? dimensions : format.getAxisMap().get(ChartAxis.yAxis);
        String city = null;
        for (int i = 0; i < dimensions.size(); i++) {
            var field = dimensions.get(i);
            if (request.getMobileCityKey().equals(field.getDataeaseName()) && !field.isHide()
                    && !masks.containsKey(field.getDataeaseName()) && Integer.valueOf(0).equals(field.getDeType())) {
                city = SQLConstants.FIELD_ALIAS_X_PREFIX.formatted(i);
                break;
            }
        }
        if (city == null) return;

        // 只使用引擎生成的轴别名和白名单函数，字段名和汇总配置均不直接拼入 SQL。
        var projection = new ArrayList<String>();
        projection.add("COUNT(*)");
        // Calcite 会把 TRIM 改写为 TRIM(BOTH ' ' FROM ...)，StarRocks 无法解析该语法。
        var sources = source.getDsList();
        boolean starRocks = Boolean.FALSE.equals(source.getIsCross()) && sources != null && sources.size() == 1
                && "StarRocks".equalsIgnoreCase(sources.values().iterator().next().getType());
        String trimmedCity = starRocks ? "LTRIM(RTRIM(" + city + "))" : "TRIM(" + city + ")";
        projection.add("COUNT(DISTINCT NULLIF(" + trimmedCity + ", ''))");
        var columns = new ArrayList<Metric>();
        Map<?, ?> empty = view.getSenior() != null && view.getSenior().get("functionCfg") instanceof Map<?, ?> cfg
                ? cfg : Map.of();
        var controlled = empty.get("emptyDataFieldCtrl") instanceof List<?> keys ? keys : List.of();
        // 忽略空行会改变参与计算的行集，不能使用未过滤的分母。
        if ("ignoreData".equals(empty.get("emptyDataStrategy")) && !controlled.isEmpty()) return;
        for (int i = 0; i < measures.size(); i++) {
            var field = measures.get(i);
            String key = field.getDataeaseName();
            if (key == null || field.isHide() || masks.containsKey(key) || field.getDeType() == null
                    || field.getDeType() < 2 || field.getDeType() > 4) continue;
            String method = method(basic, key);
            if ("sum".equals(method) && !additive(field)) continue;
            if (field.getCompareCalc() != null && field.getCompareCalc().getType() != null
                    && !"none".equals(field.getCompareCalc().getType())) continue;
            var alias = (detail ? SQLConstants.FIELD_ALIAS_X_PREFIX : SQLConstants.FIELD_ALIAS_Y_PREFIX).formatted(i);
            if ("setZero".equals(empty.get("emptyDataStrategy")) && controlled.contains(key)) {
                alias = "COALESCE(" + alias + ", 0)";
            }
            String expression = switch (method) {
                case "sum", "avg" -> "SUM(" + alias + ")";
                case "min" -> "MIN(" + alias + ")";
                case "max" -> "MAX(" + alias + ")";
                default -> null;
            };
            if (expression == null) continue;
            projection.add(expression);
            columns.add(new Metric(key, method));
        }
        String limit = "custom".equalsIgnoreCase(view.getResultMode()) ? " LIMIT " + view.getTotalItems() : "";
        String sql = "SELECT " + String.join(", ", projection) + " FROM (" + originSql + limit + ") mobile_totals";
        var data = fetch.apply(sql);
        if (data == null || data.size() != 1 || data.getFirst().length != projection.size()) return;
        String[] values = data.getFirst();
        long total = Long.parseLong(values[0]);
        long cities = Long.parseLong(values[1]);
        if (total != view.getTotalItems() || cities < 2 || cities > total) return;
        var row = new HashMap<String, String>();
        for (int i = 0; i < columns.size(); i++) {
            var column = columns.get(i);
            String raw = values[i + 2];
            if (raw == null || raw.isBlank()) continue;
            var value = new BigDecimal(raw);
            if ("avg".equals(column.method())) value = value.divide(BigDecimal.valueOf(total), MathContext.DECIMAL128);
            row.put(column.key(), value.stripTrailingZeros().toPlainString());
        }
        result.put("mobileCitySummary", Map.of("cityKey", request.getMobileCityKey(), "count", cities,
                "total", total, "row", row));
    }

    private static String method(Map<?, ?> basic, String key) {
        if (Boolean.TRUE.equals(basic.get("showSummary")) && basic.get("seriesSummary") instanceof List<?> options) {
            for (var item : options) {
                if (item instanceof Map<?, ?> option && key.equals(option.get("field"))) {
                    if (Boolean.FALSE.equals(option.get("show"))) return "hidden";
                    if (option.get("summary") instanceof String method) return method;
                }
            }
        }
        return "sum";
    }

    private static boolean additive(ChartViewFieldDTO field) {
        String method = field.getSummary();
        var formatter = field.getFormatterCfg();
        return (method == null || method.isBlank() || "sum".equalsIgnoreCase(method) || "count".equalsIgnoreCase(method))
                && (formatter == null || (!"percent".equals(formatter.getType())
                && (formatter.getSuffix() == null || !formatter.getSuffix().matches(".*[%％].*"))));
    }
}
