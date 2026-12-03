package io.dataease.enterprise.service;

import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class ExcelFormulaLineageTest {
    @Test void staticReferencesAndRangesAreRecognized(){
        var refs=ExcelFormulaReferences.parse("SUM($A$1:A10)+'成本 表'!B2","收入",Set.of("收入","成本 表")).orElseThrow();
        assertEquals(Set.of(new ExcelFormulaReferences.Reference("收入","A1:A10"),
                new ExcelFormulaReferences.Reference("成本 表","B2")),refs);
    }
    @Test void dynamicExternalAndUnconfiguredReferencesAreNotGuessed(){
        for(String formula:List.of("INDIRECT(\"A1\")","OFFSET(A1,1,1)","[other.xlsx]Sheet1!A1","Hidden!A1","named_range","XFE1"))
            assertTrue(ExcelFormulaReferences.parse(formula,"Main",Set.of("Main")).isEmpty(),formula);
        assertEquals(Set.of(),ExcelFormulaReferences.parse("\"A1\"","Main",Set.of("Main")).orElseThrow());
    }
    @Test void workbookReaderReturnsReferencesNotCachedValues()throws Exception{
        var bytes=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(bytes)){
            entry(zip,"xl/workbook.xml","<workbook xmlns='http://schemas.openxmlformats.org/spreadsheetml/2006/main' xmlns:r='http://schemas.openxmlformats.org/officeDocument/2006/relationships'><sheets><sheet name='Main' r:id='r1'/></sheets></workbook>");
            entry(zip,"xl/_rels/workbook.xml.rels","<Relationships><Relationship Id='r1' Type='http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet' Target='worksheets/sheet1.xml'/></Relationships>");
            entry(zip,"xl/worksheets/sheet1.xml","<worksheet xmlns='http://schemas.openxmlformats.org/spreadsheetml/2006/main'><sheetData><row><c r='C1'><f>SUM(A1:B1)</f><v>secret</v></c><c r='C2'><f t='shared'/></c></row></sheetData></worksheet>");
        }
        var result=ExcelWorkbookLineage.inspect(new ByteArrayInputStream(bytes.toByteArray()),"Main",Set.of("Main"));
        assertEquals(List.of(new ExcelWorkbookLineage.Dependency("C1","Main","A1:B1")),result.dependencies());
        assertEquals(List.of("C2"),result.unresolved());
        assertFalse(result.toString().contains("secret"));
    }
    private static void entry(ZipOutputStream zip,String name,String content)throws IOException{
        zip.putNextEntry(new ZipEntry(name));zip.write(content.getBytes(StandardCharsets.UTF_8));zip.closeEntry();
    }

    @Test void relativeSharedReferencesShiftButAbsoluteReferencesStayFixed(){
        var refs=ExcelFormulaReferences.translate("SUM(A1:B2)+$C1+D$3+$E$4","Main",Set.of("Main"),"F1","G3").orElseThrow();
        assertEquals(Set.of(new ExcelFormulaReferences.Reference("Main","B3:C4"),
                new ExcelFormulaReferences.Reference("Main","C3"),new ExcelFormulaReferences.Reference("Main","E3"),
                new ExcelFormulaReferences.Reference("Main","E4")),refs);
        assertTrue(ExcelFormulaReferences.translate("A1","Main",Set.of("Main"),"B2","A1").isEmpty());
    }
    @Test void sharedFormulaFollowersResolveEvenBeforeMaster()throws Exception{
        var bytes=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(bytes)){
            entry(zip,"xl/workbook.xml","<workbook xmlns='http://schemas.openxmlformats.org/spreadsheetml/2006/main' xmlns:r='http://schemas.openxmlformats.org/officeDocument/2006/relationships'><sheets><sheet name='Main' r:id='r1'/></sheets></workbook>");
            entry(zip,"xl/_rels/workbook.xml.rels","<Relationships><Relationship Id='r1' Type='http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet' Target='worksheets/sheet1.xml'/></Relationships>");
            entry(zip,"xl/worksheets/sheet1.xml","<worksheet xmlns='http://schemas.openxmlformats.org/spreadsheetml/2006/main'><sheetData><row><c r='C2'><f t='shared' si='1'/></c><c r='C1'><f t='shared' si='1' ref='C1:C2'>A1+$B$1</f></c><c r='C3'><f t='shared' si='1'/></c></row></sheetData></worksheet>");
        }
        var result=ExcelWorkbookLineage.inspect(new ByteArrayInputStream(bytes.toByteArray()),"Main",Set.of("Main"));
        assertTrue(result.dependencies().contains(new ExcelWorkbookLineage.Dependency("C2","Main","A2")));
        assertTrue(result.dependencies().contains(new ExcelWorkbookLineage.Dependency("C2","Main","B1")));
        assertEquals(List.of("C3"),result.unresolved());
    }

    @Test void wholeRowAndColumnRangesUseCanonicalAuthorizedSheetNames(){
        var refs=ExcelFormulaReferences.parse("SUM(main!A:C)+SUM('成本 表'!2:10)","Main",Set.of("Main","成本 表")).orElseThrow();
        assertEquals(Set.of(new ExcelFormulaReferences.Reference("Main","A:C"),
                new ExcelFormulaReferences.Reference("成本 表","2:10")),refs);
        assertTrue(ExcelFormulaReferences.parse("SUM(hidden!A:A)","Main",Set.of("Main")).isEmpty());
        assertTrue(ExcelFormulaReferences.parse("SUM(XFE:XFE)","Main",Set.of("Main")).isEmpty());
        assertTrue(ExcelFormulaReferences.parse("SUM(Main!A:A)","Main",Set.of("Main","main")).isEmpty());
    }
    @Test void sharedWholeAxisRangesShiftOnlyRelativeAxes(){
        var refs=ExcelFormulaReferences.translate("SUM($A:B)+SUM(1:$3)","Main",Set.of("Main"),"F1","G2").orElseThrow();
        assertEquals(Set.of(new ExcelFormulaReferences.Reference("Main","A:C"),
                new ExcelFormulaReferences.Reference("Main","2:3")),refs);
    }
}
