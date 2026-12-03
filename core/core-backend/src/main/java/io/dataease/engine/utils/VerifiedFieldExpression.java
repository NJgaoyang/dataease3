package io.dataease.engine.utils;

import java.util.*;

/**
 * Strict, deliberately small grammar for verified DataEase field expressions.
 * All dependencies are explicit numeric bracket IDs. No raw identifiers, escaped strings,
 * comments, subqueries, parameter tokens or arbitrary functions are accepted.
 * This verifier is not a SQL executor; the existing dialect compiler still renders SQL.
 */
public final class VerifiedFieldExpression {
    private VerifiedFieldExpression(){}
    private static final Map<String,int[]> FUNCTIONS=Map.ofEntries(
            Map.entry("ABS",new int[]{1,1}),Map.entry("ROUND",new int[]{1,2}),
            Map.entry("CEIL",new int[]{1,1}),Map.entry("CEILING",new int[]{1,1}),
            Map.entry("FLOOR",new int[]{1,1}),Map.entry("POWER",new int[]{2,2}),
            Map.entry("SQRT",new int[]{1,1}),Map.entry("MOD",new int[]{2,2}),
            Map.entry("SUM",new int[]{1,1}),Map.entry("AVG",new int[]{1,1}),
            Map.entry("MIN",new int[]{1,1}),Map.entry("MAX",new int[]{1,1}),
            Map.entry("COUNT",new int[]{1,1}),Map.entry("NULLIF",new int[]{2,2}),
            Map.entry("COALESCE",new int[]{2,16}),Map.entry("IFNULL",new int[]{2,2}),
            Map.entry("UPPER",new int[]{1,1}),Map.entry("LOWER",new int[]{1,1}),
            Map.entry("LENGTH",new int[]{1,1}),Map.entry("TRIM",new int[]{1,1}),
            Map.entry("CHAR_LENGTH",new int[]{1,1}),Map.entry("CONCAT",new int[]{1,16}),
            Map.entry("CONCAT_WS",new int[]{2,16}),Map.entry("SUBSTRING",new int[]{2,3}),
            Map.entry("LEFT",new int[]{2,2}),Map.entry("RIGHT",new int[]{2,2}),
            Map.entry("REPLACE",new int[]{3,3}),Map.entry("GREATEST",new int[]{2,16}),
            Map.entry("LEAST",new int[]{2,16}),Map.entry("YEAR",new int[]{1,1}),
            Map.entry("MONTH",new int[]{1,1}),Map.entry("DAY",new int[]{1,1}),
            Map.entry("DAYOFMONTH",new int[]{1,1}),Map.entry("QUARTER",new int[]{1,1}),
            Map.entry("DATE",new int[]{1,1}),Map.entry("DATEDIFF",new int[]{2,2}),
            Map.entry("DATE_FORMAT",new int[]{2,2}),Map.entry("STR_TO_DATE",new int[]{2,2}),
            Map.entry("STDDEV",new int[]{1,1}),Map.entry("VARIANCE",new int[]{1,1}));
    private static final Set<String> WINDOW_AGGREGATES=Set.of("SUM","AVG","MIN","MAX","COUNT");
    private static final Set<String> WINDOW_RANK=Set.of("ROW_NUMBER","RANK","DENSE_RANK");
    private static final Set<String> WINDOW_VALUES=Set.of("LAG","LEAD","FIRST_VALUE","LAST_VALUE");
    private static final Set<String> CAST_TYPES=Set.of("BOOLEAN","TINYINT","SMALLINT","INT","INTEGER","BIGINT",
            "LARGEINT","FLOAT","DOUBLE","DATE","DATETIME","STRING","CHAR","VARCHAR","DECIMAL");
    public record Result(Set<Long> fieldIds,boolean directReference){}
    public static Optional<Result> parse(String expression){
        if(expression==null||expression.isBlank()||expression.length()>16000
                ||expression.contains("--")||expression.contains("/*")||expression.contains("*/"))return Optional.empty();
        try{
            var parser=new Parser(expression);
            parser.expression(0);
            parser.space();
            if(parser.pos!=expression.length())return Optional.empty();
            return Optional.of(new Result(Set.copyOf(parser.ids),expression.matches("\\[-?[0-9]+]")));
        }catch(IllegalArgumentException ex){return Optional.empty();}
    }

    private static final class Parser{
        final String input;
        final Set<Long> ids=new LinkedHashSet<>();
        int pos,tokens;
        Parser(String input){this.input=input;}
        void space(){while(pos<input.length()&&(input.charAt(pos)==' '||input.charAt(pos)=='\t'
                ||input.charAt(pos)=='\r'||input.charAt(pos)=='\n'))pos++;}
        char peek(){space();return pos<input.length()?input.charAt(pos):'\0';}
        boolean take(char c){
            if(peek()!=c)return false;
            if(++tokens>1024)throw invalid();
            pos++;return true;
        }
        void expect(char c){if(!take(c))throw invalid();}
        boolean keyword(String word){
            space();
            int end=pos+word.length();
            if(end>input.length()||!input.regionMatches(true,pos,word,0,word.length())
                    ||(end<input.length()&&wordChar(input.charAt(end)))
                    ||(pos>0&&wordChar(input.charAt(pos-1))))return false;
            if(++tokens>1024)throw invalid();
            pos=end;return true;
        }
        void expectKeyword(String word){if(!keyword(word))throw invalid();}
        boolean operator(String operator){
            space();
            if(!input.startsWith(operator,pos))return false;
            if(++tokens>1024)throw invalid();
            pos+=operator.length();return true;
        }
        void comparison(int depth){
            expression(depth);
            if(keyword("IS")){
                keyword("NOT");
                expectKeyword("NULL");
                return;
            }
            boolean negated=keyword("NOT");
            if(keyword("BETWEEN")){
                expression(depth);expectKeyword("AND");expression(depth);return;
            }
            if(keyword("IN")){
                expect('(');expression(depth);
                int count=1;
                while(take(',')){if(++count>100)throw invalid();expression(depth);}
                expect(')');return;
            }
            if(keyword("LIKE")){expression(depth);return;}
            if(negated)throw invalid();
            if(operator(">=")||operator("<=")||operator("<>")||operator("!=")
                    ||operator("=")||operator(">")||operator("<")){
                expression(depth);return;
            }
            throw invalid();
        }
        void predicate(int depth){
            comparison(depth);
            while(keyword("AND")||keyword("OR"))comparison(depth);
        }
        // Only simple literal text: the downstream compiler performs textual
        // substitution. Do not accept field markers, escaping or SQL delimiters.
        void stringLiteral(){
            expect('\'');
            int start=pos;
            while(pos<input.length()&&input.charAt(pos)!='\''){
                char c=input.charAt(pos++);
                if(pos-start>1024||Character.isISOControl(c)||c=='\\'||c=='['||c==']'
                        ||c=='{'||c=='}'||c==36||c=='#'||c==96||c=='"'||c==';')throw invalid();
            }
            if(pos>=input.length())throw invalid();
            pos++;
        }
        int unsignedInt(int max){
            space();int start=pos;
            while(pos<input.length()&&digit(input.charAt(pos)))pos++;
            if(pos==start||pos-start>6)throw invalid();
            int n=Integer.parseInt(input.substring(start,pos));
            if(n>max)throw invalid();
            return n;
        }
        void cast(int depth){
            expect('(');expression(depth+1);expectKeyword("AS");space();
            int start=pos;
            while(pos<input.length()&&letter(input.charAt(pos)))pos++;
            String type=input.substring(start,pos).toUpperCase(Locale.ROOT);
            if(!CAST_TYPES.contains(type))throw invalid();
            if(take('(')){
                if(type.equals("DECIMAL")){
                    int precision=unsignedInt(38);
                    if(precision==0)throw invalid();
                    if(take(',')&&unsignedInt(38)>precision)throw invalid();
                }else if(type.equals("CHAR")||type.equals("VARCHAR")){
                    if(unsignedInt(65533)==0)throw invalid();
                }else throw invalid();
                expect(')');
            }
            expect(')');
        }
        void caseExpression(int depth){
            if(depth>32)throw invalid();
            boolean searched=keyword("WHEN");
            if(!searched){
                expression(depth);
                expectKeyword("WHEN");
            }
            int branches=0;
            do{
                if(++branches>32)throw invalid();
                if(searched)predicate(depth);else expression(depth);
                expectKeyword("THEN");
                expression(depth);
            }while(keyword("WHEN"));
            if(keyword("ELSE"))expression(depth);
            expectKeyword("END");
        }
        void window(int depth){
            if(depth>32)throw invalid();
            expect('(');
            if(keyword("PARTITION")){
                expectKeyword("BY");
                expression(depth+1);
                int count=1;
                while(take(',')){if(++count>32)throw invalid();expression(depth+1);}
            }
            if(keyword("ORDER")){
                expectKeyword("BY");
                int count=0;
                do{
                    if(++count>32)throw invalid();
                    expression(depth+1);
                    if(!keyword("ASC"))keyword("DESC");
                    if(keyword("NULLS")){
                        if(!keyword("FIRST"))expectKeyword("LAST");
                    }
                }while(take(','));
            }
            // Restrict frame bounds to explicit fixed row counts; no named windows,
            // arbitrary frame expressions, RANGE intervals or dialect-specific clauses.
            if(keyword("ROWS")){
                if(keyword("BETWEEN")){
                    frameBound(true);
                    expectKeyword("AND");
                    frameBound(false);
                }else frameBound(true);
            }
            expect(')');
        }
        void frameBound(boolean start){
            if(keyword("UNBOUNDED")){
                expectKeyword(start?"PRECEDING":"FOLLOWING");
                return;
            }
            if(keyword("CURRENT")){
                expectKeyword("ROW");
                return;
            }
            space();
            int begin=pos;
            while(pos<input.length()&&digit(input.charAt(pos)))pos++;
            if(pos==begin||pos-begin>7||Long.parseLong(input.substring(begin,pos))>1000000)throw invalid();
            if(!keyword("PRECEDING"))expectKeyword("FOLLOWING");
        }
        void expression(int depth){
            term(depth);
            while(take('+')||take('-'))term(depth);
        }
        void term(int depth){
            factor(depth);
            while(take('*')||take('/')||take('%'))factor(depth);
        }
        void factor(int depth){
            if(depth>32||++tokens>1024)throw invalid();
            if(take('+')||take('-')){factor(depth+1);return;}
            if(take('(')){expression(depth+1);expect(')');return;}
            if(take('[')){
                int start=pos;
                if(pos<input.length()&&input.charAt(pos)=='-')pos++;
                int digitStart=pos;
                while(pos<input.length()&&digit(input.charAt(pos)))pos++;
                if(pos==digitStart||pos>=input.length()||input.charAt(pos)!=']')throw invalid();
                long id=Long.parseLong(input.substring(start,pos));
                if(!Long.toString(id).equals(input.substring(start,pos)))throw invalid();
                ids.add(id);
                if(ids.size()>100)throw invalid();
                pos++;return;
            }
            char c=peek();
            if(c=='\''){stringLiteral();return;}
            if(digit(c)){
                while(pos<input.length()&&digit(input.charAt(pos)))pos++;
                if(pos<input.length()&&input.charAt(pos)=='.'){
                    pos++;int start=pos;
                    while(pos<input.length()&&digit(input.charAt(pos)))pos++;
                    if(start==pos)throw invalid();
                }
                return;
            }
            if(letter(c)){
                int start=pos;
                while(pos<input.length()&&(letter(input.charAt(pos))||input.charAt(pos)=='_'))pos++;
                String name=input.substring(start,pos).toUpperCase(Locale.ROOT);
                if("CASE".equals(name)){caseExpression(depth+1);return;}
                if("NULL".equals(name)||"TRUE".equals(name)||"FALSE".equals(name))return;
                if("CAST".equals(name)){cast(depth+1);return;}
                if("IF".equals(name)){
                    expect('(');predicate(depth+1);expect(',');
                    expression(depth+1);expect(',');expression(depth+1);expect(')');
                    return;
                }
                if(WINDOW_VALUES.contains(name)){
                    expect('(');expression(depth+1);
                    if(name.equals("LAG")||name.equals("LEAD")){
                        if(take(',')){expression(depth+1);if(take(','))expression(depth+1);}
                    }
                    expect(')');expectKeyword("OVER");window(depth+1);return;
                }
                if(WINDOW_RANK.contains(name)){
                    expect('(');expect(')');
                    expectKeyword("OVER");window(depth+1);
                    return;
                }
                var arity=FUNCTIONS.get(name);
                if(arity==null)throw invalid();
                expect('(');
                boolean distinct=(name.equals("COUNT")||name.equals("SUM")||name.equals("AVG"))&&keyword("DISTINCT");
                int count=1;expression(depth+1);
                while(take(',')){if(++count>arity[1])throw invalid();expression(depth+1);}
                expect(')');
                if(count<arity[0]||count>arity[1])throw invalid();
                if(keyword("OVER")){
                    if(distinct||!WINDOW_AGGREGATES.contains(name))throw invalid();
                    window(depth+1);
                }
                return;
            }
            throw invalid();
        }
        static boolean digit(char c){return c>='0'&&c<='9';}
        static boolean letter(char c){return c>='A'&&c<='Z'||c>='a'&&c<='z';}
        static boolean wordChar(char c){return letter(c)||digit(c)||c=='_';}
        static IllegalArgumentException invalid(){return new IllegalArgumentException("Unsupported field expression");}
    }
}
