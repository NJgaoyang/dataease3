package io.dataease.chart.charts.impl.table;

import io.dataease.datasource.provider.CalciteProvider;
import io.dataease.engine.sql.SQLProvider;
import io.dataease.extensions.datasource.dto.DatasourceRequest;
import io.dataease.extensions.datasource.dto.DatasourceSchemaDTO;
import io.dataease.extensions.datasource.model.SQLMeta;
import io.dataease.extensions.datasource.model.SQLObj;
import io.dataease.extensions.view.dto.AxisFormatResult;
import io.dataease.extensions.view.dto.ChartAxis;
import io.dataease.extensions.view.dto.ChartExtRequest;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class MobileCitySummaryTest {
    private static ChartViewFieldDTO field(String key, int type) {
        var field = new ChartViewFieldDTO();
        field.setDataeaseName(key);
        field.setDeType(type);
        return field;
    }

    private static ChartViewDTO chart(String type) {
        var view = new ChartViewDTO();
        view.setType(type);
        view.setTotalItems(3);
        var request = new ChartExtRequest();
        request.setMobileCityKey("city");
        request.setPageSize(1L);
        request.setGoPage(1L);
        view.setChartExtRequest(request);
        view.setCustomAttr(Map.of("basicStyle", Map.of("showSummary", true, "seriesSummary", List.of(
                Map.of("field", "avg", "summary", "avg"),
                Map.of("field", "max", "summary", "max"),
                Map.of("field", "hidden", "show", false)))));
        return view;
    }

    private static AxisFormatResult axes(List<ChartViewFieldDTO> x, List<ChartViewFieldDTO> y) {
        return new AxisFormatResult(Map.of(ChartAxis.xAxis, x, ChartAxis.yAxis, y),
                Map.of("desensitizationList", Map.of("masked", true), "tablePageMode", "page"));
    }

    private static Map<String, Object> execute(ChartViewDTO view, AxisFormatResult format, String sql) {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:cards_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE sales(city VARCHAR(30), amount DECIMAL(20,2), org_id INT)");
        jdbc.update("INSERT INTO sales VALUES ('A',10.15,1),('A',20.25,1),('B',20,1),('C',5,1),('D',999,2)");
        var result = new HashMap<String, Object>();
        var queries = new AtomicInteger();
        MobileCitySummary.append(view, format, sql, new DatasourceRequest(), result, query -> {
            queries.incrementAndGet();
            return jdbc.query(query, (rs, n) -> {
                var values = new String[rs.getMetaData().getColumnCount()];
                for (int i = 0; i < values.length; i++) values[i] = rs.getString(i + 1);
                return values;
            });
        });
        assertEquals(1, queries.get());
        return result;
    }

    @Test
    void groupedResultUsesAuthorizedRowsAndCustomLimitOnly() {
        var view = chart("table-normal");
        view.setResultMode("custom");
        view.setTotalItems(2);
        var meta = new SQLMeta();
        meta.setTable(SQLObj.builder().tableName("sales").tableAlias("s").build());
        meta.setXFields(List.of(SQLObj.builder().fieldName("city").fieldAlias("f_ax_0").build()));
        meta.setYFields(List.of(SQLObj.builder().fieldName("SUM(amount)").fieldAlias("f_ay_0").build()));
        meta.setWhereTrees("org_id=1");
        var hidden = field("private", 2);
        hidden.setHide(true);
        var distinct = field("unique", 2);
        distinct.setSummary("count_distinct");
        var format = axes(List.of(field("city", 0)),
                List.of(field("amount", 2), hidden, field("masked", 2), field("hidden", 2), distinct));
        var result = execute(view, format, SQLProvider.createQuerySQL(meta, true, true, view));
        assertEquals(Map.of("cityKey", "city", "count", 2L, "total", 2L, "row", Map.of("amount", "50.4")),
                result.get("mobileCitySummary"));
    }

    @Test
    void detailCountsDistinctCitiesAndAveragesOriginalRows() {
        var view = chart("table-info");
        var format = axes(List.of(field("city", 0), field("avg", 2), field("max", 2)), List.of());
        String sql = "SELECT city f_ax_0, amount f_ax_1, amount f_ax_2 FROM sales WHERE org_id=1 AND amount>=10";
        assertEquals(Map.of("cityKey", "city", "count", 2L, "total", 3L, "row",
                Map.of("avg", "16.8", "max", "20.25")), execute(view, format, sql).get("mobileCitySummary"));
        view.setTotalItems(4);
        assertTrue(execute(view, format, sql).isEmpty());
        view.setTotalItems(2);
        assertTrue(execute(view, format, sql + " AND city='A'").isEmpty());
    }

    @Test
    void starRocksDialectTrimsCitiesWithoutAnsiTrimSyntax() {
        var view = chart("table-normal");
        view.setTotalItems(5);
        var format = axes(List.of(field("city", 0)), List.of(field("amount", 2)));
        var ds = new DatasourceSchemaDTO();
        ds.setId(1L);
        ds.setType("StarRocks");
        var source = new DatasourceRequest();
        source.setDsList(Map.of(1L, ds));
        source.setIsCross(false);
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:cards_" + UUID.randomUUID() + ";MODE=MySQL", "sa", ""));
        String sql = "SELECT ' A ' AS f_ax_0, 20 AS f_ay_0 UNION ALL SELECT 'A', 22 "
                + "UNION ALL SELECT 'B', 8 UNION ALL SELECT '  ', 3 UNION ALL SELECT NULL, 5";
        var result = new HashMap<String, Object>();
        MobileCitySummary.append(view, format, sql, source, result, query -> {
            var meta = new SQLMeta();
            meta.setTableDialect("sales");
            String converted = new CalciteProvider().rebuildSQL(query, meta, false, source.getDsList());
            assertFalse(converted.contains("TRIM(BOTH"));
            assertTrue(converted.contains("LTRIM") && converted.contains("RTRIM"));
            return jdbc.query(query, (rs, n) -> new String[]{rs.getString(1), rs.getString(2), rs.getString(3)});
        });
        assertEquals(Map.of("cityKey", "city", "count", 2L, "total", 5L, "row", Map.of("amount", "58")),
                result.get("mobileCitySummary"));

        source.setIsCross(true);
        MobileCitySummary.append(view, format, sql, source, new HashMap<>(), query -> {
            assertTrue(query.contains("NULLIF(TRIM("));
            return List.of();
        });
    }

    @Test
    void neverAggregatesUnboundOrMaskedDimensionsExportsOrLaterPages() {
        var view = chart("table-normal");
        var format = axes(List.of(field("city", 0), field("masked", 0)), List.of(field("amount", 2)));
        Runnable skip = () -> MobileCitySummary.append(view, format, "unused", new DatasourceRequest(), new HashMap<>(),
                sql -> fail("unexpected summary query"));
        for (String key : new String[]{null, "masked", "city) FROM sales", "unknown"}) {
            view.getChartExtRequest().setMobileCityKey(key);
            skip.run();
        }
        view.getChartExtRequest().setMobileCityKey("city");
        view.getChartExtRequest().setGoPage(2L);
        skip.run();
        view.getChartExtRequest().setGoPage(1L);
        view.setIsExcelExport(true);
        skip.run();
        view.setIsExcelExport(false);
        view.getChartExtRequest().setPageSize(10L);
        skip.run();
    }
}
