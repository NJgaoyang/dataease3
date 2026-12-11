package io.dataease.ai.scene.report;

import io.dataease.ai.support.AiErrors;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/** Small arithmetic language on aggregate operands A..D. Not SQL, SpEL, JS or a model tool. */
final class AiReportCombinationFormula {
    private interface Node { BigDecimal evaluate(List<BigDecimal> values); }
    private final String source;
    private final Node root;
    private final int count;
    private AiReportCombinationFormula(String source,Node root,int count){this.source=source;this.root=root;this.count=count;}
    String source(){return source;}
    static AiReportCombinationFormula parse(String source,int count){
        if(source==null||source.length()>256||count<2||count>4||
                !source.matches("[A-D0-9.()+*/ \\-]+"))throw AiErrors.error("invalid");
        var parser=new Parser(source,count);
        Node root=parser.expression(0);
        parser.space();
        if(parser.pos!=source.length()||parser.used.size()!=count)throw AiErrors.error("invalid");
        return new AiReportCombinationFormula(source,root,count);
    }
    String evaluate(List<String> values){
        if(values==null||values.size()!=count)throw AiErrors.error("invalid");
        var numbers=new ArrayList<BigDecimal>();
        for(String value:values){
            var number=AiReportNumbers.number(value);
            if(value!=null&&number==null)throw AiErrors.error("response_invalid");
            numbers.add(number);
        }
        try{return AiReportNumbers.text(root.evaluate(numbers));}
        catch(ArithmeticException overflow){return null;}
    }
    private static BigDecimal bounded(BigDecimal n){
        if(n==null)return null;
        if(n.precision()>256||Math.abs((long)n.scale())>256)throw new ArithmeticException("numeric bound");
        return n;
    }
    private static BigDecimal arithmetic(char op,BigDecimal a,BigDecimal b){
        if(a==null||b==null)return null;
        return bounded(switch(op){
            case '+' -> a.add(b);
            case '-' -> a.subtract(b);
            case '*' -> a.multiply(b);
            case '/' -> b.signum()==0?null:a.divide(b,12,RoundingMode.HALF_UP);
            default -> throw new ArithmeticException("operator");
        });
    }
    private static final class Parser {
        final String source; final int count; int pos,nodes; final Set<Integer> used=new HashSet<>();
        Parser(String source,int count){this.source=source;this.count=count;}
        void space(){while(pos<source.length()&&source.charAt(pos)==' ')pos++;}
        char peek(){space();return pos<source.length()?source.charAt(pos):'\0';}
        void node(){if(++nodes>64)throw AiErrors.error("invalid");}
        Node expression(int depth){
            if(depth>12)throw AiErrors.error("invalid");
            Node value=term(depth);
            while(peek()=='+'||peek()=='-'){
                char op=source.charAt(pos++);Node left=value,right=term(depth);node();
                value=v->arithmetic(op,left.evaluate(v),right.evaluate(v));
            }
            return value;
        }
        Node term(int depth){
            Node value=factor(depth);
            while(peek()=='*'||peek()=='/'){
                char op=source.charAt(pos++);Node left=value,right=factor(depth);node();
                value=v->arithmetic(op,left.evaluate(v),right.evaluate(v));
            }
            return value;
        }
        Node factor(int depth){
            if(depth>12)throw AiErrors.error("invalid");
            node();char c=peek();
            if(c=='-'){pos++;Node child=factor(depth+1);return v->{var n=child.evaluate(v);return n==null?null:bounded(n.negate());};}
            if(c=='('){pos++;Node value=expression(depth+1);if(peek()!=')')throw AiErrors.error("invalid");pos++;return value;}
            if(c>='A'&&c<='D'){
                pos++;int index=c-'A';if(index>=count)throw AiErrors.error("invalid");used.add(index);return v->v.get(index);
            }
            int start=pos;
            while(pos<source.length()&&((source.charAt(pos)>='0'&&source.charAt(pos)<='9')||source.charAt(pos)=='.'))pos++;
            String literal=source.substring(start,pos);
            if(!literal.matches("[0-9]{1,12}(\\.[0-9]{1,12})?"))throw AiErrors.error("invalid");
            var n=new BigDecimal(literal);return v->n;
        }
    }
}
