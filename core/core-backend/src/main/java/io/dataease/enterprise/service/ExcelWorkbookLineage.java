package io.dataease.enterprise.service;

import javax.xml.stream.*;
import java.io.*;
import java.util.*;
import java.util.zip.ZipInputStream;

/** Bounded OOXML metadata reader: reads formulas, not cached values, and never evaluates them. */
final class ExcelWorkbookLineage {
    private static final int MAX_BYTES=32*1024*1024;
    private static final int MAX_ENTRIES=2048;
    private static final int MAX_FORMULAS=1000;
    record Dependency(String target,String upstreamSheet,String upstreamRange){}
    record Result(List<Dependency> dependencies,List<String> unresolved,List<String> warnings){}
    private static final String SHEET_NS="http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String REL_NS="http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private record Formula(String cell,String type,String sharedId,String range,String text){}
    private ExcelWorkbookLineage(){}

    static Result inspect(InputStream input,String sheet,Set<String> configured)throws Exception{
        Map<String,byte[]> entries=new HashMap<>();
        int total=0,count=0;
        try(var zip=new ZipInputStream(input)){
            for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()){
                if(++count>MAX_ENTRIES)throw new IOException("Workbook entry limit");
                String name=entry.getName();
                boolean keep=name.equals("xl/workbook.xml")||name.equals("xl/_rels/workbook.xml.rels")
                        ||name.matches("xl/worksheets/[A-Za-z0-9_-]+\\.xml");
                ByteArrayOutputStream buffer=keep?new ByteArrayOutputStream():null;
                byte[] bytes=new byte[8192];int n;
                while((n=zip.read(bytes))!=-1){
                    if((total+=n)>MAX_BYTES)throw new IOException("Workbook expansion limit");
                    if(keep)buffer.write(bytes,0,n);
                }
                if(keep&&entries.putIfAbsent(name,buffer.toByteArray())!=null)throw new IOException("Duplicate workbook entry");
                zip.closeEntry();
            }
        }
        Map<String,String> relations=new HashMap<>();
        var rel=xml(entries.get("xl/_rels/workbook.xml.rels"));
        try{
            while(rel.hasNext()){
                if(rel.next()!=XMLStreamConstants.START_ELEMENT||!"Relationship".equals(rel.getLocalName()))continue;
                String id=rel.getAttributeValue(null,"Id"),target=rel.getAttributeValue(null,"Target");
                String mode=rel.getAttributeValue(null,"TargetMode"),type=rel.getAttributeValue(null,"Type");
                if(id==null||target==null||"External".equalsIgnoreCase(mode)||type==null||!type.endsWith("/worksheet"))continue;
                String path=target.startsWith("/")?target.substring(1):"xl/"+target;
                if(!path.matches("xl/worksheets/[A-Za-z0-9_-]+\\.xml"))continue;
                if(relations.putIfAbsent(id,path)!=null)throw new IOException("Duplicate relationship");
            }
        }finally{rel.close();}
        Map<String,String> sheets=new HashMap<>();
        var book=xml(entries.get("xl/workbook.xml"));
        try{
            while(book.hasNext()){
                if(book.next()!=XMLStreamConstants.START_ELEMENT||!SHEET_NS.equals(book.getNamespaceURI())||!"sheet".equals(book.getLocalName()))continue;
                String name=book.getAttributeValue(null,"name"),id=book.getAttributeValue(REL_NS,"id");
                String path=relations.get(id);
                if(name!=null&&path!=null&&sheets.putIfAbsent(name,path)!=null)throw new IOException("Duplicate worksheet");
            }
        }finally{book.close();}
        String path=sheets.get(sheet);
        if(path==null||!configured.contains(sheet))throw new IOException("Worksheet unavailable");
        Set<String> allowed=new HashSet<>(configured);allowed.retainAll(sheets.keySet());
        var reader=xml(entries.get(path));
        List<Dependency> dependencies=new ArrayList<>();
        List<String> unresolved=new ArrayList<>();
        Set<String> warnings=new LinkedHashSet<>();
        String cell=null;int formulas=0;
        Set<String> formulaCells=new HashSet<>();
        List<Formula> collected=new ArrayList<>();
        Map<String,Formula> masters=new HashMap<>();
        Set<String> invalidMasters=new HashSet<>();
        try{
            while(reader.hasNext()){
                int event=reader.next();
                if(event==XMLStreamConstants.END_ELEMENT&&"c".equals(reader.getLocalName()))cell=null;
                if(event!=XMLStreamConstants.START_ELEMENT||!SHEET_NS.equals(reader.getNamespaceURI()))continue;
                if("c".equals(reader.getLocalName()))cell=ExcelFormulaReferences.cell(reader.getAttributeValue(null,"r"));
                if(!"f".equals(reader.getLocalName()))continue;
                if(++formulas>MAX_FORMULAS){warnings.add("EXCEL_FORMULA_LIMIT");break;}
                String type=reader.getAttributeValue(null,"t");
                String sharedId=reader.getAttributeValue(null,"si"),range=reader.getAttributeValue(null,"ref");
                String text=reader.getElementText();
                if(cell==null){warnings.add("EXCEL_FORMULA_PARTIAL");continue;}
                if(!formulaCells.add(cell))throw new IOException("Duplicate formula cell");
                var formula=new Formula(cell,type,sharedId,range,text);
                collected.add(formula);
                if("shared".equals(type)&&!text.isBlank()){
                    if(sharedId==null||!sharedId.matches("[0-9]{1,10}")||
                            !ExcelFormulaReferences.inside(cell,range)||masters.putIfAbsent(sharedId,formula)!=null)
                        invalidMasters.add(sharedId);
                }
            }
        }finally{reader.close();}
        for(var formula:collected){
            Optional<Set<ExcelFormulaReferences.Reference>> refs=Optional.empty();
            if(formula.type()==null||"normal".equals(formula.type())){
                refs=ExcelFormulaReferences.parse(formula.text(),sheet,allowed);
            }else if("shared".equals(formula.type())&&formula.sharedId()!=null&&!invalidMasters.contains(formula.sharedId())){
                var master=masters.get(formula.sharedId());
                if(master!=null&&ExcelFormulaReferences.inside(formula.cell(),master.range())
                        &&(formula==master||formula.text().isBlank()&&formula.range()==null))
                    refs=ExcelFormulaReferences.translate(master.text(),sheet,allowed,master.cell(),formula.cell());
            }
            if(refs.isEmpty()){unresolved.add(formula.cell());warnings.add("EXCEL_FORMULA_PARTIAL");continue;}
            if(dependencies.size()+refs.get().size()>5000){warnings.add("EXCEL_FORMULA_LIMIT");break;}
            for(var reference:refs.get().stream().sorted(Comparator.comparing(ExcelFormulaReferences.Reference::sheet)
                    .thenComparing(ExcelFormulaReferences.Reference::range)).toList())
                dependencies.add(new Dependency(formula.cell(),reference.sheet(),reference.range()));
        }
        return new Result(List.copyOf(dependencies),List.copyOf(unresolved),List.copyOf(warnings));
    }

    private static XMLStreamReader xml(byte[] bytes)throws XMLStreamException{
        if(bytes==null)throw new XMLStreamException("Workbook metadata missing");
        XMLInputFactory factory=XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD,false);
        factory.setProperty(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD,"");
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES,false);
        factory.setXMLResolver((publicId,systemId,baseUri,namespace)->{throw new XMLStreamException("External XML resource");});
        return factory.createXMLStreamReader(new ByteArrayInputStream(bytes));
    }
}
