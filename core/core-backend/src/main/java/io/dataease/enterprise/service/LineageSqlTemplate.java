package io.dataease.enterprise.service;

import java.util.regex.Pattern;

/**
 * Static analysis of a deliberately limited subset of DataEase templates.
 * Replace scalar predicate parameters with JDBC placeholders, not real user values.
 * Never resolve identifiers, SQL fragments, or optional block expressions by guessing.
 */
final class LineageSqlTemplate {
    private static final Pattern PARAM=Pattern.compile("\\$\\{[\\p{L}\\p{N}_-]{1,128}}|\\$f2cde\\[[0-9]{1,20}]");
    private static final Pattern PREDICATE_PREFIX=Pattern.compile("(?is).*(?:[=<>]|\\bLIKE|\\bIN\\s*\\()\\s*$");
    private static final Pattern SCALAR_SUFFIX=Pattern.compile("(?is)^\\s*(?:$|[);,]|\\b(?:AND|OR|GROUP|ORDER|HAVING|LIMIT|OFFSET|UNION|THEN|ELSE|END)\\b).*");
    private static final String IDENT="[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*){0,3}";
    private static final String BLOCK_PARAM="(?:\\$\\[[\\p{L}\\p{N}_-]{1,128}]|\\$f2cde\\[[0-9]{1,20}])";
    private static final String VALUE="(?:"+BLOCK_PARAM+"|'"+BLOCK_PARAM+"')";
    private static final String LIKE_VALUE="(?:"+BLOCK_PARAM+"|'[%_]{0,16}"+BLOCK_PARAM+"[%_]{0,16}')";
    private static final Pattern BLOCK_LIKE=Pattern.compile("(?i)^\\s*("+IDENT+")\\s*(LIKE|NOT\\s+LIKE)\\s*"+LIKE_VALUE+"\\s*$");
    private static final Pattern BLOCK_COMPARE=Pattern.compile("(?i)^\\s*("+IDENT+")\\s*(=|<>|!=|<=|>=|<|>|LIKE|NOT\\s+LIKE)\\s*"+VALUE+"\\s*$");
    private static final Pattern BLOCK_IN=Pattern.compile("(?i)^\\s*("+IDENT+")\\s*(IN|NOT\\s+IN)\\s*\\(\\s*"+VALUE+"\\s*\\)\\s*$");
    private static final Pattern BLOCK_BETWEEN=Pattern.compile("(?i)^\\s*("+IDENT+")\\s+(BETWEEN|NOT\\s+BETWEEN)\\s+"+VALUE+"\\s+AND\\s+"+VALUE+"\\s*$");
    private static final Pattern BLOCK_PREFIX=Pattern.compile("(?is).*\\b(?:WHERE|AND|OR|ON|HAVING)\\s*\\(*\\s*$");
    private static final Pattern BLOCK_SUFFIX=Pattern.compile("(?is)^\\s*(?:$|[);]|\\b(?:AND|OR|GROUP|ORDER|HAVING|LIMIT|OFFSET|UNION)\\b).*");
    private LineageSqlTemplate(){}
    static boolean conditional(String sql){return sql!=null&&sql.contains("$DE_PARAM{");}

    private static String predicate(String body){
        if(body.indexOf('\n')>=0||body.indexOf('\r')>=0)throw unsupported();
        return predicate(body.trim(),0,new int[]{0});
    }
    private static String predicate(String body,int depth,int[] budget){
        if(depth>16||++budget[0]>128||body.isBlank())throw unsupported();
        var like=BLOCK_LIKE.matcher(body);
        if(like.matches())return like.group(1)+" "+like.group(2)+" ?";
        var comparison=BLOCK_COMPARE.matcher(body);
        if(comparison.matches())return comparison.group(1)+" "+comparison.group(2)+" ?";
        var in=BLOCK_IN.matcher(body);
        if(in.matches())return in.group(1)+" "+in.group(2)+" (?)";
        var between=BLOCK_BETWEEN.matcher(body);
        if(between.matches())return between.group(1)+" "+between.group(2)+" ? AND ?";
        // Only parenthesized, independently certified predicate leaves can be
        // composed. This avoids mistaking BETWEEN ... AND ... for a conjunction.
        if(body.charAt(0)!='(')throw unsupported();
        int nesting=0,end=-1;boolean quoted=false,parameter=false;
        for(int i=0;i<body.length();i++){
            char ch=body.charAt(i);
            if(ch=='['&&!quoted){parameter=true;continue;}
            if(ch==']'&&parameter){parameter=false;continue;}
            if(parameter)continue;
            if(ch=='\''){quoted=!quoted;continue;}
            if(quoted)continue;
            if(ch=='('){if(++nesting>16)throw unsupported();}
            else if(ch==')'&&--nesting==0){end=i;break;}
        }
        if(end<0||quoted||parameter)throw unsupported();
        String left="("+predicate(body.substring(1,end).trim(),depth+1,budget)+")";
        String rest=body.substring(end+1).trim();
        if(rest.isEmpty())return left;
        var op=Pattern.compile("(?i)^(AND|OR)\\s*\\(").matcher(rest);
        if(!op.find())throw unsupported();
        String right=rest.substring(op.end()-1);
        return left+" "+op.group(1).toUpperCase(java.util.Locale.ROOT)+" "+predicate(right,depth+1,budget);
    }

    static String normalize(String sql){
        if(sql==null||sql.length()>200000||sql.isBlank())throw unsupported();
        if(sql.indexOf('$')<0)return sql;
        StringBuilder out=new StringBuilder(sql.length());
        int count=0;
        for(int i=0;i<sql.length();){
            char ch=sql.charAt(i);
            if(ch=='-'&&i+1<sql.length()&&sql.charAt(i+1)=='-'||
                    ch=='/'&&i+1<sql.length()&&sql.charAt(i+1)=='*'||ch=='#')
                throw unsupported(); // ambiguous dialect comment/conditional syntax
            if(ch=='\''||ch=='"'||ch==96){
                int start=i++;
                boolean closed=false;
                while(i<sql.length()){
                    char next=sql.charAt(i++);
                    if(next=='\\')throw unsupported(); // dialect-dependent escaping
                    if(next==ch){
                        if(i<sql.length()&&sql.charAt(i)==ch){i++;continue;}
                        closed=true;break;
                    }
                }
                if(!closed)throw unsupported();
                String literal=sql.substring(start,i);
                if(literal.indexOf('$')<0){out.append(literal);continue;}
                if(ch!='\''||!PARAM.matcher(literal.substring(1,literal.length()-1)).matches()
                        ||!scalarPosition(out,sql.substring(i)))throw unsupported();
                out.append('?');if(++count>128)throw unsupported();
                continue;
            }
            if(ch=='$'){
                if(sql.startsWith("$DE_PARAM{",i)){
                    int start=i+"$DE_PARAM{".length(),end=sql.indexOf('}',start);
                    if(end<0||end-start>1024
                            ||!BLOCK_PREFIX.matcher(out.substring(Math.max(0,out.length()-256))).matches()
                            ||!BLOCK_SUFFIX.matcher(sql.substring(end+1)).matches())throw unsupported();
                    out.append('(').append(predicate(sql.substring(start,end))).append(')');
                    i=end+1;if(++count>128)throw unsupported();continue;
                }
                var matcher=PARAM.matcher(sql);matcher.region(i,sql.length());
                if(!matcher.lookingAt()||!scalarPosition(out,sql.substring(matcher.end())))throw unsupported();
                out.append('?');i=matcher.end();if(++count>128)throw unsupported();
                continue;
            }
            out.append(ch);i++;
        }
        return out.toString();
    }
    private static boolean scalarPosition(StringBuilder prefix,String suffix){
        // A value must be an entire predicate operand, not part of a name or token.
        String tail=prefix.substring(Math.max(0,prefix.length()-128));
        return PREDICATE_PREFIX.matcher(tail).matches()&&SCALAR_SUFFIX.matcher(suffix).matches();
    }
    private static IllegalArgumentException unsupported(){return new IllegalArgumentException("Dynamic SQL structure unresolved");}
}
