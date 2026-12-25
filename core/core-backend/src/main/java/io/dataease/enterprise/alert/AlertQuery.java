package io.dataease.enterprise.alert;

import io.dataease.chart.charts.impl.table.TableRatioSummary;
import io.dataease.chart.dao.auto.mapper.CoreChartViewRepository;
import io.dataease.chart.manage.ChartDataManage;
import io.dataease.chart.manage.ChartViewManege;
import io.dataease.chart.manage.ChartViewQueryManage;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.CommonConstants;
import io.dataease.dao.auto.entity.CoreChartView;
import io.dataease.enterprise.security.DataPolicyRevision;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.VisualizationResourceGuard;
import io.dataease.extensions.view.dto.*;
import io.dataease.visualization.dao.auto.mapper.DataVisualizationInfoRepository;
import io.dataease.visualization.utils.VisualizationUtils;
import io.dataease.visualization.utils.VisualizationUtils.ChartLocation;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static io.dataease.enterprise.alert.AlertSpec.*;

@Service
@RequiredArgsConstructor
public class AlertQuery {
    private final DataVisualizationInfoRepository dashboards;
    private final CoreChartViewRepository charts;
    private final VisualizationResourceGuard guard;
    private final ChartViewManege views;
    private final ChartViewQueryManage fields;
    private final ChartDataManage data;
    private final DataPolicyRevision policy;

    public record Option(String id, String label) {}
    public record Options(String dashboardId, String title, List<Option> metrics, List<Option> dates, List<Option> groups) {}
    record Sample(Long dashboard, String label, AlertEvaluation evaluation, DataPolicyRevision.Versions versions,
                  long publication) {}

    public List<Option> dashboards() {
        Long org = EnterpriseIdentityContext.requireVerifiedActor().organizationId();
        return dashboards.alertDashboards(org).stream()
                .map(d -> new Option(d.getId().toString(), d.getName())).toList();
    }

    public List<Option> charts(Long dashboard) {
        var resource = guard.canvas(dashboard, AuthEnum.EXPORT_VIEW);
        check(Objects.equals(resource.getOrgId(), EnterpriseIdentityContext.requireVerifiedActor().organizationId())
                && "dashboard".equals(resource.getType()) && resource.getStatus() != null && resource.getStatus() > 0);
        var locations = VisualizationUtils.visibleChartLocations(resource.getComponentData());
        if (locations.isEmpty()) return List.of();
        var byId = new HashMap<Long, CoreChartView>();
        for (var chart : charts.findBySceneIdAndIdIn(dashboard, locations.keySet())) {
            if (chart.getTableId() != null) byId.put(chart.getId(), chart);
        }
        var labels = new LinkedHashMap<Long, String>();
        var counts = new HashMap<String, Integer>();
        locations.forEach((id, location) -> {
            var chart = byId.get(id);
            if (chart == null) return;
            String label = title(chart.getTitle(), chart.getType(), location);
            labels.put(id, label);
            counts.merge(label, 1, Integer::sum);
        });
        var used = new HashSet<String>();
        var options = new ArrayList<Option>();
        labels.forEach((id, label) -> {
            String base = counts.get(label) > 1 ? contextualTitle(label, locations.get(id)) : label;
            String unique = base;
            for (int n = 2; !used.add(unique); n++) unique = base + "（" + n + "）";
            options.add(new Option(id.toString(), unique));
        });
        return options;
    }

    private static final Set<String> DEFAULT_TABLE_TITLES = Set.of(
            "汇总表", "明细表", "透视表", "匯總表", "明細表", "透視表", "Summary table", "Details table", "Pivot table");

    private static String title(String title, String type, ChartLocation location) {
        String name = title == null ? "" : title.strip();
        if (name.isEmpty() || DEFAULT_TABLE_TITLES.contains(name)) {
            if (!location.name().isEmpty() && !DEFAULT_TABLE_TITLES.contains(location.name())) return location.name();
            if (!location.tab().isEmpty()) return location.tab();
        }
        return name.isEmpty() ? Objects.toString(type, "图表") : name;
    }

    private static String contextualTitle(String title, ChartLocation location) {
        String tab = location.tab();
        String label = tab.isEmpty() || tab.equals(title) ? title : tab + " / " + title;
        return location.heading().isEmpty() ? label : location.heading() + " / " + label;
    }

    private record Source(ChartViewDTO view, Map<String, ChartViewFieldDTO> available, Options options) {}

    private Source source(Long chartId) {
        var ref = guard.chart(chartId, "core", AuthEnum.EXPORT_VIEW);
        var dashboard = guard.canvas(ref.sceneId(), AuthEnum.READ);
        check(Objects.equals(dashboard.getOrgId(), EnterpriseIdentityContext.requireVerifiedActor().organizationId())
                && "dashboard".equals(dashboard.getType()) && !Objects.equals(dashboard.getPid(), -1L)
                && dashboard.getStatus() != null && dashboard.getStatus() > 0);
        var location = VisualizationUtils.visibleChartLocations(dashboard.getComponentData()).get(chartId);
        check(location != null);
        guard.checkChartInput(chartId, ref.sceneId(), ref.tableId(), false);
        var view = views.getDetails(chartId, "core");
        check(view != null && Objects.equals(view.getSceneId(), ref.sceneId()) && ref.tableId() != null
                && Objects.equals(view.getTableId(), ref.tableId()) && !Boolean.TRUE.equals(view.getIsPlugin())
                && !CommonConstants.VIEW_DATA_FROM.TEMPLATE.equalsIgnoreCase(view.getDataFrom()));
        var available = new LinkedHashMap<String, ChartViewFieldDTO>();
        fields.listByDQ(ref.tableId(), chartId, view).values().stream().flatMap(Collection::stream)
                .filter(f -> !f.isHide() && !Boolean.TRUE.equals(f.getDesensitized()))
                .forEach(f -> available.put(f.getId().toString(), f));
        var metrics = new ArrayList<Option>();
        var groups = new ArrayList<Option>();
        var dates = new ArrayList<Option>();
        for (var field : available.values()) {
            if (Integer.valueOf(1).equals(field.getDeType()) && !field.isAgg()) dates.add(option(field));
        }
        for (var field : axes(view.getXAxis())) {
            if (!allowed(field, available)) continue;
            if ("table-info".equals(view.getType()) && numeric(field)) metrics.add(option(field));
            else if (!field.isAgg()) groups.add(option(field));
        }
        for (var field : axes(view.getYAxis())) {
            if (allowed(field, available)) metrics.add(option(field));
        }
        String label = dashboard.getName() + " / " + title(view.getTitle(), view.getType(), location);
        return new Source(view, available, new Options(ref.sceneId().toString(), label, metrics, dates, groups));
    }

    private static boolean numeric(ChartViewFieldDTO field) {
        return Integer.valueOf(2).equals(field.getDeType()) || Integer.valueOf(3).equals(field.getDeType());
    }

    private static boolean allowed(ChartViewFieldDTO field, Map<String, ChartViewFieldDTO> available) {
        return field != null && !field.isHide() && available.containsKey(String.valueOf(field.getId()));
    }

    private static Option option(ChartViewFieldDTO field) {
        var name = field.getChartShowName();
        return new Option(field.getId().toString(), name == null || name.isBlank() ? field.getName() : name);
    }

    private static List<ChartViewFieldDTO> axes(List<ChartViewFieldDTO> fields) {
        return fields == null ? List.of() : fields;
    }

    public Options options(Long chartId) { return source(chartId).options(); }

    private record Projection(ChartViewFieldDTO metric, List<ChartViewFieldDTO> measures, boolean ratio) {}

    private Projection project(Source source, AlertSpec spec) {
        var options = source.options();
        if (options.metrics().stream().filter(f -> f.id().equals(spec.metricId())).count() != 1) throw unsupported();
        if (spec.period() != Period.ALL) check(options.dates().stream().anyMatch(f -> f.id().equals(spec.dateId())));
        if (spec.grouped()) check(options.groups().stream().anyMatch(f -> f.id().equals(spec.groupId())));
        var view = source.view();
        var metric = ("table-info".equals(view.getType()) ? axes(view.getXAxis()) : axes(view.getYAxis())).stream()
                .filter(f -> !f.isHide() && spec.metricId().equals(String.valueOf(f.getId()))).findFirst().orElseThrow(AlertSpec::invalid);
        var basic = view.getCustomAttr() != null && view.getCustomAttr().get("basicStyle") instanceof Map<?, ?> map
                ? map : Map.of();
        var field = source.available().get(spec.metricId());
        metric.setAgg(field.isAgg());
        var method = TableRatioSummary.method(basic, metric);
        if ("ratio".equals(method)) {
            var cfg = TableRatioSummary.option(basic, metric.getDataeaseName());
            var numerator = source.available().get(String.valueOf(cfg.get("numeratorId")));
            var denominator = source.available().get(String.valueOf(cfg.get("denominatorId")));
            if (numerator == null || denominator == null || !numeric(numerator) || !numeric(denominator)
                    || numerator.isAgg() || denominator.isAgg() || numerator.getId() <= 0 || denominator.getId() <= 0) {
                throw unsupported();
            }
            numerator.setSummary("sum");
            denominator.setSummary("sum");
            return new Projection(metric, List.of(numerator, denominator), true);
        }
        if ("closing".equals(method) || !field.isAgg() && TableRatioSummary.isRatio(metric)) throw unsupported();
        if (!field.isAgg() && !"table-info".equals(view.getType()) && metric.getSummary() != null
                && !metric.getSummary().isBlank()) field.setSummary(metric.getSummary());
        return new Projection(metric, List.of(field), false);
    }

    private static io.dataease.exception.DEException unsupported() {
        return io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.VALIDATION, "i18n_metric_unsupported");
    }

    public void validate(AlertSpec spec) {
        spec.validate();
        project(source(id(spec.chartId())), spec);
    }

    Sample sample(AlertSpec spec, LocalDate date) throws Exception {
        spec.validate();
        Long chart = id(spec.chartId());
        var ref = guard.chart(chart, "core", AuthEnum.EXPORT_VIEW);
        var versions = policy.versions(List.of(ref.tableId()));
        long publication = policy.publicationCurrent(ref.sceneId());
        Source source = source(chart);
        var projection = project(source, spec);
        var result = AlertEvaluation.evaluate(spec, date, window -> {
            // calcData mutates its arguments. Reload the persisted filters and recompute every period independently.
            var view = views.getDetails(chart, "core");
            check(ref.tableId().equals(view.getTableId()) && ref.sceneId().equals(view.getSceneId()));
            return read(view, spec, window, projection, source.available());
        });
        String label = source.options().title() + " / " + option(projection.metric()).label();
        var sample = new Sample(ref.sceneId(), label, result, versions, publication);
        recheck(chart, sample);
        return sample;
    }

    void recheck(Long chart, Sample sample) {
        var ref = guard.chart(chart, "core", AuthEnum.EXPORT_VIEW);
        guard.checkChartInput(chart, ref.sceneId(), ref.tableId(), false);
        check(sample.dashboard().equals(ref.sceneId()) && sample.publication() == policy.publicationCurrent(ref.sceneId())
                && sample.versions().equals(policy.versions(List.of(ref.tableId()))));
    }

    private Map<String, BigDecimal> read(ChartViewDTO view, AlertSpec spec, Window window, Projection projection,
                                         Map<String, ChartViewFieldDTO> available) throws Exception {
        // Use the same grouped SQL and row/column policy path as Excel. Never aggregate a page of rendered values.
        view.setType("table-normal");
        view.setRender("antv");
        view.setIsExcelExport(true);
        view.setResultCount(1001);
        view.setCustomAttr(Map.of("basicStyle", Map.of("tablePageMode", "scroll")));
        view.setSenior(Map.of());
        view.setSortPriority(List.of());
        view.setDrillFields(List.of());
        view.setXAxis(spec.grouped() ? List.of(available.get(spec.groupId())) : List.of());
        view.setXAxisExt(List.of());
        view.setYAxisExt(List.of());
        view.setExtBubble(List.of());
        view.setExtStack(List.of());
        view.setExtLabel(List.of());
        view.setExtTooltip(List.of());
        view.setExtColor(List.of());
        var measures = new ArrayList<>(projection.measures());
        boolean countAdded = !"-1".equals(spec.metricId());
        if (countAdded) measures.add(Objects.requireNonNull(available.get("-1")));
        view.setYAxis(measures);
        ChartExtRequest request = new ChartExtRequest();
        request.setCache(false);
        if (window.start() != null) {
            ZoneId zone = ZoneId.systemDefault();
            var filter = new ChartExtFilterDTO();
            filter.setFieldId(spec.dateId());
            filter.setOperator("between");
            filter.setValue(List.of(String.valueOf(window.start().atStartOfDay(zone).toInstant().toEpochMilli()),
                    String.valueOf(window.end().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1)));
            request.setFilter(List.of(filter));
        }
        view.setChartExtRequest(request);
        var result = data.calcData(view);
        if (result.getData() == null || !(result.getData().get("sourceData") instanceof List<?> rows))
            throw new IllegalStateException("Invalid metric result");
        if (rows.size() > 1000) throw unsupported();
        Map<String, BigDecimal> values = new LinkedHashMap<>();
        int offset = spec.grouped() ? 1 : 0;
        for (Object item : rows) {
            if (!(item instanceof Object[] row) || row.length != offset + measures.size()) throw invalid();
            if (new BigDecimal(row[row.length - 1].toString()).signum() == 0) continue;
            String key = spec.grouped() ? Objects.toString(row[0], "(空)") : "汇总";
            check(!values.containsKey(key) && key.length() <= 120);
            BigDecimal value = number(row[offset]);
            if (projection.ratio()) {
                var divisor = number(row[offset + 1]);
                value = value == null || divisor == null || divisor.signum() == 0 ? null
                        : TableRatioSummary.displayRatio(projection.metric(), value.divide(divisor, MathContext.DECIMAL128));
            }
            values.put(key, value);
        }
        return values;
    }

    private static BigDecimal number(Object value) {
        return value == null || value.toString().isBlank() ? null : new BigDecimal(value.toString());
    }
}
