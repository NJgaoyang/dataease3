package io.dataease.exportCenter.manage;

import io.dataease.api.chart.request.ChartExcelRequest;
import io.dataease.api.dataset.dto.DataSetExportRequest;
import io.dataease.chart.manage.ExcelExportContentService;
import io.dataease.constant.DeTypeConstants;
import io.dataease.dataset.manage.DatasetDataManage;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.exception.ErrorCategory;
import io.dataease.exportCenter.dao.auto.entity.CoreExportDownloadTask;
import io.dataease.exportCenter.dao.auto.mapper.CoreExportDownloadTaskRepository;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.exception.DEException;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.testutil.MessageSourceTestSupport;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExportDatasetProjectionTest extends MessageSourceTestSupport {
    private ChartViewFieldDTO field(long id,String name) {
        var f=new ChartViewFieldDTO();
        f.setId(id);f.setName(name);f.setDataeaseName("f"+id);f.setDeType(0);
        f.setHide(false);
        return f;
    }

    @Test
    void dashboardSheetsUseTabOrderDisplayNamesAndIndependentFilters() throws Exception {
        var service = new ExportContentService() {
            @Override public ChartViewDTO findExcelData(ChartExcelRequest part) {
                var view = part.getViewInfo();
                var city = field(1, "city");
                city.setChartShowName("城市");
                var hidden = field(2, "hidden");
                hidden.setHide(true);
                var amount = field(3, "在租用户数");
                amount.setDeType(2);
                view.setData(Map.of("fields", List.of(city, hidden, amount)));
                assertEquals(view.getId().intValue(), view.getChartExtRequest().getResultCount());
                part.setDetails(view.getId() == 3 ? List.of() : List.<Object[]>of(new Object[]{"上海", "secret", "12"}));
                return view;
            }
        };
        var manager = mock(io.dataease.chart.manage.ChartViewManege.class);
        ReflectionTestUtils.setField(service, "chartViewManege", manager);
        var views = new ArrayList<ChartViewDTO>();
        var sheets = new ArrayList<ChartExcelRequest.SheetRequest>();
        for (long id = 1; id <= 4; id++) {
            var view = new ChartViewDTO();
            view.setId(id);
            view.setSceneId(20L);
            view.setTableId(id + 100);
            view.setType(id == 4 ? "line" : "table-normal");
            if (id == 2) view.setCustomAttr(Map.of("tableHeader", Map.of("headerGroup", true,
                    "headerGroupConfig", Map.of("columns", List.of(Map.of("field", "f1"), Map.of("field", "f3")),
                            "meta", List.of(Map.of("field", "f3", "name", "展示人数"))))));
            views.addFirst(view);
            var sheet = new ChartExcelRequest.SheetRequest();
            sheet.setViewId(id);
            sheet.setTableId(view.getTableId());
            sheet.setSheetName(id == 1 ? "收入统计" : "订单/统计");
            sheet.setChartExtRequest(new io.dataease.extensions.view.dto.ChartExtRequest());
            sheet.getChartExtRequest().setResultCount((int) id);
            sheets.add(sheet);
        }
        when(manager.listBySceneId(eq(20L), anyString(), eq(java.util.Set.of(1L, 2L, 3L, 4L)))).thenReturn(views);
        var request = new ChartExcelRequest();
        request.setDvId("20");
        request.setSheets(sheets);
        var progress = new ArrayList<Double>();
        try (var wb = new SXSSFWorkbook(1); var out = new java.io.ByteArrayOutputStream()) {
            service.writeTable(request, wb, wb.createCellStyle(), 2, new ExcelExportContentService(), () -> {}, progress::add);
            assertEquals(List.of(0.25, 0.5, 0.75, 1.0), progress);
            wb.write(out);
            try (var result = new XSSFWorkbook(new java.io.ByteArrayInputStream(out.toByteArray()))) {
                assertEquals(4, result.getNumberOfSheets());
                assertEquals("收入统计", result.getSheetName(0));
                assertEquals("订单_统计", result.getSheetName(1));
                assertEquals("订单_统计 (2)", result.getSheetName(2));
                for (int index = 0; index < 4; index++) {
                    var sheet = result.getSheetAt(index);
                    var header = sheet.getRow(0);
                    assertEquals(2, header.getPhysicalNumberOfCells());
                    assertEquals("城市", header.getCell(0).getStringCellValue());
                    assertEquals(index == 1 ? "展示人数" : "在租用户数", header.getCell(1).getStringCellValue());
                    if (index == 2) assertEquals(0, sheet.getLastRowNum());
                    else assertEquals(12, sheet.getRow(1).getCell(1).getNumericCellValue());
                }
            }
        }
        views.getFirst().setTableId(999L);
        try (var wb = new SXSSFWorkbook(1)) {
            assertThrows(IllegalStateException.class, () -> service.writeTable(request, wb, wb.createCellStyle(),
                    2, new ExcelExportContentService(), () -> {}, ignored -> {}));
        }
    }

    @Test
    void mixedChartUsesOneSheetAndIndependentAuthorizedRowsForBothAxes() throws Exception {
        var city = field(1, "城市");
        var users = field(2, "users");
        users.setChartShowName("用户数");
        users.setDeType(DeTypeConstants.DE_INT);
        var hidden = field(3, "不可导出");
        hidden.setHide(true);
        var view = new ChartViewDTO();
        view.setId(1L);
        view.setSceneId(20L);
        view.setTableId(101L);
        view.setType("chart-mix-dual-line");
        var service = new ExportContentService() {
            @Override public ChartViewDTO findExcelData(ChartExcelRequest part) {
                var left = Map.of("fields", List.of(city, hidden, users), "tableRow",
                        java.util.Collections.nCopies(1001, Map.of("f1", "南京", "f2", "42", "f3", "private")));
                var right = Map.of("fields", List.of(field(4, "月份")), "tableRow", List.of(Map.of("f4", "2026-12")));
                view.setData(Map.of("left", left, "right", right));
                return view;
            }
        };
        var manager = mock(io.dataease.chart.manage.ChartViewManege.class);
        ReflectionTestUtils.setField(service, "chartViewManege", manager);
        when(manager.listBySceneId(eq(20L), anyString(), eq(java.util.Set.of(1L)))).thenReturn(List.of(view));
        var part = new ChartExcelRequest.SheetRequest();
        part.setViewId(1L);
        part.setTableId(101L);
        part.setSheetName("用户统计");
        part.setChartExtRequest(new io.dataease.extensions.view.dto.ChartExtRequest());
        var request = new ChartExcelRequest();
        request.setDvId("20");
        request.setSheets(List.of(part));
        try (var wb = new SXSSFWorkbook(1); var out = new java.io.ByteArrayOutputStream()) {
            service.writeTable(request, wb, wb.createCellStyle(), 10, new ExcelExportContentService(),
                    () -> {}, ignored -> {});
            wb.write(out);
            try (var result = new XSSFWorkbook(new java.io.ByteArrayInputStream(out.toByteArray()))) {
                assertEquals(1, result.getNumberOfSheets());
                var sheet = result.getSheet("用户统计");
                assertEquals(2, sheet.getRow(0).getPhysicalNumberOfCells());
                assertEquals("用户数", sheet.getRow(0).getCell(1).getStringCellValue());
                assertEquals(42, sheet.getRow(1001).getCell(1).getNumericCellValue());
                assertNull(sheet.getRow(1002));
                assertEquals("月份", sheet.getRow(1003).getCell(0).getStringCellValue());
                assertEquals("2026-12", sheet.getRow(1004).getCell(0).getStringCellValue());
            }
        }
    }

    @Test void finalProjectionProducesWorkbookWithoutChartHeaderSettings() throws Exception {
        var request=new ChartExcelRequest();
        request.setHeader(new String[]{"secret","region","group"});
        var view=new ChartViewDTO();
        view.setType("table-info");view.setDownloadType("dataset");
        view.setCustomAttr(Map.of("basicStyle",Map.of("showSummary",false)));
        view.setData(Map.of("fields",List.of(field(1L,"region"),field(3L,"group"))));
        List<Object[]> rows=new ArrayList<>();
        rows.add(new Object[]{"A","G"});
        ExportContentService.applyDatasetProjection(request,view,rows);
        assertArrayEquals(new String[]{"region","group"},request.getHeader());
        var writer=new ExcelExportContentService();
        var header=writer.filterExportHeader(request.getHeader(),view);
        rows.addFirst(header);
        try(var workbook=new XSSFWorkbook()) {
            var sheet=workbook.createSheet("data");
            writer.setExcelData(sheet,workbook.createCellStyle(),header,rows,null,
                    request.getExcelTypes(),view,workbook);
            assertEquals(2,sheet.getPhysicalNumberOfRows());
            assertEquals(2,sheet.getRow(0).getPhysicalNumberOfCells());
            assertEquals(2,sheet.getRow(1).getPhysicalNumberOfCells());
            assertEquals("region",sheet.getRow(0).getCell(0).getStringCellValue());
            assertEquals("group",sheet.getRow(0).getCell(1).getStringCellValue());
            assertEquals("A",sheet.getRow(1).getCell(0).getStringCellValue());
            assertEquals("G",sheet.getRow(1).getCell(1).getStringCellValue());
        }
    }

    @Test void absentOptionalStyleAlsoWorksForChartExport() throws Exception {
        var view=new ChartViewDTO();
        view.setType("table-info");view.setCustomAttr(null);view.setSenior(null);
        view.setData(Map.of("fields",List.of(field(1L,"region"))));
        Object[] header={"region"};
        List<Object[]> rows=new ArrayList<>();
        rows.add(header);rows.add(new Object[]{null});
        try(var workbook=new XSSFWorkbook()) {
            var sheet=workbook.createSheet();
            new ExcelExportContentService().setExcelData(sheet,workbook.createCellStyle(),
                    header,rows,null,new Integer[]{0},view,workbook);
            assertEquals(2,sheet.getPhysicalNumberOfRows());
            assertEquals("region",sheet.getRow(0).getCell(0).getStringCellValue());
        }
    }

    @Test void projectionWidthMismatchFailsClosed() {
        var result=new ChartViewDTO();
        result.setData(Map.of("fields",List.of(field(1L,"region"))));
        assertThrows(DEException.class,()->ExportContentService.applyDatasetProjection(
                new ChartExcelRequest(),result,java.util.Collections.singletonList(new Object[]{"A","alpha"})));
        result.setData(Map.of("fields",List.of()));
        assertThrows(DEException.class,()->ExportContentService.applyDatasetProjection(
                new ChartExcelRequest(),result,List.of()));
    }

    private DatasetTableFieldDTO column(String name, Integer type) {
        var field = new DatasetTableFieldDTO();
        field.setName(name);
        field.setDataeaseName(name);
        field.setDeType(type);
        return field;
    }

    @Test
    void pagesNeverExceedTheLimitOrRestartAtTheNextSheet() throws Exception {
        var fields = List.of(column("id", DeTypeConstants.DE_INT));
        for (int rows : new int[]{0, 49999, 50000, 50001, 75000, 100001, 1000001}) {
            var progress = new java.util.concurrent.atomic.AtomicLong();
            try (var wb = new SXSSFWorkbook(2)) {
                ExportCenterDownLoadManage.writeDatasetRows(wb, fields, rows, 50000, (offset, count) -> {
                    assertEquals(progress.get(), offset);
                    assertEquals(Math.min(50000, rows - offset), count);
                    return java.util.Collections.nCopies(count, Map.of("id", String.valueOf(offset + 1)));
                }, progress::set);
                assertEquals(rows, progress.get());
                assertEquals(rows > 1000000 ? 2 : 1, wb.getNumberOfSheets());
                var last = wb.getSheetAt(wb.getNumberOfSheets() - 1);
                int lastRow = rows > 1000000 ? rows - 1000000 : rows;
                assertEquals(lastRow, last.getLastRowNum());
                if (rows != 0) {
                    var cell = last.getRow(lastRow).getCell(0);
                    assertEquals(CellType.NUMERIC, cell.getCellType());
                    assertEquals(1 + ((rows - 1) / 50000) * 50000, cell.getNumericCellValue());
                }
            }
        }
    }

    @Test
    void changedRowCountCannotProduceAnApparentlySuccessfulFile() throws Exception {
        try (var wb = new SXSSFWorkbook()) {
            var fields = List.of(column("id", DeTypeConstants.DE_INT));
            for (int returned : new int[]{0, 2}) {
                var failure = assertThrows(DEException.class, () -> ExportCenterDownLoadManage.writeDatasetRows(
                        wb, fields, 1, 50000, (offset, count) -> java.util.Collections.nCopies(returned, Map.of()),
                        written -> fail("unexpected progress")));
                assertEquals(ErrorCategory.CONFLICT, failure.getCategory());
            }
        }
    }

    @Test
    void xlsxRoundTripPreservesLongIdsExactAmountsAndMaskedText() throws Exception {
        var fields = List.of(column("id", DeTypeConstants.DE_INT), column("amount", DeTypeConstants.DE_FLOAT),
                column("small", DeTypeConstants.DE_FLOAT), column("masked", DeTypeConstants.DE_INT),
                column("endingInZero", DeTypeConstants.DE_INT));
        String[] values = {"9007199254740993", "123456789012345.67", "1.23456789123E-7", "**89",
                "9007199254741000"};
        var preview = new DatasetDataManage().buildExportData(
                Map.of("data", java.util.Collections.singletonList(values)), fields, Map.of());
        var out = new java.io.ByteArrayOutputStream();
        try (var wb = new SXSSFWorkbook()) {
            ExportCenterDownLoadManage.writeDatasetRows(wb, fields, 2, 1,
                    (offset, count) -> (List<Map<String, Object>>) preview.get("data"), written -> {});
            wb.write(out);
        }
        try (var wb = new XSSFWorkbook(new java.io.ByteArrayInputStream(out.toByteArray()))) {
            var sheet = wb.getSheetAt(0);
            assertEquals("id", sheet.getRow(0).getCell(0).getStringCellValue());
            for (int i = 1; i <= 2; i++) {
                var row = sheet.getRow(i);
                assertEquals(values[0], row.getCell(0).getStringCellValue());
                assertEquals(values[1], row.getCell(1).getStringCellValue());
                assertEquals(Double.parseDouble(values[2]), row.getCell(2).getNumericCellValue());
                assertEquals(values[3], row.getCell(3).getStringCellValue());
                assertEquals(values[4], row.getCell(4).getStringCellValue());
            }
        }
    }

    @Test
    void synchronousDownloadRechecksAfterWritingRowsAndBeforeReturningBytes() throws Exception {
        var policy = mock(QueryPolicyGuard.class);
        var snapshot = new QueryPolicyGuard.Snapshot(1L, null, null);
        var request = new DataSetExportRequest();
        request.setId(42L);
        request.setFilename("report");
        var manager = spy(new ExportCenterDownLoadManage());
        ReflectionTestUtils.setField(manager, "queryPolicy", policy);
        doAnswer(call -> {
            Workbook wb = call.getArgument(0);
            wb.createSheet("data").createRow(0).createCell(0).setCellValue("test");
            return null;
        }).when(manager).writeDataset(any(), eq(42L), same(request), isNull());
        var denied = new MockHttpServletResponse();
        var conflict = DEException.of(ErrorCategory.CONFLICT, "i18n_error_version_conflict");
        doThrow(conflict).doNothing().when(policy).requireCurrent(snapshot, 42L);
        assertSame(conflict, assertThrows(DEException.class, () -> manager.downloadDataset(request, denied, snapshot)));
        assertFalse(denied.isCommitted());
        assertNull(denied.getHeader("Content-Disposition"));
        assertEquals(0, denied.getContentAsByteArray().length);
        var order = inOrder(manager, policy);
        order.verify(manager).writeDataset(any(), eq(42L), same(request), isNull());
        order.verify(policy).requireCurrent(snapshot, 42L);
        var allowed = new MockHttpServletResponse();
        manager.downloadDataset(request, allowed, snapshot);
        assertTrue(allowed.getContentAsByteArray().length > 0);
    }

    @Test
    void cleanupKeepsLinksRenewedAfterExpiredIdsWereRead() throws Exception {
        var config = new org.hibernate.cfg.Configuration()
                .addAnnotatedClass(CoreExportDownloadTask.class)
                .setProperty("hibernate.connection.url", "jdbc:h2:mem:" + java.util.UUID.randomUUID())
                .setProperty("hibernate.hbm2ddl.auto", "create-drop");
        try (var factory = config.buildSessionFactory(); var session = factory.openSession()) {
            var tx = session.beginTransaction();
            for (String id : List.of("expired", "renewed", "valid")) {
                var task = new CoreExportDownloadTask();
                task.setId(id);
                task.setCreateTime("valid".equals(id) ? 1000L : 0L);
                task.setValidTime(5L);
                session.persist(task);
            }
            var repository = CoreExportDownloadTaskRepository.class;
            var find = repository.getMethod("expiredIds", long.class, org.springframework.data.domain.Pageable.class)
                    .getAnnotation(org.springframework.data.jpa.repository.Query.class);
            var delete = repository.getMethod("deleteExpired", List.class, long.class)
                    .getAnnotation(org.springframework.data.jpa.repository.Query.class);
            var expired = session.createQuery(find.value(), String.class).setParameter("now", 301000L).list();
            assertEquals(List.of("expired", "renewed"), expired);
            session.find(CoreExportDownloadTask.class, "renewed").setCreateTime(301000L);
            session.flush();
            assertEquals(1, session.createMutationQuery(delete.value()).setParameter("now", 301000L)
                    .setParameterList("ids", expired).executeUpdate());
            tx.commit();
            session.clear();
            assertNotNull(session.find(CoreExportDownloadTask.class, "renewed"));
            assertNotNull(session.find(CoreExportDownloadTask.class, "valid"));
            assertNull(session.find(CoreExportDownloadTask.class, "expired"));
        }
    }

    @Test
    void tableWritesEachPageOnceAndMergesWithoutIncludingTheTotal() throws Exception {
        var view = new ChartViewDTO();
        view.setType("table-normal");
        var group = field(1, "城市");
        group.setGroupType("d");
        var value = field(2, "金额");
        value.setGroupType("q");
        value.setDeType(3);
        view.setXAxis(List.of(group));
        view.setYAxis(List.of(value));
        view.setCustomAttr(Map.of("basicStyle", Map.of("showSummary", true, "summaryLabel", "总计",
                "seriesSummary", List.of(Map.of("field", "f2", "summary", "avg"))),
                "tableCell", Map.of("mergeCells", true)));
        var request = new ChartExcelRequest();
        request.setViewInfo(view);
        var calls = new ArrayList<Long>();
        var service = new ExportContentService() {
            @Override public ChartViewDTO findExcelData(ChartExcelRequest r) {
                long page = view.getChartExtRequest().getGoPage();
                calls.add(page);
                view.setData(Map.of("fields", List.of(group, value)));
                view.setTotalPage(2L);
                view.setTotalItems(3L);
                r.setDetails(page == 1 ? List.of(new Object[]{"A", "10"}, new Object[]{"A", null})
                        : java.util.Collections.singletonList(new Object[]{"A", "30"}));
                return view;
            }
        };
        try (var wb = new SXSSFWorkbook(1); var out = new java.io.ByteArrayOutputStream()) {
            service.writeTable(request, wb, wb.createCellStyle(), 2, new ExcelExportContentService(), () -> {}, ignored -> {});
            assertEquals(List.of(1L, 2L), calls);
            wb.write(out);
            try (var result = new XSSFWorkbook(new java.io.ByteArrayInputStream(out.toByteArray()))) {
                var sheet = result.getSheetAt(0);
                assertEquals(4, sheet.getLastRowNum());
                assertEquals("A2:A4", sheet.getMergedRegion(0).formatAsString());
                assertEquals("总计", sheet.getRow(4).getCell(0).getStringCellValue());
                assertEquals(20, sheet.getRow(4).getCell(1).getNumericCellValue());
            }
        }
        calls.clear();
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        try (var wb = new SXSSFWorkbook(1)) {
            assertThrows(java.util.concurrent.CancellationException.class, () ->
                    service.writeTable(request, wb, wb.createCellStyle(), 2, new ExcelExportContentService(), () -> {
                        if (cancelled.get()) throw new java.util.concurrent.CancellationException();
                    }, progress -> cancelled.set(true)));
            assertEquals(List.of(1L), calls);
        }
        view.setResultMode("custom");
        view.setResultCount(10);
        assertEquals(10, ExportContentService.exportLimit(view, 100000));
        view.setDownloadType("dataset");
        assertEquals(100000, ExportContentService.exportLimit(view, 100000));
    }

    @Test
    void percentageTotalRetainsExcelFormattingAndNullStrategyAlsoAppliesWithoutTotals() throws Exception {
        var view = new ChartViewDTO();
        view.setType("table-normal");
        var group = field(1, "城市");
        group.setGroupType("d");
        var rate = field(2, "转化率");
        rate.setGroupType("q");
        rate.setDeType(3);
        rate.setFormatterCfg(new io.dataease.extensions.view.dto.FormatterCfgDTO().setType("percent").setDecimalCount(2));
        view.setXAxis(List.of(group));
        view.setYAxis(List.of(rate));
        var request = new ChartExcelRequest();
        request.setViewInfo(view);
        var service = new ExportContentService() {
            @Override public ChartViewDTO findExcelData(ChartExcelRequest r) {
                assertEquals("page", ((Map<?, ?>) view.getCustomAttr().get("basicStyle")).get("tablePageMode"));
                view.setData(Map.of("fields", List.of(group, rate), "customSumResult", Map.of("f2",
                        new java.math.BigDecimal("0.3333333333333333333333333333333333"))));
                view.setTotalPage(1);
                view.setTotalItems(2);
                r.setDetails(List.<Object[]>of(new String[]{"A", "0.3333"}, new String[]{"B", null}));
                return view;
            }
        };
        for (String strategy : List.of("ignoreData", "setZero", "noSummary")) {
            boolean show = !"noSummary".equals(strategy);
            boolean fill = "setZero".equals(strategy);
            view.setCustomAttr(Map.of("basicStyle", Map.of("tablePageMode", "scroll", "showSummary", show,
                    "summaryLabel", "总计", "seriesSummary", List.of(Map.of("field", "f2", "summary", "ratio")))));
            view.setSenior(Map.of("functionCfg", Map.of("emptyDataStrategy", fill ? "setZero" : "ignoreData",
                    "emptyDataFieldCtrl", List.of("f2"))));
            try (var wb = new SXSSFWorkbook(1); var out = new java.io.ByteArrayOutputStream()) {
                service.writeTable(request, wb, wb.createCellStyle(), 2, new ExcelExportContentService(), () -> {}, ignored -> {});
                wb.write(out);
                try (var result = new XSSFWorkbook(new java.io.ByteArrayInputStream(out.toByteArray()))) {
                    var sheet = result.getSheetAt(0);
                    assertEquals((show ? 2 : 1) + (fill ? 1 : 0), sheet.getLastRowNum());
                    if (fill) assertEquals(0, sheet.getRow(2).getCell(1).getNumericCellValue());
                    assertEquals(0.3333, sheet.getRow(1).getCell(1).getNumericCellValue());
                    if (show) {
                        var total = sheet.getRow(sheet.getLastRowNum()).getCell(1);
                        assertEquals(1.0 / 3, total.getNumericCellValue(), 1e-15);
                        assertEquals("33.33%", new org.apache.poi.ss.usermodel.DataFormatter(java.util.Locale.ROOT).formatCellValue(total));
                    }
                }
            }
        }
    }
}
