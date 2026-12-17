package io.dataease.chart.charts.impl.table;

import io.dataease.api.chart.dto.PageInfo;
import io.dataease.constant.DeTypeConstants;
import io.dataease.constant.SQLConstants;
import io.dataease.engine.constant.ExtFieldConstant;
import io.dataease.engine.sql.SQLProvider;
import io.dataease.engine.trans.Quota2SQLObj;
import io.dataease.engine.utils.Utils;
import io.dataease.enterprise.security.QueryResultReuse;
import io.dataease.extensions.datasource.api.PluginManageApi;
import io.dataease.extensions.datasource.dto.DatasourceRequest;
import io.dataease.extensions.datasource.model.SQLMeta;
import io.dataease.extensions.datasource.model.SQLObj;
import io.dataease.extensions.view.dto.AxisFormatResult;
import io.dataease.extensions.view.dto.ChartAxis;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.extensions.view.util.FieldUtil;
import io.dataease.utils.IDUtils;
import org.springframework.beans.BeanUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/** 明细、汇总表及其导出共享同一份已经过权限校验的查询元数据。 */
final class TableTotals {
    private TableTotals() {}

    static PageInfo page(ChartViewDTO view) {
        var request = view.getChartExtRequest();
        var page = new PageInfo();
        page.setGoPage(request.getGoPage());
        Long size = request.getPageSize();
        if (size != null && request.getGoPage() != null) {
            if (size <= 0 || request.getGoPage() < 1) throw new IllegalArgumentException("Invalid table page");
            long offset = Math.multiplyExact(request.getGoPage() - 1, size);
            if ("custom".equalsIgnoreCase(view.getResultMode()) && view.getResultCount() != null) {
                size = Math.max(0, Math.min(view.getResultCount() - offset, size));
            }
        }
        page.setPageSize(size);
        return page;
    }

    static long pages(long total, long size) {
        return total <= 0 ? 0 : 1 + (total - 1) / size;
    }

    static void append(ChartViewDTO view, AxisFormatResult format, String originSql, SQLMeta meta,
                       DatasourceRequest source, Map<String, Object> result, PluginManageApi plugins,
                       BiFunction<String, SQLMeta, List<String[]>> fetch) {
        var request = view.getChartExtRequest();
        if (!(view.getCustomAttr().get("basicStyle") instanceof Map<?, ?> basic)) return;
        boolean export = Boolean.TRUE.equals(view.getIsExcelExport());
        boolean mobile = !export && Long.valueOf(1).equals(request.getGoPage())
                && (request.getMobileCityKey() != null || basic.get("mobileUpdatedField") instanceof String);
        if (!mobile && !Boolean.TRUE.equals(basic.get("showSummary"))) return;
        // 导出及移动详情的后续批次只需要明细。
        if (export && !Long.valueOf(1).equals(request.getGoPage())) return;
        boolean page = !mobile && !export && request.getPageSize() != null
                && view.getTotalItems() > request.getPageSize() && "page".equals(format.getContext().get("tablePageMode"))
                && !Boolean.TRUE.equals(source.getIsCross()) && source.getDsList() != null
                && source.getDsList().size() == 1
                && "StarRocks".equalsIgnoreCase(source.getDsList().values().iterator().next().getType());
        // 明细与权限照常查询。仅会话、报表版本、授权 SQL、参数及总计配置全部相同时确认复用。
        String tag = page ? QueryResultReuse.tableSummaryTag(originSql, meta, source.getTableFieldWithValues(),
                source.getDsList().keySet(), format.getAxisMap(), view.getSenior(), view.getCalParams(),
                view.getResultMode(), view.getResultCount(), view.getTotalItems(), basic) : null;
        if (tag != null && tag.equals(view.getCustomAttr().get("pageSummaryTag"))) {
            result.put("summaryTag", tag);
            result.put("summaryUnchanged", true);
            return;
        }
        // 没有分组的手机卡片只展示明细和更新时间，无需为表尾或指标公式额外取数。
        if (!mobile || request.getMobileCityKey() != null) {
            var totals = TableRatioSummary.calculate(view, format, meta, source, plugins, fetch);
            recompute(view, format, originSql, meta, source, plugins, fetch, basic, totals);
            closing(view, format, originSql, meta, fetch, basic, totals);
            if (!totals.isEmpty()) result.put("customSumResult", totals);
        }
        if (mobile) {
            MobileCitySummary.append(view, format, originSql, source, result, sql -> fetch.apply(sql, meta));
        } else if (page) {
            MobileCitySummary.appendPage(view, format, originSql, source, result, sql -> fetch.apply(sql, meta), false);
            if (tag != null && result.containsKey("fullSummary")) result.put("summaryTag", tag);
        }
    }

    // 期末库存以筛选结果中的最新时间为准，同一期内的多个城市一起计入。
    private static void closing(ChartViewDTO view, AxisFormatResult format, String originSql, SQLMeta meta,
                                BiFunction<String, SQLMeta, List<String[]>> fetch, Map<?, ?> basic,
                                Map<String, BigDecimal> totals) {
        if (!(basic.get("seriesSummary") instanceof List<?> options)
                || options.stream().noneMatch(o -> o instanceof Map<?, ?> m && "closing".equals(m.get("summary")))) return;
        if (!(format.getContext().get("filterableFieldIds") instanceof Set<?> allowed)
                || !(format.getContext().get("desensitizationList") instanceof Map<?, ?> masks)) return;
        var dimensions = format.getAxisMap().get(ChartAxis.xAxis);
        boolean detail = "table-info".equals(view.getType());
        var metrics = detail ? dimensions : format.getAxisMap().get(ChartAxis.yAxis);
        if (dimensions == null || metrics == null) return;
        String limit = "custom".equalsIgnoreCase(view.getResultMode()) && view.getResultCount() != null
                ? " LIMIT " + view.getResultCount() : "";
        String filter = TableRatioSummary.emptyFilter(view, format);
        for (int i = 0; i < dimensions.size(); i++) {
            var date = dimensions.get(i);
            if (!Integer.valueOf(1).equals(date.getDeType()) || date.getId() == null || date.isHide()
                    || !allowed.contains(date.getId()) || masks.containsKey(date.getDataeaseName())) continue;
            var columns = new LinkedHashMap<String, String>();
            for (int j = 0; j < metrics.size(); j++) {
                var metric = metrics.get(j);
                String key = metric.getDataeaseName();
                if (key == null || metric.isHide() || metric.getId() == null || !allowed.contains(metric.getId())
                        || masks.containsKey(key) || !"closing".equals(TableRatioSummary.method(basic, metric))
                        || !date.getId().toString().equals(TableRatioSummary.option(basic, key).get("periodId"))
                        || !(DeTypeConstants.DE_INT.equals(metric.getDeType()) || DeTypeConstants.DE_FLOAT.equals(metric.getDeType()))) continue;
                columns.put(key, "SUM(" + (detail ? SQLConstants.FIELD_ALIAS_X_PREFIX : SQLConstants.FIELD_ALIAS_Y_PREFIX).formatted(j) + ")");
            }
            if (columns.isEmpty()) continue;
            String period = SQLConstants.FIELD_ALIAS_X_PREFIX.formatted(i);
            String sql = "SELECT " + String.join(", ", columns.values()) + " FROM (" + originSql + limit
                    + ") closing_rows" + (filter.isEmpty() ? " WHERE " : filter + " AND ")
                    + period + " IS NOT NULL GROUP BY " + period + " ORDER BY " + period + " DESC LIMIT 1";
            var rows = fetch.apply(sql, meta);
            if (rows == null || rows.size() != 1 || rows.getFirst().length != columns.size()) continue;
            int index = 0;
            for (var key : columns.keySet()) {
                String value = rows.getFirst()[index++];
                if (value != null && !value.isBlank()) totals.put(key, new BigDecimal(value));
            }
        }
    }

    private static final Pattern REFERENCE = Pattern.compile("\\[([^\\]]+)]");

    private static boolean accessible(String expression, Set<?> allowed) {
        var matcher = REFERENCE.matcher(expression);
        while (matcher.find()) {
            try {
                if (!allowed.contains(Long.valueOf(matcher.group(1)))) return false;
            } catch (NumberFormatException invalid) {
                return false;
            }
        }
        return true;
    }

    // 复用原始指标表达式，去掉展示维度后只聚合一次。不能从各城市的去重数或柜效推算整体值。
    @SuppressWarnings("unchecked")
    private static void recompute(ChartViewDTO view, AxisFormatResult format, String originSql, SQLMeta meta,
                                  DatasourceRequest source, PluginManageApi plugins,
                                  BiFunction<String, SQLMeta, List<String[]>> fetch, Map<?, ?> basic,
                                  Map<String, BigDecimal> totals) {
        var context = format.getContext();
        if (!(context.get("filterableFieldIds") instanceof Set<?> allowed)
                || !(context.get("desensitizationList") instanceof Map<?, ?> masks)) return;
        boolean detail = "table-info".equals(view.getType());
        var fields = format.getAxisMap().get(detail ? ChartAxis.xAxis : ChartAxis.yAxis);
        if (fields == null) return;
        var output = new ArrayList<ChartViewFieldDTO>();
        var columns = new ArrayList<SQLObj>();
        var formulas = new ArrayList<ChartViewFieldDTO>();
        var targets = new ArrayList<ChartViewFieldDTO>();
        for (int i = 0; i < fields.size(); i++) {
            var field = fields.get(i);
            String key = field.getDataeaseName();
            if (key == null || field.isHide() || field.getId() == null || !allowed.contains(field.getId())
                    || masks.containsKey(key) || Boolean.TRUE.equals(field.getDesensitized())) continue;
            String method = TableRatioSummary.method(basic, field);
            if ("recompute".equals(method) && !detail && meta.getYFields() != null && i < meta.getYFields().size()
                    && (field.isAgg() || "count_distinct".equalsIgnoreCase(field.getSummary())
                    || "avg".equalsIgnoreCase(field.getSummary()))) {
                output.add(field);
                columns.add(meta.getYFields().get(i));
            } else if ("custom".equals(method)) {
                var option = TableRatioSummary.option(basic, key);
                if (!(option.get("originName") instanceof String expression) || expression.isBlank()
                        || !accessible(expression, allowed)) continue;
                var formula = new ChartViewFieldDTO();
                formula.setSummary("");
                formula.setOriginName(expression);
                formula.setDeType(DeTypeConstants.DE_FLOAT);
                formula.setId(IDUtils.snowID());
                formula.setExtField(ExtFieldConstant.EXT_CALC);
                formulas.add(formula);
                targets.add(field);
            }
        }
        if (columns.isEmpty() && formulas.isEmpty()) return;
        var query = new SQLMeta();
        BeanUtils.copyProperties(meta, query);
        if (!formulas.isEmpty()) {
            var all = (List<ChartViewFieldDTO>) context.get("allFields");
            var origin = new ArrayList<>(FieldUtil.transFields(all));
            var params = Utils.getParams(origin);
            origin.addAll(formulas);
            Quota2SQLObj.quota2sqlObj(query, formulas, origin, Boolean.TRUE.equals(source.getIsCross()),
                    source.getDsList(), params, view.getCalParams(), plugins);
            if (meta.getYFieldsDialect() != null) query.getYFieldsDialect().putAll(meta.getYFieldsDialect());
            for (int i = 0; i < formulas.size(); i++) {
                var column = query.getYFields().get(i);
                column.setFieldAlias("de_formula_" + i);
                columns.add(column);
                output.add(targets.get(i));
            }
        }
        query.setXFields(List.of());
        query.setYFields(columns);
        query.setYWheres(List.of());
        boolean limited = "custom".equalsIgnoreCase(view.getResultMode()) && view.getResultCount() != null
                && view.getTotalItems() >= view.getResultCount();
        String empty = TableRatioSummary.emptyFilter(view, format);
        boolean restricted = limited || !empty.isEmpty() || meta.getYWheres() != null && !meta.getYWheres().isEmpty();
        if (restricted && meta.getXFields() != null && !meta.getXFields().isEmpty()) {
            String selected = originSql + (limited ? " LIMIT " + view.getResultCount() : "");
            // StarRocks 不接受带 OR 的关联 EXISTS。先从已授权的结果选出维度组合，
            // 再关联原始行，既匹配空维度，也避免重复组合放大汇总。
            var keys = new ArrayList<String>();
            var terms = new ArrayList<String>();
            for (var dimension : meta.getXFields()) {
                keys.add(dimension.getFieldAlias());
                String left = dimension.getFieldName();
                String right = "eligible." + dimension.getFieldAlias();
                terms.add("(" + left + " = " + right + " OR (" + left + " IS NULL AND " + right + " IS NULL))");
            }
            var table = meta.getTable();
            String eligible = "SELECT DISTINCT " + String.join(", ", keys) + " FROM (" + selected + ") eligible_rows" + empty;
            String joined = table.getTableName() + " " + table.getTableAlias() + " INNER JOIN (" + eligible
                    + ") eligible ON " + String.join(" AND ", terms);
            query.setTable(SQLObj.builder().tableName(joined).build());
        }
        var rows = fetch.apply(SQLProvider.createQuerySQLNoSort(query, false, view), query);
        if (rows == null || rows.size() != 1 || rows.getFirst().length != output.size()) return;
        var values = rows.getFirst();
        for (int i = 0; i < values.length; i++) {
            if (values[i] == null || values[i].isBlank()) continue;
            var field = output.get(i);
            totals.put(field.getDataeaseName(), TableRatioSummary.rounded(field, new BigDecimal(values[i])));
        }
    }
}
