#!/usr/bin/env bash
# Compile the dependency-free lineage classes with JDK 21 only; no Maven,
# npm, database, downloads or remote workflows.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
command -v javac >/dev/null || { echo "JDK 21 is required" >&2; exit 1; }
command -v java >/dev/null || { echo "JDK 21 is required" >&2; exit 1; }
TMP="$(mktemp -d)"
trap 'rm -rf -- "$TMP"' EXIT
SRC="$ROOT/core/core-backend/src/main/java/io/dataease/enterprise/service"
cat > "$TMP/SqlTemplateSmoke.java" <<'EOF'
package io.dataease.enterprise.service;
public class SqlTemplateSmoke {
    public static void main(String[] args) {
        String p="select id from t where ";
        expect(p+"$DE_PARAM{name like '%$[name]%'}",p+"(name like ?)");
        expect(p+"$DE_PARAM{(id=$[id]) AND (amount between $[lo] and $[hi])}",p+"((id = ?) AND (amount between ? AND ?))");
        expect(p+"$DE_PARAM{id in ($f2cde[12])}",p+"(id in (?))");
        expect(p+"id=${id}",p+"id=?");
        reject(p+"$DE_PARAM{name like '%$[name]%' OR 1=1}");
        reject("select id from t_${suffix}");
        reject(p+"$DE_PARAM{(id=$[id]) OR (id in (select id from private_table))}");
        reject(p+"id=${id}x");
        System.out.println("8 independent SQL template smoke checks passed");
    }
    static void expect(String input,String expected) {
        String actual=LineageSqlTemplate.normalize(input);
        if(!actual.equals(expected))throw new AssertionError(actual+" != "+expected);
    }
    static void reject(String input) {
        try{LineageSqlTemplate.normalize(input);throw new AssertionError("Unexpectedly accepted template");}
        catch(IllegalArgumentException expected){}
    }
}
EOF
cat > "$TMP/ExcelSmoke.java" <<'EOF'
package io.dataease.enterprise.service;
import java.util.*;
import java.io.*;
import java.util.zip.*;
import java.nio.charset.StandardCharsets;
public class ExcelSmoke {
    static int checks;
    public static void main(String[] args)throws Exception {
        var allowed=Set.of("Main","成本 表");
        check(ExcelFormulaReferences.parse("SUM(main!A:C)+SUM('成本 表'!2:10)","Main",allowed).orElseThrow().equals(Set.of(ref("Main","A:C"),ref("成本 表","2:10"))));
        check(ExcelFormulaReferences.translate("SUM($A:B)+SUM(1:$3)","Main",allowed,"F1","G2").orElseThrow().equals(Set.of(ref("Main","A:C"),ref("Main","2:3"))));
        check(ExcelFormulaReferences.translate("SUM(A1:B2)+$C1+D$3+$E$4","Main",allowed,"F1","G3").orElseThrow().equals(Set.of(ref("Main","B3:C4"),ref("Main","C3"),ref("Main","E3"),ref("Main","E4"))));
        for(String f:List.of("INDIRECT(\"A1\")","OFFSET(A1,1,1)","[other.xlsx]Sheet1!A1","Hidden!A1","named_range","SUM(XFE:XFE)"))
            check(ExcelFormulaReferences.parse(f,"Main",allowed).isEmpty());
        check(ExcelFormulaReferences.parse("\"A1\"","Main",allowed).orElseThrow().isEmpty());
        var result=ExcelWorkbookLineage.inspect(book("<c r='C2'><f t='shared' si='1'/></c><c r='C1'><f t='shared' si='1' ref='C1:C2'>A1+$B$1</f><v>secret</v></c><c r='C3'><f t='shared' si='1'/></c>"),"Main",allowed);
        check(result.dependencies().contains(new ExcelWorkbookLineage.Dependency("C2","Main","A2")));
        check(result.dependencies().contains(new ExcelWorkbookLineage.Dependency("C2","Main","B1")));
        check(result.unresolved().equals(List.of("C3")));
        check(!result.toString().contains("secret"));
        try{
            ExcelWorkbookLineage.inspect(book("<c r='C1'><f>A1</f></c><c r='C1'><f>A2</f></c>"),"Main",allowed);
            throw new AssertionError("Accepted duplicate");
        }catch(IOException expected){checks++;}
        System.out.println(checks+" independent Excel formula/workbook smoke checks passed");
    }
    static ExcelFormulaReferences.Reference ref(String s,String r){return new ExcelFormulaReferences.Reference(s,r);}
    static void check(boolean ok){if(!ok)throw new AssertionError("check "+(checks+1));checks++;}
    static ByteArrayInputStream book(String cells)throws IOException{
        var bytes=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(bytes)){
            entry(zip,"xl/workbook.xml","<workbook xmlns='http://schemas.openxmlformats.org/spreadsheetml/2006/main' xmlns:r='http://schemas.openxmlformats.org/officeDocument/2006/relationships'><sheets><sheet name='Main' r:id='r1'/></sheets></workbook>");
            entry(zip,"xl/_rels/workbook.xml.rels","<Relationships><Relationship Id='r1' Type='http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet' Target='worksheets/sheet1.xml'/></Relationships>");
            entry(zip,"xl/worksheets/sheet1.xml","<worksheet xmlns='http://schemas.openxmlformats.org/spreadsheetml/2006/main'><sheetData><row>"+cells+"</row></sheetData></worksheet>");
        }
        return new ByteArrayInputStream(bytes.toByteArray());
    }
    static void entry(ZipOutputStream zip,String name,String content)throws IOException{
        zip.putNextEntry(new ZipEntry(name));zip.write(content.getBytes(StandardCharsets.UTF_8));zip.closeEntry();
    }
}
EOF
javac -encoding UTF-8 --release 21 -d "$TMP/classes" \
  "$SRC/LineageSqlTemplate.java" "$SRC/ExcelFormulaReferences.java" "$SRC/ExcelWorkbookLineage.java" \
  "$TMP/SqlTemplateSmoke.java" "$TMP/ExcelSmoke.java"
java -cp "$TMP/classes" io.dataease.enterprise.service.SqlTemplateSmoke
java -cp "$TMP/classes" io.dataease.enterprise.service.ExcelSmoke
echo "Standalone lineage smoke checks completed; full SQL parser, Spring, database and browser tests remain separate."
