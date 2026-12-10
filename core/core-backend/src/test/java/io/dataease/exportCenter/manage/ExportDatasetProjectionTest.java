package io.dataease.exportCenter.manage;

import io.dataease.api.chart.request.ChartExcelRequest;
import io.dataease.chart.manage.ExcelExportContentService;
import io.dataease.exception.DEException;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.testutil.MessageSourceTestSupport;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExportDatasetProjectionTest extends MessageSourceTestSupport {
    private ChartViewFieldDTO field(long id,String name) {
        var f=new ChartViewFieldDTO();
        f.setId(id);f.setName(name);f.setDataeaseName("f"+id);f.setDeType(0);
        f.setHide(false);
        return f;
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
}
