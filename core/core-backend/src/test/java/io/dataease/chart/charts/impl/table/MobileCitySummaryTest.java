package io.dataease.chart.charts.impl.table;

import io.dataease.chart.manage.ExcelExportContentService;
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

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    private static ChartViewFieldDTO metric(String name, long id) {
        var field = field(name, 3);
        field.setId(id);
        field.setExtField(0);
        field.setOriginName(name);
        field.setGroupType("q");
        return field;
    }

    @Test
    void configuredRatioSumsAuthorizedRowsBeforeDividingForGroupedAndDetailTables() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:ratios_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE sales(city VARCHAR(10), wins INT, visits INT, conversion DECIMAL(20,8), org_id INT, day_id INT)");
        jdbc.update("INSERT INTO sales VALUES ('A',1,2,0.5,1,1),('B',9,98,0.0918367,1,1),"
                + "('C',50,100,0.5,2,1),('A',20,20,1,1,2),('D',0,0,NULL,1,3),('E',0,200,0,1,4)");
        var rate = metric("conversion", 3L);
        var wins = metric("wins", 9007199254740993L);
        var visits = metric("visits", 2L);
        var ds = new DatasourceSchemaDTO();
        ds.setId(1L);
        ds.setType("StarRocks");
        var source = new DatasourceRequest();
        source.setIsCross(false);
        source.setDsList(Map.of(1L, ds));
        var provider = new CalciteProvider();
        var city = field("city", 0);
        var context = new HashMap<String, Object>();
        context.put("desensitizationList", Map.of());
        context.put("filterableFieldIds", Set.of(wins.getId(), 2L, 3L));
        context.put("allFields", List.of(wins, visits, rate));
        for (var type : List.of("table-normal", "table-info")) {
            boolean detail = "table-info".equals(type);
            var view = chart(type);
            var option = Map.of("field", "conversion", "summary", "ratio",
                    "numeratorId", wins.getId().toString(), "denominatorId", "2");
            view.setCustomAttr(Map.of("basicStyle", Map.of("showSummary", true, "seriesSummary", List.of(option))));
            var axes = new AxisFormatResult(Map.of(ChartAxis.xAxis, detail ? List.of(city, rate) : List.of(city),
                    ChartAxis.yAxis, detail ? List.<ChartViewFieldDTO>of() : List.of(rate)), context);
            var meta = new SQLMeta();
            meta.setTable(SQLObj.builder().tableName("sales").tableAlias("s").build());
            meta.setTableDialect("sales");
            var cityCol = SQLObj.builder().fieldName("s.city").fieldAlias("f_ax_0").build();
            var rateCol = SQLObj.builder().fieldName(detail ? "s.conversion" : "SUM(s.conversion)")
                    .fieldAlias(detail ? "f_ax_1" : "f_ay_0").build();
            meta.setXFields(detail ? List.of(cityCol, rateCol) : List.of(cityCol));
            meta.setYFields(detail ? List.of() : List.of(rateCol));
            meta.setWhereTrees("s.org_id=1");
            meta.setExtWheres("s.day_id=1");
            java.util.function.Supplier<BigDecimal> value = () -> TableRatioSummary.calculate(view, axes, meta, source,
                    null, (sql, query) -> {
                        String converted = provider.rebuildSQL(sql, query, false, source.getDsList());
                        return jdbc.query(converted, (rs, n) -> new String[]{rs.getString(1), rs.getString(2)});
                    }).get("conversion");
            assertEquals(0, new BigDecimal("0.1").compareTo(value.get()));
            view.getChartExtRequest().setGoPage(2L);
            assertEquals(0, new BigDecimal("0.1").compareTo(value.get()));
            view.setResultMode("custom");
            view.setResultCount(1);
            assertEquals(0, new BigDecimal("0.5").compareTo(value.get()));
            view.setResultMode("all");
            meta.setCustomWheres("s.city='A'");
            assertEquals(0, new BigDecimal("0.5").compareTo(value.get()));
            meta.setCustomWheres(null);
            meta.setExtWheres("s.day_id=3");
            assertNull(value.get());
            meta.setExtWheres("s.day_id=4");
            assertEquals(0, value.get().signum());
            assertEquals(detail ? 0 : 1, meta.getYFields().size());
            context.put("filterableFieldIds", Set.of(2L, 3L));
            assertTrue(TableRatioSummary.calculate(view, axes, meta, source, null,
                    (sql, query) -> fail("unreadable operand")).isEmpty());
            context.put("filterableFieldIds", Set.of(wins.getId(), 2L, 3L));
            context.put("desensitizationList", Map.of("visits", true));
            assertTrue(TableRatioSummary.calculate(view, axes, meta, source, null,
                    (sql, query) -> fail("masked operand")).isEmpty());
            context.put("desensitizationList", Map.of());
        }
    }

    @Test
    void mobileRatiosShareOneQueryAndMissingOrHiddenMetricsAreNotReturned() {
        var one = metric("first", 1L);
        var two = metric("second", 2L);
        var hidden = metric("hidden", 3L);
        hidden.setHide(true);
        var source = new DatasourceRequest();
        var ds = new DatasourceSchemaDTO();
        ds.setType("StarRocks");
        source.setDsList(Map.of(1L, ds));
        source.setIsCross(false);
        var context = new HashMap<String, Object>();
        context.put("desensitizationList", Map.of());
        context.put("filterableFieldIds", Set.of(1L, 2L, 3L, 11L, 12L, 13L));
        context.put("allFields", List.of(one, two, hidden, metric("a", 11L), metric("b", 12L), metric("n", 13L)));
        var format = new AxisFormatResult(Map.of(ChartAxis.xAxis, List.of(field("city", 0)),
                ChartAxis.yAxis, List.of(one, two, hidden)), context);
        var view = chart("table-normal");
        view.setCustomAttr(Map.of("basicStyle", Map.of("showSummary", false, "seriesSummary", List.of(
                Map.of("field", "first", "summary", "ratio", "numeratorId", "11", "denominatorId", "13"),
                Map.of("field", "second", "summary", "ratio", "numeratorId", "12", "denominatorId", "13"),
                Map.of("field", "hidden", "summary", "ratio", "numeratorId", "12", "denominatorId", "11"),
                Map.of("field", "first", "summary", "ratio", "numeratorId", "unknown", "denominatorId", "13")))));
        var meta = new SQLMeta();
        meta.setTable(SQLObj.builder().tableName("sales").tableAlias("s").build());
        var calls = new AtomicInteger();
        var totals = TableRatioSummary.calculate(view, format, meta, source, null, (sql, query) -> {
            calls.incrementAndGet();
            assertEquals(3, query.getYFields().size());
            assertFalse(sql.contains("unknown"));
            return java.util.Collections.singletonList(new String[]{"1", "10", "4"});
        });
        assertEquals(1, calls.get());
        assertEquals(Map.of("first", new BigDecimal("0.1"), "second", new BigDecimal("0.4")), totals);
        view.getChartExtRequest().setGoPage(2L);
        assertTrue(TableRatioSummary.calculate(view, format, meta, source, null,
                (sql, query) -> fail("mobile detail page")).isEmpty());
    }

    @Test
    void mobileDoesNotAddPrecomputedRatesEvenWithoutPcTotals() {
        var view = chart("table-normal");
        view.setCustomAttr(Map.of("basicStyle", Map.of("showSummary", false)));
        var rate = field("conversion", 3);
        rate.setName("成交率");
        var share = field("share", 3);
        share.setChartShowName("销售占比");
        var percent = field("metric", 3);
        percent.setFormatterCfg(new io.dataease.extensions.view.dto.FormatterCfgDTO().setType("percent"));
        var format = axes(List.of(field("city", 0)), List.of(rate, share, percent, field("orders", 2)));
        var result = new HashMap<String, Object>();
        MobileCitySummary.append(view, format, "SELECT 1", new DatasourceRequest(), result, sql -> {
            assertFalse(sql.contains("f_ay_0") || sql.contains("f_ay_1") || sql.contains("f_ay_2"));
            assertTrue(sql.contains("SUM(f_ay_3)"));
            return java.util.Collections.singletonList(new String[]{"3", "3", "10"});
        });
        assertEquals(Map.of("orders", "10"), ((Map<?, ?>) result.get("mobileCitySummary")).get("row"));
    }

    @Test
    void excelSummaryUsesTheSameRatioAndStillAddsCounts() {
        var view = chart("table-normal");
        var rate = field("conversion", 3);
        rate.setName("成交率");
        var count = field("orders", 2);
        view.setYAxis(List.of(rate, count));
        view.setCustomAttr(Map.of("basicStyle", Map.of("summaryLabel", "Total", "seriesSummary",
                List.of(Map.of("field", "conversion", "summary", "ratio")))));
        var service = new ExcelExportContentService();
        var config = service.parseSummaryConfig(view);
        var acc = new ExcelExportContentService.SummaryAccumulator();
        var columns = List.of(field("city", 0), rate, count);
        service.accumulatePageStats(acc, List.of(new Object[]{"A", "0.5", 1}, new Object[]{"B", "0.09", 9}),
                columns, config);
        assertArrayEquals(new Object[]{"Total", "0.1", "10"}, service.buildSummaryRow(columns, config, acc,
                Map.of("conversion", new BigDecimal("0.1"))));
        assertNull(service.buildSummaryRow(columns, config, acc, Map.of())[1]);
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

    @Test
    void cabinetEfficiencyAndDistinctUsersAreRecalculatedOnAuthorizedRows() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:eff_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE facts(city VARCHAR(10), users INT, cabinets INT, person INT, org INT)");
        jdbc.update("INSERT INTO facts VALUES ('A',4896,567,1,1),('B',45620,4512,1,1),('C',999,1,2,2)");
        var view = chart("table-normal");
        view.setTotalItems(2);
        var source = new DatasourceRequest();
        var ds = new DatasourceSchemaDTO();
        ds.setType("StarRocks");
        source.setDsList(Map.of(1L, ds));
        source.setIsCross(false);
        var calc = metric("eff", 3L);
        calc.setAgg(true);
        calc.setOriginName("round(sum([1])/sum([2]), 2)");
        var people = metric("people", 4L);
        people.setSummary("count_distinct");
        var measures = List.of(metric("users", 1L), metric("cabinets", 2L), calc, people);
        var axes = new AxisFormatResult(Map.of(ChartAxis.xAxis, List.of(field("city", 0)), ChartAxis.yAxis, measures),
                Map.of("desensitizationList", Map.of(), "tablePageMode", "page", "allFields", measures,
                        "filterableFieldIds", Set.of(1L, 2L, 3L, 4L)));
        var meta = new SQLMeta();
        meta.setTable(SQLObj.builder().tableName("facts").tableAlias("s").build());
        meta.setTableDialect("facts");
        meta.setXFields(List.of(SQLObj.builder().fieldName("s.city").fieldAlias("f_ax_0").build()));
        meta.setYFields(List.of(SQLObj.builder().fieldName("SUM(s.users)").fieldAlias("f_ay_0").build(),
                SQLObj.builder().fieldName("SUM(s.cabinets)").fieldAlias("f_ay_1").build(),
                SQLObj.builder().fieldName("ROUND(SUM(s.users)*1.0/NULLIF(SUM(s.cabinets),0),2)").fieldAlias("f_ay_2").build(),
                SQLObj.builder().fieldName("COUNT(DISTINCT s.person)").fieldAlias("f_ay_3").build()));
        meta.setWhereTrees("s.org = 1");
        var result = new HashMap<String, Object>();
        Runnable run = () -> {
            result.clear();
            TableTotals.append(view, axes, SQLProvider.createQuerySQL(meta, true, true, view), meta, source, result,
                    null, (sql, query) -> {
                        String converted = new CalciteProvider().rebuildSQL(sql, query, false, source.getDsList());
                        return jdbc.query(converted, (rs, n) -> {
                            var line = new String[rs.getMetaData().getColumnCount()];
                            for (int i = 0; i < line.length; i++) line[i] = rs.getString(i + 1);
                            return line;
                        });
                    });
        };
        run.run();
        assertEquals(Map.of("eff", new BigDecimal("9.95"), "people", BigDecimal.ONE), result.get("customSumResult"));
        assertEquals(Map.of("users", "50516", "cabinets", "5079"),
                ((Map<?, ?>) result.get("mobileCitySummary")).get("row"));
        // 既有表格可能保存了自定义公式，也可能已改用分子、分母配置。
        try (var ids = org.mockito.Mockito.mockStatic(io.dataease.utils.IDUtils.class)) {
            ids.when(io.dataease.utils.IDUtils::snowID).thenReturn(987654321L);
            for (var option : List.of(
                    Map.of("field", "eff", "summary", "custom", "show", true,
                            "originName", "sum([1])*1.0/nullif(sum([2]),0)"),
                    Map.of("field", "eff", "summary", "ratio", "numeratorId", "1", "denominatorId", "2"))) {
                view.setCustomAttr(Map.of("basicStyle", Map.of("showSummary", true, "seriesSummary", List.of(option))));
                run.run();
                assertEquals(new BigDecimal("9.95"), ((Map<?, ?>) result.get("customSumResult")).get("eff"));
            }
        }
        view.setCustomAttr(Map.of("basicStyle", Map.of("showSummary", true)));
        view.getChartExtRequest().setMobileCityKey(null);
        run.run();
        var full = (Map<?, ?>) result.get("fullSummary");
        assertEquals(new BigDecimal("9.95"), full.get("eff"));
        assertEquals(BigDecimal.ONE, full.get("people"));
        assertEquals(new BigDecimal("50516"), full.get("users"));
        view.setResultMode("custom");
        view.setResultCount(1);
        view.setTotalItems(1);
        run.run();
        assertEquals(new BigDecimal("8.63"), ((Map<?, ?>) result.get("customSumResult")).get("eff"));
        view.setResultMode("all");
        meta.setYWheres(List.of("f_ay_0 < 5000"));
        run.run();
        assertEquals(new BigDecimal("8.63"), ((Map<?, ?>) result.get("customSumResult")).get("eff"));
    }

    @Test
    void limitedTotalsMatchNullGroupKeysAndDoNotDuplicateRowsOrIncludeOtherOrganizations() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:limited_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE facts(city VARCHAR(10), stamp INT, users0 INT, cabinets INT, org_id INT)");
        jdbc.update("INSERT INTO facts VALUES (NULL,1,4000,500,1),(NULL,1,896,67,1),('B',2,2346,281,1),"
                + "('C',3,43274,4231,1),(NULL,1,99999,1,2),('B',4,1000,1,1)");
        var ds = new DatasourceSchemaDTO();
        ds.setType("StarRocks");
        var source = new DatasourceRequest();
        source.setDsList(Map.of(1L, ds));
        source.setIsCross(false);
        var view = chart("table-normal");
        view.getChartExtRequest().setMobileCityKey(null);
        view.getChartExtRequest().setPageSize(10L);
        view.setTotalItems(2);
        view.setResultMode("custom");
        view.setResultCount(2);
        var eff = metric("eff", 3L);
        eff.setAgg(true);
        var users = metric("users0", 1L);
        users.setAgg(true);
        var format = new AxisFormatResult(Map.of(ChartAxis.xAxis, List.of(field("city", 0), field("stamp", 1)),
                ChartAxis.yAxis, List.of(eff, users)), Map.of("desensitizationList", Map.of(),
                "filterableFieldIds", Set.of(1L, 3L)));
        var meta = new SQLMeta();
        meta.setTable(SQLObj.builder().tableName("facts").tableAlias("s").build());
        meta.setTableDialect("facts");
        meta.setXFields(List.of(SQLObj.builder().fieldName("s.city").fieldAlias("f_ax_0").build(),
                SQLObj.builder().fieldName("s.stamp").fieldAlias("f_ax_1").build()));
        meta.setXOrders(List.of(SQLObj.builder().orderAlias("f_ax_1").orderDirection("ASC").build()));
        meta.setYFields(List.of(
                SQLObj.builder().fieldName("ROUND(SUM(s.users0)*1.0/NULLIF(SUM(s.cabinets),0),2)").fieldAlias("f_ay_0").build(),
                SQLObj.builder().fieldName("SUM(s.users0)").fieldAlias("f_ay_1").build()));
        meta.setWhereTrees("s.org_id=1");
        var result = new HashMap<String, Object>();
        TableTotals.append(view, format, SQLProvider.createQuerySQL(meta, true, true, view), meta, source, result,
                null, (sql, query) -> {
                    String converted = new CalciteProvider().rebuildSQL(sql, query, false, source.getDsList());
                    assertFalse(converted.contains("EXISTS"));
                    return jdbc.query(converted, (rs, i) -> new String[]{rs.getString(1), rs.getString(2)});
                });
        assertEquals(Map.of("eff", new BigDecimal("8.54"), "users0", new BigDecimal("7242")), result.get("customSumResult"));
        assertEquals("facts", meta.getTable().getTableName());
        assertEquals("s.org_id=1", meta.getWhereTrees());
    }

    @Test
    void requestedSizeIsIndependentOfLastPageAndRatioUnitsFollowTheFormatter() {
        var view = chart("table-info");
        view.setResultMode("custom");
        view.setResultCount(22);
        view.getChartExtRequest().setPageSize(10L);
        view.getChartExtRequest().setGoPage(3L);
        assertEquals(2, TableTotals.page(view).getPageSize());
        assertEquals(3, TableTotals.pages(22, view.getChartExtRequest().getPageSize()));
        view.getChartExtRequest().setGoPage(4L);
        assertEquals(0, TableTotals.page(view).getPageSize());
        var field = metric("rate", 1L);
        field.setFormatterCfg(new io.dataease.extensions.view.dto.FormatterCfgDTO().setType("value").setSuffix("%"));
        assertEquals(0, BigDecimal.TEN.compareTo(TableRatioSummary.displayRatio(field, new BigDecimal("0.1"))));
        field.getFormatterCfg().setType("percent");
        assertEquals(new BigDecimal("0.1"), TableRatioSummary.displayRatio(field, new BigDecimal("0.1")));
    }

    @Test
    void updateTimeAndAverageFollowTheSameAuthorizedScope() {
        var view = chart("table-info");
        view.setTotalItems(4);
        view.setCustomAttr(Map.of("basicStyle", Map.of("showSummary", true, "mobileUpdatedField", "9",
                "seriesSummary", List.of(Map.of("field", "avg", "summary", "avg")))));
        var updated = field("updated", 1);
        updated.setId(9L);
        var format = new AxisFormatResult(Map.of(ChartAxis.xAxis, List.of(field("city", 0), field("avg", 2), updated),
                ChartAxis.yAxis, List.of()), Map.of("desensitizationList", Map.of(), "tablePageMode", "page",
                "filterableFieldIds", Set.of(9L)));
        String sql = "SELECT city f_ax_0, CASE WHEN city='C' THEN NULL ELSE amount END f_ax_1, "
                + "CASE WHEN city='C' THEN '2026-12-16' ELSE '2026-12-15' END f_ax_2 FROM sales WHERE org_id=1";
        var result = execute(view, format, sql);
        assertEquals("2026-12-16", result.get("mobileUpdatedAt"));
        assertEquals(Map.of("avg", "16.8"), ((Map<?, ?>) result.get("mobileCitySummary")).get("row"));
        updated.setHide(true);
        assertFalse(execute(view, format, sql).containsKey("mobileUpdatedAt"));
    }

    @Test
    void ungroupedCardsReadTheLatestAuthorizedTimeOnceAcrossPages() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:ungrouped_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE snapshots(stamp VARCHAR(20), amount INT, org_id INT)");
        jdbc.update("INSERT INTO snapshots VALUES ('2026-12-10', 1, 1), ('2026-12-15', 3, 1),"
                + " ('2026-12-16', NULL, 1), ('2026-12-17', 5, 2)");
        var ds = new DatasourceSchemaDTO();
        ds.setType("StarRocks");
        var source = new DatasourceRequest();
        source.setDsList(Map.of(1L, ds));
        source.setIsCross(false);
        var updated = field("updated", 1);
        updated.setId(9007199254740993L);
        var amount = metric("amount", 2L);
        var meta = new SQLMeta();
        meta.setTableDialect("snapshots");
        for (boolean detail : List.of(true, false)) {
            var view = chart(detail ? "table-info" : "table-normal");
            view.getChartExtRequest().setMobileCityKey(null);
            view.setCustomAttr(Map.of("basicStyle", Map.of("showSummary", !detail,
                    "mobileUpdatedField", updated.getId().toString())));
            var format = new AxisFormatResult(Map.of(
                    ChartAxis.xAxis, detail ? List.of(updated, amount) : List.of(updated),
                    ChartAxis.yAxis, detail ? List.of() : List.of(amount)),
                    Map.of("desensitizationList", Map.of(), "filterableFieldIds", Set.of(updated.getId(), 2L),
                            "tablePageMode", "page"));
            String sql = "SELECT stamp f_ax_0, " + (detail ? "amount f_ax_1" : "SUM(amount) f_ay_0")
                    + " FROM snapshots WHERE org_id=1" + (detail ? "" : " GROUP BY stamp") + " ORDER BY f_ax_0";
            var result = new HashMap<String, Object>();
            var calls = new AtomicInteger();
            Runnable load = () -> {
                result.clear();
                calls.set(0);
                TableTotals.append(view, format, sql, meta, source, result, null, (query, metadata) -> {
                    calls.incrementAndGet();
                    assertTrue(query.startsWith("SELECT COUNT(*), MAX(f_ax_0) FROM ("), query);
                    String converted = new CalciteProvider().rebuildSQL(query, metadata, false, source.getDsList());
                    return jdbc.query(converted, (rs, i) -> new String[]{rs.getString(1), rs.getString(2)});
                });
                assertEquals(1, calls.get());
            };
            load.run();
            assertEquals(Map.of("mobileUpdatedAt", "2026-12-16"), result);
            view.setSenior(Map.of("functionCfg", Map.of("emptyDataStrategy", "ignoreData",
                    "emptyDataFieldCtrl", List.of("amount"))));
            load.run();
            assertEquals(Map.of("mobileUpdatedAt", "2026-12-15"), result);
            view.setSenior(null);
            view.setResultMode("custom");
            view.setResultCount(2);
            view.setTotalItems(2);
            load.run();
            assertEquals(Map.of("mobileUpdatedAt", "2026-12-15"), result);
        }
    }

    @Test
    void timeAloneNeverQueriesAnUnavailableFieldOrLaterPages() {
        var view = chart("table-info");
        view.getChartExtRequest().setMobileCityKey(null);
        view.setCustomAttr(Map.of("basicStyle", Map.of("mobileUpdatedField", "9")));
        var updated = field("updated", 1);
        updated.setId(9L);
        var ctx = new HashMap<String, Object>();
        ctx.put("desensitizationList", Map.of());
        ctx.put("tablePageMode", "page");
        var format = new AxisFormatResult(Map.of(ChartAxis.xAxis, List.of(updated, metric("count", 3L))), ctx);
        Runnable skip = () -> TableTotals.append(view, format, "unused", new SQLMeta(), new DatasourceRequest(),
                new HashMap<>(), null, (query, meta) -> fail("unexpected update-time query"));
        skip.run();
        ctx.put("filterableFieldIds", Set.of(3L));
        skip.run();
        ctx.put("filterableFieldIds", Set.of(3L, 9L));
        ctx.put("desensitizationList", Map.of("updated", true));
        skip.run();
        ctx.put("desensitizationList", Map.of());
        updated.setDesensitized(true);
        skip.run();
        updated.setDesensitized(false);
        updated.setHide(true);
        skip.run();
        updated.setHide(false);
        updated.setDeType(0);
        skip.run();
        updated.setDeType(1);
        view.getChartExtRequest().setGoPage(2L);
        skip.run();
        view.getChartExtRequest().setGoPage(1L);
        view.setIsExcelExport(true);
        skip.run();
        view.setIsExcelExport(false);
        view.getChartExtRequest().setPageSize(10L);
        skip.run();
        view.getChartExtRequest().setPageSize(1L);
        view.setCustomAttr(Map.of("basicStyle", Map.of("mobileUpdatedField", "9) FROM snapshots")));
        skip.run();
    }

    @Test
    void tiedDatesHaveAStableOrderForOffsetPages() {
        var meta = new SQLMeta();
        meta.setTable(SQLObj.builder().tableName("sales").tableAlias("s").build());
        meta.setXFields(List.of(SQLObj.builder().fieldName("s.day_id").fieldAlias("f_ax_0").build(),
                SQLObj.builder().fieldName("s.city").fieldAlias("f_ax_1").build()));
        meta.setXOrders(List.of(SQLObj.builder().orderAlias("f_ax_0").orderDirection("DESC").build()));
        String sql = SQLProvider.createQuerySQL(meta, true, true, chart("table-normal"));
        assertTrue(sql.replaceAll("\\s+", " ").contains("ORDER BY f_ax_0 DESC, f_ax_1 ASC"), sql);
        assertEquals(1, meta.getXOrders().size());
    }

    @Test
    void closingBalanceSumsOnlyTheLastVisiblePeriod() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:closing_" + UUID.randomUUID() + ";MODE=MySQL", "sa", ""));
        var view = chart("table-normal");
        view.getChartExtRequest().setMobileCityKey(null);
        view.setCustomAttr(Map.of("basicStyle", Map.of("showSummary", true, "seriesSummary", List.of(
                Map.of("field", "balance", "summary", "closing", "periodId", "1")))));
        var date = field("day", 1);
        date.setId(1L);
        var ctx = new HashMap<String, Object>();
        ctx.put("filterableFieldIds", Set.of(1L, 2L));
        ctx.put("desensitizationList", Map.of());
        var format = new AxisFormatResult(Map.of(ChartAxis.xAxis, List.of(date),
                ChartAxis.yAxis, List.of(metric("balance", 2L))), ctx);
        var result = new HashMap<String, Object>();
        String sql = "SELECT '2026-12-15' f_ax_0, 999 f_ay_0 UNION ALL SELECT '2026-12-16', 7"
                + " UNION ALL SELECT '2026-12-16', 3";
        TableTotals.append(view, format, sql, new SQLMeta(), new DatasourceRequest(), result, null,
                (query, meta) -> jdbc.query(query, (rs, i) -> new String[]{rs.getString(1)}));
        assertEquals(Map.of("balance", BigDecimal.TEN), result.get("customSumResult"));
        ctx.put("desensitizationList", Map.of("day", true));
        TableTotals.append(view, format, sql, new SQLMeta(), new DatasourceRequest(), new HashMap<>(), null,
                (query, meta) -> fail("masked period must not be queried"));
        ctx.put("desensitizationList", Map.of());
        ctx.put("filterableFieldIds", Set.of(1L));
        TableTotals.append(view, format, sql, new SQLMeta(), new DatasourceRequest(), new HashMap<>(), null,
                (query, meta) -> fail("inaccessible metric must not be queried"));
    }
}
