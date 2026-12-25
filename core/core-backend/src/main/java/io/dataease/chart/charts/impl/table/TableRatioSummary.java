package io.dataease.chart.charts.impl.table;

import io.dataease.constant.DeTypeConstants;
import io.dataease.constant.SQLConstants;
import io.dataease.engine.sql.SQLProvider;
import io.dataease.engine.trans.Quota2SQLObj;
import io.dataease.engine.utils.Utils;
import io.dataease.extensions.datasource.api.PluginManageApi;
import io.dataease.extensions.datasource.dto.DatasourceRequest;
import io.dataease.extensions.datasource.model.SQLMeta;
import io.dataease.extensions.datasource.model.SQLObj;
import io.dataease.extensions.view.dto.AxisFormatResult;
import io.dataease.extensions.view.dto.ChartAxis;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.extensions.view.util.FieldUtil;
import org.springframework.beans.BeanUtils;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/** 先对当前结果范围的分子、分母分别求和，再除一次。比例列自身只用于显示明细。 */
public final class TableRatioSummary {
    private TableRatioSummary() {}

    private static final Pattern RATIO_LABEL = Pattern.compile(
            "(?:率|比例|占比|佔比|比重|百分比|[%％]|(?:^|[ _-])(?:ratio|rate|percent|pct))\\s*$",
            Pattern.CASE_INSENSITIVE);

    public static boolean isRatio(ChartViewFieldDTO field) {
        var formatter = field.getFormatterCfg();
        if (formatter != null && ("percent".equalsIgnoreCase(formatter.getType())
                || formatter.getSuffix() != null && formatter.getSuffix().matches(".*[%％].*"))) return true;
        if (field.getCompareCalc() != null && "percent".equals(field.getCompareCalc().getType())) return true;
        return field.getChartShowName() != null && RATIO_LABEL.matcher(field.getChartShowName()).find()
                || field.getName() != null && RATIO_LABEL.matcher(field.getName()).find();
    }

    public static Map<?, ?> option(Map<?, ?> basic, String key) {
        if (basic.get("seriesSummary") instanceof List<?> options) {
            for (var item : options) {
                if (item instanceof Map<?, ?> option && key != null && key.equals(option.get("field"))) return option;
            }
        }
        return Map.of();
    }

    public static String method(Map<?, ?> basic, ChartViewFieldDTO field) {
        var config = option(basic, field.getDataeaseName());
        if (Boolean.FALSE.equals(config.get("show"))) return "hidden";
        if (config.get("summary") instanceof String method && !method.isBlank()
                && (!"sum".equals(method) || Boolean.TRUE.equals(config.get("manual")))) return method;
        // 旧模板的默认 sum 不能把聚合计算字段、去重人数或平均数当作可加指标。
        if (field.isAgg() || "count_distinct".equalsIgnoreCase(field.getSummary())
                || "avg".equalsIgnoreCase(field.getSummary())) return "recompute";
        if (isRatio(field)) return "ratio";
        if ("min".equalsIgnoreCase(field.getSummary())) return "min";
        if ("max".equalsIgnoreCase(field.getSummary())) return "max";
        return "sum";
    }

    private record Ratio(ChartViewFieldDTO field, int numerator, int denominator) {}

    // 字段为原始小数时由百分比格式乘 100。数值格式加 % 后缀的明细已经使用百分点。
    public static BigDecimal displayRatio(ChartViewFieldDTO field, BigDecimal value) {
        var formatter = field.getFormatterCfg();
        if (formatter != null && !"percent".equalsIgnoreCase(formatter.getType())
                && formatter.getSuffix() != null && formatter.getSuffix().matches(".*[%％].*")) {
            value = value.movePointRight(2);
        }
        return rounded(field, value);
    }

    private static final Pattern SCALE = Pattern.compile("(?is)^\\s*round\\s*\\(.*[,]\\s*([0-9]{1,2})\\s*\\)\\s*$");

    static BigDecimal rounded(ChartViewFieldDTO field, BigDecimal value) {
        if (field.isAgg() && field.getOriginName() != null) {
            var round = SCALE.matcher(field.getOriginName());
            if (round.matches()) return value.setScale(Integer.parseInt(round.group(1)), RoundingMode.HALF_UP);
        }
        return value;
    }

    static Map<String, BigDecimal> calculate(ChartViewDTO view, AxisFormatResult format, SQLMeta meta,
                                             DatasourceRequest source, PluginManageApi plugins,
                                             BiFunction<String, SQLMeta, List<String[]>> fetch) {
        var totals = new HashMap<String, BigDecimal>();
        var request = view.getChartExtRequest();
        boolean mobile = request != null && request.getMobileCityKey() != null
                && Long.valueOf(1L).equals(request.getGoPage());
        if (!(view.getCustomAttr().get("basicStyle") instanceof Map<?, ?> basic)
                || (!Boolean.TRUE.equals(basic.get("showSummary")) && !mobile)
                || !(basic.get("seriesSummary") instanceof List<?> options)
                || options.stream().noneMatch(o -> o instanceof Map<?, ?> m && "ratio".equals(m.get("summary")))) return totals;
        var context = format.getContext();
        if (!(context.get("allFields") instanceof List<?> fields)
                || !(context.get("filterableFieldIds") instanceof Set<?> allowed)
                || !(context.get("desensitizationList") instanceof Map<?, ?> masks)) return totals;
        boolean detail = "table-info".equals(view.getType());
        var measures = format.getAxisMap().get(detail ? ChartAxis.xAxis : ChartAxis.yAxis);
        if (measures == null || measures.isEmpty()) return totals;
        var visible = new HashMap<String, ChartViewFieldDTO>();
        for (var field : measures) {
            if (numeric(field) && !field.isHide() && allowed.contains(field.getId())
                    && !masks.containsKey(field.getDataeaseName())) visible.put(field.getDataeaseName(), field);
        }
        // ID 只用于查找已经授权的当前数据集元数据，不把前端字段名、表达式或别名拼入 SQL。
        var eligible = new HashMap<String, ChartViewFieldDTO>();
        var allFields = new ArrayList<ChartViewFieldDTO>();
        for (var item : fields) {
            if (!(item instanceof ChartViewFieldDTO field)) continue;
            allFields.add(field);
            if (numeric(field) && !field.isAgg() && !field.isHide() && field.getId() != null
                    && allowed.contains(field.getId()) && !masks.containsKey(field.getDataeaseName())
                    && !Boolean.TRUE.equals(field.getDesensitized())) eligible.put(field.getId().toString(), field);
        }
        var indexes = new LinkedHashMap<String, Integer>();
        var ratios = new ArrayList<Ratio>();
        for (var item : options) {
            if (!(item instanceof Map<?, ?> option) || !"ratio".equals(option.get("summary"))
                    || Boolean.FALSE.equals(option.get("show")) || !(option.get("field") instanceof String key)
                    || !visible.containsKey(key)) continue;
            var numerator = eligible.get(option.get("numeratorId"));
            var denominator = eligible.get(option.get("denominatorId"));
            if (numerator == null || denominator == null) continue;
            ratios.add(new Ratio(visible.get(key), indexes.computeIfAbsent(numerator.getId().toString(), ignored -> indexes.size()),
                    indexes.computeIfAbsent(denominator.getId().toString(), ignored -> indexes.size())));
        }
        if (ratios.isEmpty()) return totals;
        var operands = new ArrayList<ChartViewFieldDTO>();
        for (var id : indexes.keySet()) {
            var field = eligible.get(id);
            var operand = new ChartViewFieldDTO();
            BeanUtils.copyProperties(field, operand);
            operand.setSummary(detail ? null : "sum");
            operand.setSort(null);
            operand.setFilter(null);
            operands.add(operand);
        }
        var query = new SQLMeta();
        BeanUtils.copyProperties(meta, query);
        String sql = buildQuery(view, format, query, source, plugins, allFields, operands);
        if (sql == null) return totals;
        var data = fetch.apply(sql, query);
        if (data == null || data.size() != 1 || data.getFirst().length != operands.size()) return totals;
        var values = data.getFirst();
        for (var ratio : ratios) {
            String n = values[ratio.numerator()];
            String d = values[ratio.denominator()];
            if (n == null || d == null || n.isBlank() || d.isBlank()) continue;
            var divisor = new BigDecimal(d);
            if (divisor.signum() != 0) totals.put(ratio.field().getDataeaseName(),
                    displayRatio(ratio.field(), new BigDecimal(n).divide(divisor, MathContext.DECIMAL128)));
        }
        return totals;
    }

    private static String buildQuery(ChartViewDTO view, AxisFormatResult format, SQLMeta query,
                                     DatasourceRequest source, PluginManageApi plugins,
                                     List<ChartViewFieldDTO> allFields, List<ChartViewFieldDTO> operands) {
        // 在原始明细或分组结果上追加内部列，保留筛选、权限、聚合后过滤、排序和结果数限制。
        boolean detail = "table-info".equals(view.getType());
        var filters = query.getYWheres();
        var orders = query.getYOrders();
        var dialect = query.getYFieldsDialect();
        var origin = FieldUtil.transFields(allFields);
        var original = new ArrayList<SQLObj>();
        if (query.getYFields() != null) original.addAll(query.getYFields());

        Quota2SQLObj.quota2sqlObj(query, operands, origin, Boolean.TRUE.equals(source.getIsCross()),
                source.getDsList(), Utils.getParams(origin), view.getCalParams(), plugins);
        if (query.getYFields() == null || query.getYFields().size() != operands.size()) return null;
        var projections = new ArrayList<String>();
        for (var column : query.getYFields()) {
            String alias = SQLConstants.FIELD_ALIAS_Y_PREFIX.formatted(original.size());
            column.setFieldAlias(alias);
            original.add(column);
            projections.add("SUM(" + alias + ")");
        }
        if (dialect != null) query.getYFieldsDialect().putAll(dialect);
        query.setYFields(original);
        query.setYWheres(filters);
        query.setYOrders(orders);
        boolean limited = "custom".equalsIgnoreCase(view.getResultMode()) && view.getResultCount() != null;
        String inner = limited ? SQLProvider.createQuerySQL(query, !detail, true, view) + " LIMIT " + view.getResultCount()
                : SQLProvider.createQuerySQLNoSort(query, !detail, view);
        String sql = "SELECT " + String.join(", ", projections) + " FROM (" + inner + ") ratio_totals";
        return sql + emptyFilter(view, format);
    }

    static String emptyFilter(ChartViewDTO view, AxisFormatResult format) {
        String sql = "";
        if (view.getSenior() != null && view.getSenior().get("functionCfg") instanceof Map<?, ?> cfg
                && "ignoreData".equals(cfg.get("emptyDataStrategy"))
                && cfg.get("emptyDataFieldCtrl") instanceof List<?> controlled) {
            var allowed = (Set<?>) format.getContext().get("filterableFieldIds");
            var conditions = new ArrayList<String>();
            for (var axis : List.of(ChartAxis.xAxis, ChartAxis.yAxis)) {
                var columns = format.getAxisMap().get(axis);
                if (columns == null) continue;
                String prefix = axis == ChartAxis.xAxis ? SQLConstants.FIELD_ALIAS_X_PREFIX : SQLConstants.FIELD_ALIAS_Y_PREFIX;
                for (int i = 0; i < columns.size(); i++) {
                    if (controlled.contains(columns.get(i).getDataeaseName()) && allowed != null
                            && allowed.contains(columns.get(i).getId()))
                        conditions.add(prefix.formatted(i) + " IS NOT NULL");
                }
            }
            if (!conditions.isEmpty()) sql += " WHERE " + String.join(" AND ", conditions);
        }
        return sql;
    }

    private static boolean numeric(ChartViewFieldDTO field) {
        return DeTypeConstants.DE_INT.equals(field.getDeType()) || DeTypeConstants.DE_FLOAT.equals(field.getDeType());
    }
}
