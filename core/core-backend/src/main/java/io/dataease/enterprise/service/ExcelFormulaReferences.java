package io.dataease.enterprise.service;

import java.util.*;
import java.util.regex.Pattern;

/** Static A1 references only. No formula evaluation, external links, named ranges or dynamic addressing. */
final class ExcelFormulaReferences {
    record Reference(String sheet,String range){}
    private static final Set<String> FUNCTIONS=Set.of("SUM","AVERAGE","MIN","MAX","COUNT","COUNTA","IF","IFERROR",
            "AND","OR","NOT","ABS","ROUND","ROUNDUP","ROUNDDOWN","INT","MOD","POWER","SQRT","SUMIF","SUMIFS",
            "COUNTIF","COUNTIFS","AVERAGEIF","AVERAGEIFS","CONCAT","CONCATENATE","LEFT","RIGHT","MID","LEN","TRIM",
            "UPPER","LOWER","DATE","YEAR","MONTH","DAY","TEXT","VLOOKUP","HLOOKUP","INDEX","MATCH","XLOOKUP");
    private static final Pattern FUNCTION=Pattern.compile("[A-Za-z_][A-Za-z0-9_.]*\\s*(?=\\()");
    private static final Pattern REFERENCE=Pattern.compile("(?:(?:'((?:[^']|'')+)'|([\\p{L}\\p{N}_\\.]+))!)?(\\$?[A-Za-z]{1,3}\\$?[1-9][0-9]{0,6})(?::(\\$?[A-Za-z]{1,3}\\$?[1-9][0-9]{0,6}))?(?![A-Za-z0-9_.$])");
    private static final Pattern WHOLE_RANGE=Pattern.compile("(?:(?:'((?:[^']|'')+)'|([\\p{L}\\p{N}_\\.]+))!)?(\\$?[A-Za-z]{1,3}:\\$?[A-Za-z]{1,3}|\\$?[1-9][0-9]{0,6}:\\$?[1-9][0-9]{0,6})(?![A-Za-z0-9_.$])");
    private static final Pattern NUMBER=Pattern.compile("(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[Ee][+-]?[0-9]+)?");
    private static final Pattern BOOLEAN=Pattern.compile("(?i)(?:TRUE|FALSE)(?![A-Za-z0-9_])");
    private ExcelFormulaReferences(){}
    static Optional<Set<Reference>> parse(String formula,String currentSheet,Set<String> allowed){
        return parse(formula,currentSheet,allowed,0,0);
    }
    static Optional<Set<Reference>> translate(String formula,String currentSheet,Set<String> allowed,String anchor,String target){
        if(cell(anchor)==null||cell(target)==null)return Optional.empty();
        return parse(formula,currentSheet,allowed,column(target)-column(anchor),row(target)-row(anchor));
    }
    private static Optional<Set<Reference>> parse(String formula,String currentSheet,Set<String> allowed,int dx,int dy){
        if(formula==null||formula.isBlank()||formula.length()>8192)return Optional.empty();
        var result=new LinkedHashSet<Reference>();
        int depth=0;
        for(int i=formula.startsWith("=")?1:0;i<formula.length();){
            char ch=formula.charAt(i);
            if(Character.isWhitespace(ch)){i++;continue;}
            if(ch=='"'){
                boolean closed=false;i++;
                while(i<formula.length()){
                    if(formula.charAt(i++)=='"'){
                        if(i<formula.length()&&formula.charAt(i)=='"'){i++;continue;}
                        closed=true;break;
                    }
                }
                if(!closed)return Optional.empty();
                continue;
            }
            var fn=FUNCTION.matcher(formula);fn.region(i,formula.length());
            if(fn.lookingAt()){
                if(!FUNCTIONS.contains(fn.group().trim().toUpperCase(Locale.ROOT)))return Optional.empty();
                i=fn.end();continue;
            }
            var whole=WHOLE_RANGE.matcher(formula);whole.region(i,formula.length());
            if(whole.lookingAt()){
                String sheet=canonicalSheet(whole.group(1)!=null?whole.group(1).replace("''","'"):whole.group(2)!=null?whole.group(2):currentSheet,allowed);
                String[] ends=whole.group(3).split(":");
                String first=shiftAxis(ends[0],dx,dy),last=shiftAxis(ends[1],dx,dy);
                if(sheet==null||first==null||last==null)return Optional.empty();
                result.add(new Reference(sheet,first+":"+last));
                if(result.size()>256)return Optional.empty();
                i=whole.end();continue;
            }
            var ref=REFERENCE.matcher(formula);ref.region(i,formula.length());
            if(ref.lookingAt()){
                String sheet=ref.group(1)!=null?ref.group(1).replace("''","'"):ref.group(2)!=null?ref.group(2):currentSheet;
                String first=shift(ref.group(3),dx,dy),last=ref.group(4)==null?null:shift(ref.group(4),dx,dy);
                sheet=canonicalSheet(sheet,allowed);
                if(sheet==null||first==null||(ref.group(4)!=null&&last==null))return Optional.empty();
                result.add(new Reference(sheet,last==null?first:first+":"+last));
                if(result.size()>256)return Optional.empty();
                i=ref.end();continue;
            }
            var number=NUMBER.matcher(formula);number.region(i,formula.length());
            if(number.lookingAt()){i=number.end();continue;}
            var bool=BOOLEAN.matcher(formula);bool.region(i,formula.length());
            if(bool.lookingAt()){i=bool.end();continue;}
            if(ch=='('){if(++depth>64)return Optional.empty();i++;continue;}
            if(ch==')'){if(--depth<0)return Optional.empty();i++;continue;}
            if("+-*/^&%=<>,;".indexOf(ch)>=0){i++;continue;}
            return Optional.empty();
        }
        return depth==0?Optional.of(Set.copyOf(result)):Optional.empty();
    }
    private static String canonicalSheet(String name,Set<String> allowed){
        if(name==null)return null;
        String match=null;
        for(String candidate:allowed)if(name.equalsIgnoreCase(candidate)){
            if(match!=null&&!match.equals(candidate))return null;
            match=candidate;
        }
        return match;
    }
    private static String shiftAxis(String raw,int dx,int dy){
        boolean absolute=raw.startsWith("$");
        String axis=absolute?raw.substring(1):raw;
        if(axis.matches("[A-Za-z]{1,3}")){
            String shifted=shift((absolute?"$":"")+axis+"$1",dx,0);
            return shifted==null?null:shifted.substring(0,shifted.length()-1);
        }
        if(axis.matches("[1-9][0-9]{0,6}")){
            String shifted=shift("$A"+(absolute?"$":"")+axis,0,dy);
            return shifted==null?null:shifted.substring(1);
        }
        return null;
    }
    private static String shift(String raw,int dx,int dy){
        String normalized=cell(raw);
        if(normalized==null)return null;
        int split=0;while(split<normalized.length()&&Character.isLetter(normalized.charAt(split)))split++;
        int col=column(normalized)+(raw.startsWith("$")?0:dx);
        int row=row(normalized)+(raw.substring(split+(raw.startsWith("$")?1:0)).startsWith("$")?0:dy);
        if(col<1||col>16384||row<1||row>1048576)return null;
        StringBuilder result=new StringBuilder();
        while(col>0){col--;result.append((char)('A'+col%26));col/=26;}
        return result.reverse().append(row).toString();
    }
    private static int column(String raw){
        String value=raw.replace("$","").toUpperCase(Locale.ROOT);int col=0;
        for(int i=0;i<value.length()&&Character.isLetter(value.charAt(i));i++)col=col*26+value.charAt(i)-'A'+1;
        return col;
    }
    private static int row(String raw){
        String value=raw.replace("$","");int i=0;
        while(i<value.length()&&Character.isLetter(value.charAt(i)))i++;
        return Integer.parseInt(value.substring(i));
    }
    static boolean inside(String target,String range){
        if(cell(target)==null||range==null)return false;
        String[] bounds=range.split(":",-1);
        if(bounds.length!=2||cell(bounds[0])==null||cell(bounds[1])==null)return false;
        return column(target)>=column(bounds[0])&&column(target)<=column(bounds[1])
                &&row(target)>=row(bounds[0])&&row(target)<=row(bounds[1]);
    }
    static String cell(String raw){
        if(raw==null)return null;
        String value=raw.replace("$","").toUpperCase(Locale.ROOT);
        if(!value.matches("[A-Z]{1,3}[1-9][0-9]{0,6}"))return null;
        int i=0,column=0;
        while(i<value.length()&&value.charAt(i)>='A'&&value.charAt(i)<='Z')
            column=column*26+value.charAt(i++)-'A'+1;
        return column<=16384&&Integer.parseInt(value.substring(i))<=1048576?value:null;
    }
}
