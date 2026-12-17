package io.dataease.chart.charts.impl.table;

import io.dataease.constant.DeTypeConstants;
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
import java.util.Set;
import java.util.function.Function;

/** 对经过权限、筛选、分组和排序的原查询做一次外层聚合，PC 与手机共用统计口径。 */
final class MobileCitySummary {
    private MobileCitySummary() {}

    private record Metric(String key, String method) {}

    static void append(ChartViewDTO view, AxisFormatResult format, String originSql, DatasourceRequest source,
                       Map<String, Object> result, Function<String, List<String[]>> fetch) {
        appendPage(view, format, originSql, source, result, fetch, true);
    }

    static void appendPage(ChartViewDTO view, AxisFormatResult format, String originSql, DatasourceRequest source,
                           Map<String, Object> result, Function<String, List<String[]>> fetch, boolean mobile) {
        var request = view.getChartExtRequest();
        if (request == null || Boolean.TRUE.equals(view.getIsExcelExport()) || request.getPageSize() == null
                || mobile && !Long.valueOf(1).equals(request.getGoPage())
                || view.getTotalItems() <= request.getPageSize() || request.getPageSize() < 1
                || !"page".equals(format.getContext().get("tablePageMode"))) return;
        if (!(format.getContext().get("desensitizationList") instanceof Map<?, ?> masks)) return;
        if (!(view.getCustomAttr().get("basicStyle") instanceof Map<?, ?> basic)) return;
        var dimensions = format.getAxisMap().get(ChartAxis.xAxis);
        boolean detail = "table-info".equals(view.getType());
        var measures = detail ? dimensions : format.getAxisMap().get(ChartAxis.yAxis);
        if (dimensions == null) return;
        String city = null;
        String updated = null;
        var allowed = format.getContext().get("filterableFieldIds");
        for (int i = 0; mobile && i < dimensions.size(); i++) {
            var field = dimensions.get(i);
            if (field.isHide() || Boolean.TRUE.equals(field.getDesensitized()) || field.getDataeaseName() == null
                    || masks.containsKey(field.getDataeaseName())) continue;
            if (field.getDataeaseName().equals(request.getMobileCityKey()) && DeTypeConstants.DE_STRING.equals(field.getDeType())) {
                city = SQLConstants.FIELD_ALIAS_X_PREFIX.formatted(i);
            }
            if (field.getId() != null && field.getId().toString().equals(basic.get("mobileUpdatedField"))
                    && DeTypeConstants.DE_TIME.equals(field.getDeType()) && allowed instanceof Set<?> ids
                    && ids.contains(field.getId())) {
                updated = SQLConstants.FIELD_ALIAS_X_PREFIX.formatted(i);
            }
        }
        if (mobile && city == null) {
            if (updated == null) return;
            measures = List.of();
        }
        if (measures == null) return;

        // 只使用引擎生成的轴别名和白名单函数，字段名和汇总配置均不直接拼入 SQL。
        var projection = new ArrayList<String>();
        projection.add("COUNT(*)");
        // Calcite 会把 TRIM 改写为 TRIM(BOTH ' ' FROM ...)，StarRocks 无法解析该语法。
        var sources = source.getDsList();
        boolean starRocks = Boolean.FALSE.equals(source.getIsCross()) && sources != null && sources.size() == 1
                && "StarRocks".equalsIgnoreCase(sources.values().iterator().next().getType());
        if (city != null) {
            String trimmedCity = starRocks ? "LTRIM(RTRIM(" + city + "))" : "TRIM(" + city + ")";
            projection.add("COUNT(DISTINCT NULLIF(" + trimmedCity + ", ''))");
        }
        var columns = new ArrayList<Metric>();
        Map<?, ?> empty = view.getSenior() != null && view.getSenior().get("functionCfg") instanceof Map<?, ?> cfg
                ? cfg : Map.of();
        var controlled = empty.get("emptyDataFieldCtrl") instanceof List<?> keys ? keys : List.of();
        String filter = TableRatioSummary.emptyFilter(view, format);
        if ("ignoreData".equals(empty.get("emptyDataStrategy")) && !controlled.isEmpty() && filter.isEmpty()) return;
        var full = new HashMap<String, Object>();
        full.put("SUMMARY", true);
        var computed = result.get("customSumResult") instanceof Map<?, ?> values ? values : Map.of();
        for (int i = 0; i < measures.size(); i++) {
            var field = measures.get(i);
            String key = field.getDataeaseName();
            if (key == null || field.isHide() || masks.containsKey(key) || field.getDeType() == null
                    || detail && (field.getDeType() < 2 || field.getDeType() > 4)) continue;
            String method = TableRatioSummary.method(basic, field);
            if ("hidden".equals(method)) continue;
            if (List.of("ratio", "custom", "recompute", "closing").contains(method)) {
                full.put(key, computed.get(key) == null ? "—" : computed.get(key));
                continue;
            }
            if (field.getCompareCalc() != null && field.getCompareCalc().getType() != null
                    && !"none".equals(field.getCompareCalc().getType())) {
                if (!mobile) return;
                continue;
            }
            if (mobile && "sum".equals(method) && !additive(field)
                    && !Boolean.TRUE.equals(TableRatioSummary.option(basic, key).get("manual"))) continue;
            var alias = (detail ? SQLConstants.FIELD_ALIAS_X_PREFIX : SQLConstants.FIELD_ALIAS_Y_PREFIX).formatted(i);
            if ("setZero".equals(empty.get("emptyDataStrategy")) && controlled.contains(key)) {
                alias = "COALESCE(" + alias + ", 0)";
            }
            String expression = switch (method) {
                case "avg" -> "AVG(" + alias + ")";
                case "sum", "avgZero" -> "SUM(" + alias + ")";
                case "min" -> "MIN(" + alias + ")";
                case "max" -> "MAX(" + alias + ")";
                default -> null;
            };
            if (expression == null) {
                if (!mobile) return;
                continue;
            }
            projection.add(expression);
            columns.add(new Metric(key, method));
        }
        int timestamp = projection.size();
        if (updated != null) projection.add("MAX(" + updated + ")");
        if (!mobile && columns.isEmpty()) {
            result.put("fullSummary", full);
            return;
        }
        String limit = "custom".equalsIgnoreCase(view.getResultMode()) ? " LIMIT " + view.getTotalItems() : "";
        String sql = "SELECT " + String.join(", ", projection) + " FROM (" + originSql + limit + ") mobile_totals" + filter;
        var data = fetch.apply(sql);
        if (data == null || data.size() != 1 || data.getFirst().length != projection.size()) return;
        String[] values = data.getFirst();
        long total = Long.parseLong(values[0]);
        if (filter.isEmpty() ? total != view.getTotalItems() : total > view.getTotalItems()) return;
        if (updated != null && values[timestamp] != null && !values[timestamp].isBlank()) {
            result.put("mobileUpdatedAt", values[timestamp]);
        }
        long cities = city != null ? Long.parseLong(values[1]) : 0;
        if (mobile && (cities < 2 || cities > total)) return;
        var row = new HashMap<String, String>();
        for (int i = 0; i < columns.size(); i++) {
            var column = columns.get(i);
            String raw = values[i + (mobile ? 2 : 1)];
            if (raw == null && "avgZero".equals(column.method())) raw = "0";
            if (raw == null || raw.isBlank()) continue;
            var value = new BigDecimal(raw);
            if ("avgZero".equals(column.method()) && total > 0) value = value.divide(BigDecimal.valueOf(total), MathContext.DECIMAL128);
            row.put(column.key(), value.stripTrailingZeros().toPlainString());
            full.put(column.key(), value);
        }
        if (!mobile) result.put("fullSummary", full);
        else result.put("mobileCitySummary", Map.of("cityKey", request.getMobileCityKey(), "count", cities,
                "total", view.getTotalItems(), "row", row));
    }

    private static boolean additive(ChartViewFieldDTO field) {
        String method = field.getSummary();
        return !TableRatioSummary.isRatio(field) && (method == null || method.isBlank()
                || "sum".equalsIgnoreCase(method) || "count".equalsIgnoreCase(method));
    }
}
