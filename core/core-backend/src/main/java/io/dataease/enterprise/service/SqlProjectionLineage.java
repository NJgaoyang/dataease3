package io.dataease.enterprise.service;

import net.sf.jsqlparser.expression.*;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.select.*;
import java.util.*;

/** Value lineage and separately classified query-control dependencies. */
final class SqlProjectionLineage {
    record Origin(String table,String column) {}
    record Projection(String output,Set<Origin> origins,boolean complete) {}
    static final Set<String> CONTROL_KINDS=Set.of("WHERE","JOIN","GROUP_BY","HAVING","ORDER_BY");
    record Control(String kind,Set<Origin> origins,boolean complete){}
    record Analysis(List<Projection> projections,List<Control> controls){}
    private final Map<String,Set<Origin>> controls=new LinkedHashMap<>();
    private final Set<String> incompleteControls=new HashSet<>();
    @FunctionalInterface interface Columns { List<String> columns(String table) throws Exception; }
    private record Relation(String name,String shortName,List<Projection> fields) {
        boolean matches(String qualifier){return Objects.equals(name,qualifier)||Objects.equals(shortName,qualifier);}
    }
    private static final Set<String> FUNCTIONS=Set.of("ABS","ROUND","FLOOR","CEIL","CEILING","SUM","AVG","MIN","MAX",
            "COUNT","COALESCE","NULLIF","IFNULL","IF","CONCAT","LOWER","UPPER","TRIM","LENGTH","SUBSTRING","REPLACE",
            "CHAR_LENGTH","CONCAT_WS","LEFT","RIGHT","GREATEST","LEAST","YEAR","MONTH","DAY","DAYOFMONTH","QUARTER",
            "DATE","DATEDIFF","DATE_FORMAT","STR_TO_DATE","STDDEV","VARIANCE","POWER","SQRT","MOD",
            "DATE_TRUNC","TIME_SLICE","TIMESTAMPDIFF","APPROX_COUNT_DISTINCT","PERCENTILE_APPROX");
    private static final Set<String> ANALYTIC=Set.of("SUM","AVG","MIN","MAX","COUNT","ROW_NUMBER","RANK","DENSE_RANK",
            "LEAD","LAG","FIRST_VALUE","LAST_VALUE","NTH_VALUE","NTILE","PERCENT_RANK","CUME_DIST");
    private static final Set<String> BINARY=Set.of("+","-","*","/","%","=","<>","!=","<",">","<=",">=","AND","OR","||","LIKE","NOT LIKE");
    private final Columns catalog;
    private final Map<String,List<Projection>> physical=new HashMap<>();
    private int budget=12000;
    private boolean containsUnion;
    private boolean containsWildcard;
    private boolean containsPositionalAliases;
    private SqlProjectionLineage(Columns catalog){this.catalog=catalog;}
    static List<Projection> parse(String sql,Columns catalog)throws Exception {
        return analyze(sql,catalog).projections();
    }
    static Analysis analyze(String sql,Columns catalog)throws Exception {
        if(sql==null||sql.isBlank()||sql.length()>100000)
            throw new IllegalArgumentException("Unsupported SQL");
        if(!(CCJSqlParserUtil.parse(LineageSqlTemplate.normalize(sql)) instanceof Select select))throw new IllegalArgumentException("SELECT required");
        var parser=new SqlProjectionLineage(catalog);
        var result=parser.select(select,new LinkedHashMap<>(),0);
        // Wildcards in CTEs can feed a later positional UNION too. Reject the
        // whole combination unless the datasource can certify projection ordering.
        if((parser.containsUnion||parser.containsPositionalAliases)&&parser.containsWildcard)
            throw new IllegalArgumentException("Wildcard with positional set operation");
        var dependencies=new ArrayList<Control>();
        for(var entry:parser.controls.entrySet())
            dependencies.add(new Control(entry.getKey(),Set.copyOf(entry.getValue()),!parser.incompleteControls.contains(entry.getKey())));
        return new Analysis(result,List.copyOf(dependencies));
    }
    private void tick(int depth){
        if(--budget<0||depth>24)throw new IllegalArgumentException("Lineage limit");
    }
    private List<Projection> select(Select select,Map<String,List<Projection>> inherited,int depth)throws Exception{
        tick(depth);
        Map<String,List<Projection>> ctes=new LinkedHashMap<>(inherited);
        if(select.getWithItemsList()!=null){
            Set<String> local=new HashSet<>();
            for(var with:select.getWithItemsList()){
                String name=identifier(with.getAlias().getName());
                if(!local.add(name))throw new IllegalArgumentException("Duplicate CTE");
                ctes.put(name,null); // prevent forward/recursive references falling through to physical tables
            }
            // WITH RECURSIVE qualifies the whole WITH clause; some parsers
            // attach the marker only to its first item.
            boolean recursiveWith=select.getWithItemsList().stream().anyMatch(w->w.isRecursive());
            for(var with:select.getWithItemsList()){
                var aliases=new ArrayList<String>();
                if(with.getWithItemList()!=null)for(var item:with.getWithItemList()){
                    if(item.getAlias()!=null||!(item.getExpression() instanceof Column column)
                            ||column.getTable()!=null&&!Objects.toString(column.getTable().getFullyQualifiedName(),"").isBlank())
                        throw new IllegalArgumentException("Unsupported CTE column alias");
                    aliases.add(identifier(column.getColumnName()));
                }
                if(!aliases.isEmpty())containsPositionalAliases=true;
                String name=identifier(with.getAlias().getName());
                var projected=recursiveWith?recursive(with.getSelect(),name,aliases,ctes,depth+1)
                        :rename(select(with.getSelect(),ctes,depth+1),aliases);
                ctes.put(name,projected);
            }
        }
        if(select instanceof ParenthesedSelect nested)return select(nested.getSelect(),ctes,depth+1);
        if(select instanceof SetOperationList set){
            containsUnion=true;
            if(set.getOperations().stream().anyMatch(op->!(op instanceof UnionOp)))throw new IllegalArgumentException("Unsupported set operation");
            List<Projection> merged=null;
            for(Select branch:set.getSelects()){
                var fields=select(branch,ctes,depth+1);
                if(merged==null){merged=new ArrayList<>(fields);continue;}
                if(merged.size()!=fields.size())throw new IllegalArgumentException("Set projection mismatch");
                for(int i=0;i<merged.size();i++){
                    var left=merged.get(i);var right=fields.get(i);
                    merged.set(i,merge(left.output(),List.of(left,right)));
                }
            }
            var result=merged==null?List.<Projection>of():List.copyOf(merged);
            if(set.getOrderByElements()!=null)for(var order:set.getOrderByElements())
                control("ORDER_BY",order.getExpression(),List.of(),result,ctes,depth+1,true);
            return result;
        }
        if(!(select instanceof PlainSelect plain))throw new IllegalArgumentException("Unsupported select");
        List<Relation> scope=new ArrayList<>();
        if(plain.getFromItem()!=null)scope.add(relation(plain.getFromItem(),ctes,depth+1));
        if(plain.getJoins()!=null)for(var join:plain.getJoins()){
            if(join.isNatural()||(join.getUsingColumns()!=null&&!join.getUsingColumns().isEmpty()))
                throw new IllegalArgumentException("Merged join columns");
            scope.add(relation(join.getRightItem(),ctes,depth+1));
        }
        if(scope.size()>40||scope.stream().map(Relation::name).distinct().count()!=scope.size())
            throw new IllegalArgumentException("Join limit or duplicate relation alias");
        List<Projection> result=new ArrayList<>();
        for(var item:plain.getSelectItems()){
            tick(depth);
            Expression expression=item.getExpression();
            if(expression instanceof AllColumns||expression instanceof AllTableColumns){
                containsWildcard=true;
                if(item.getAlias()!=null||containsUnion||containsPositionalAliases)
                    throw new IllegalArgumentException("Positional or aliased wildcard projection");
                List<Relation> sources;
                if(expression instanceof AllTableColumns qualified){
                    String qualifier=identifier(qualified.getTable().getFullyQualifiedName());
                    if(!expression.toString().equals(qualified.getTable().toString()+".*"))
                        throw new IllegalArgumentException("Modified wildcard projection");
                    sources=scope.stream().filter(r->r.matches(qualifier)).toList();
                }else{
                    if(!"*".equals(expression.toString()))
                        throw new IllegalArgumentException("Modified wildcard projection");
                    sources=scope;
                }
                // Only expand a uniquely identified relation. Metadata ordering is not
                // guaranteed by every provider, so do not infer positional UNION mappings.
                if(sources.size()!=1||sources.getFirst().fields().isEmpty())
                    throw new IllegalArgumentException("Ambiguous or unavailable wildcard projection");
                var names=new HashSet<String>();
                for(var field:sources.getFirst().fields()){
                    tick(depth);
                    if(field.output()==null||field.output().isBlank()||!names.add(field.output()))
                        throw new IllegalArgumentException("Ambiguous wildcard field");
                    result.add(field);
                    if(result.size()>1000)throw new IllegalArgumentException("Projection limit");
                }
                continue;
            }
            String output=item.getAlias()!=null?identifier(item.getAlias().getName()):
                    expression instanceof Column col?identifier(col.getColumnName()):expression.toString();
            var resolved=expression(expression,scope,ctes,depth+1);
            result.add(new Projection(output,resolved.origins(),resolved.complete()));
            if(result.size()>1000)throw new IllegalArgumentException("Projection limit");
        }
        // These references influence row selection/order/grouping, not the
        // value expression itself. Keep them separate at SQL-input scope.
        if(plain.getWhere()!=null)control("WHERE",plain.getWhere(),scope,List.of(),ctes,depth+1,false);
        if(plain.getJoins()!=null)for(var join:plain.getJoins())
            if(join.getOnExpressions()!=null)for(var on:join.getOnExpressions())
                control("JOIN",on,scope,List.of(),ctes,depth+1,false);
        if(plain.getGroupBy()!=null&&plain.getGroupBy().getGroupByExpressionList()!=null)
            for(Object item:plain.getGroupBy().getGroupByExpressionList()){
                if(item instanceof Expression expr)control("GROUP_BY",expr,scope,result,ctes,depth+1,true);
                else markIncomplete("GROUP_BY");
            }
        if(plain.getHaving()!=null)control("HAVING",plain.getHaving(),scope,result,ctes,depth+1,false);
        if(plain.getOrderByElements()!=null)for(var order:plain.getOrderByElements())
            control("ORDER_BY",order.getExpression(),scope,result,ctes,depth+1,true);
        return List.copyOf(result);
    }

    private void markIncomplete(String kind){
        controls.computeIfAbsent(kind,k->new LinkedHashSet<>());
        incompleteControls.add(kind);
    }
    private void control(String kind,Expression expr,List<Relation> scope,List<Projection> outputs,
                         Map<String,List<Projection>> ctes,int depth,boolean ordinal)throws Exception{
        tick(depth);
        // For boolean predicates, keep independently verified branches even
        // when another branch contains a dialect-specific or unknown expression.
        if(expr instanceof NotExpression not){
            control(kind,not.getExpression(),scope,outputs,ctes,depth+1,false);
            return;
        }
        if(expr instanceof net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList<?> list
                &&list.size()==1&&!(list instanceof RowConstructor<?>)){
            control(kind,list.get(0),scope,outputs,ctes,depth+1,ordinal);
            return;
        }
        if(expr instanceof Parenthesis par){
            control(kind,par.getExpression(),scope,outputs,ctes,depth+1,ordinal);
            return;
        }
        if(!ordinal&&expr instanceof BinaryExpression binary
                &&Set.of("AND","OR").contains(binary.getStringExpression().toUpperCase(Locale.ROOT))){
            control(kind,binary.getLeftExpression(),scope,outputs,ctes,depth+1,false);
            control(kind,binary.getRightExpression(),scope,outputs,ctes,depth+1,false);
            return;
        }
        Projection resolved;
        if(ordinal&&expr instanceof LongValue number){
            long index=number.getValue();
            resolved=index>0&&index<=outputs.size()?outputs.get((int)index-1):unknown();
        }else if(expr instanceof Column col&&!outputs.isEmpty()&&
                (col.getTable()==null||Objects.toString(col.getTable().getFullyQualifiedName(),"").isBlank())){
            var named=outputs.stream().filter(p->Objects.equals(p.output(),identifier(col.getColumnName()))).toList();
            var direct=expression(expr,scope,ctes,depth+1);
            // A conflicting alias and physical column is dialect-dependent.
            long candidates=scope.stream().flatMap(r->r.fields().stream())
                    .filter(p->Objects.equals(p.output(),identifier(col.getColumnName()))).count();
            resolved=named.size()==1&&(candidates==0||candidates==1&&direct.complete()&&direct.origins().equals(named.getFirst().origins()))
                    ?named.getFirst():named.isEmpty()?direct:unknown();
        }else resolved=expression(expr,scope,ctes,depth+1);
        var origins=controls.computeIfAbsent(kind,k->new LinkedHashSet<>());
        if(!resolved.complete()){markIncomplete(kind);return;}
        origins.addAll(resolved.origins());
        if(origins.size()>1000)throw new IllegalArgumentException("Control dependency limit");
    }

    /**
     * Solve recursive UNION value dependencies as a finite monotone fixed point.
     * This analyzes metadata only: it never evaluates a recursive SQL query.
     * A forward/self reference in the anchor remains unresolved. Mutual recursion,
     * ambiguous positions and nonconvergent or excessively large graphs fail closed.
     */
    private List<Projection> recursive(Select body,String name,List<String> aliases,
                                       Map<String,List<Projection>> ctes,int depth)throws Exception{
        tick(depth);
        while(body instanceof ParenthesedSelect nested){
            if(nested.getWithItemsList()!=null&&!nested.getWithItemsList().isEmpty())
                throw new IllegalArgumentException("Nested recursive CTE scope");
            body=nested.getSelect();tick(depth);
        }
        if(!(body instanceof SetOperationList set)){
            // WITH RECURSIVE may also contain ordinary, nonrecursive CTEs.
            return rename(select(body,ctes,depth+1),aliases);
        }
        if(set.getWithItemsList()!=null&&!set.getWithItemsList().isEmpty())
            throw new IllegalArgumentException("Nested recursive CTE scope");
        if(set.getSelects().size()<2||set.getSelects().size()>16
                ||set.getOperations().stream().anyMatch(op->!(op instanceof UnionOp)))
            throw new IllegalArgumentException("Unsupported recursive UNION");
        containsUnion=true;
        var anchor=rename(select(set.getSelects().getFirst(),ctes,depth+1),aliases);
        if(anchor.isEmpty()||anchor.stream().map(Projection::output).distinct().count()!=anchor.size())
            throw new IllegalArgumentException("Ambiguous recursive CTE columns");
        var current=anchor;
        for(int iteration=0;iteration<64;iteration++){
            ctes.put(name,current);
            var next=new ArrayList<>(current);
            for(var branch:set.getSelects().subList(1,set.getSelects().size())){
                var fields=select(branch,ctes,depth+1);
                if(fields.size()!=current.size())throw new IllegalArgumentException("Recursive projection mismatch");
                for(int i=0;i<fields.size();i++){
                    tick(depth);
                    next.set(i,merge(anchor.get(i).output(),List.of(next.get(i),fields.get(i))));
                }
            }
            if(next.equals(current)){
                if(set.getOrderByElements()!=null)for(var order:set.getOrderByElements())
                    control("ORDER_BY",order.getExpression(),List.of(),next,ctes,depth+1,true);
                return List.copyOf(next);
            }
            current=List.copyOf(next);
        }
        throw new IllegalArgumentException("Recursive CTE lineage limit");
    }

    private Relation relation(FromItem item,Map<String,List<Projection>> ctes,int depth)throws Exception{
        tick(depth);
        if(item instanceof Table table){
            if(table.getPivot()!=null||table.getUnPivot()!=null)throw new IllegalArgumentException("Pivoted relation");
            String name=identifier(table.getFullyQualifiedName());
            String alias=table.getAlias()==null?name:identifier(table.getAlias().getName());
            List<Projection> fields;
            if(ctes.containsKey(name)){
                fields=ctes.get(name);
                if(fields==null)throw new IllegalArgumentException("Unresolved CTE");
            }else{
                fields=physical.get(name);
                if(fields==null){
                    if(physical.size()>=40)throw new IllegalArgumentException("Table limit");
                    List<String> columns=catalog.columns(name);
                    if(columns==null||columns.isEmpty()||columns.size()>1000
                            ||columns.stream().anyMatch(c->c==null||c.isBlank())
                            ||new HashSet<>(columns).size()!=columns.size())
                        throw new IllegalArgumentException("Unavailable or ambiguous columns");
                    fields=columns.stream()
                            .map(c->new Projection(c,Set.of(new Origin(name,c)),true)).toList();
                    physical.put(name,fields);
                }
            }
            var aliases=aliasColumns(table.getAlias());
            // The catalog guarantees field identity, but not column ordinal order
            // for every physical provider. Never positionally rename physical columns.
            if(!aliases.isEmpty()&&!ctes.containsKey(name))
                throw new IllegalArgumentException("Physical column alias order unavailable");
            return new Relation(alias,table.getAlias()==null?identifier(table.getName()):null,rename(fields,aliases));
        }
        if(item instanceof ParenthesedSelect nested&&nested.getAlias()!=null){
            if(nested.getPivot()!=null||nested.getUnPivot()!=null)throw new IllegalArgumentException("Pivoted relation");
            var aliases=aliasColumns(nested.getAlias());
            return new Relation(identifier(nested.getAlias().getName()),null,rename(select(nested,ctes,depth+1),aliases));
        }
        throw new IllegalArgumentException("Unsupported relation");
    }
    private List<String> aliasColumns(Alias alias){
        if(alias==null||alias.getAliasColumns()==null||alias.getAliasColumns().isEmpty())return List.of();
        containsPositionalAliases=true;
        var names=new ArrayList<String>();
        for(var column:alias.getAliasColumns()){
            if(column.colDataType!=null)throw new IllegalArgumentException("Typed alias column");
            names.add(identifier(column.name));
        }
        return names;
    }
    private static List<Projection> rename(List<Projection> fields,List<String> names){
        if(names.isEmpty())return fields;
        if(names.size()!=fields.size()||new HashSet<>(names).size()!=names.size()
                ||names.stream().anyMatch(n->n==null||n.isBlank()))
            throw new IllegalArgumentException("Alias column mismatch");
        List<Projection> result=new ArrayList<>();
        for(int i=0;i<fields.size();i++){
            var field=fields.get(i);
            result.add(new Projection(names.get(i),field.origins(),field.complete()));
        }
        return List.copyOf(result);
    }
    private Projection expression(Expression e,List<Relation> scope,Map<String,List<Projection>> ctes,int depth)throws Exception{
        tick(depth);
        if(e==null)return unknown();
        if(e instanceof Select nested){
            // A scalar subquery contributes its single output value. No outer
            // column names are guessed; correlated outputs remain unresolved.
            var projections=select(nested,ctes,depth+1);
            return projections.size()==1?projections.getFirst():unknown();
        }
        if(e instanceof AnalyticExpression window)return analytic(window,scope,ctes,depth+1);
        if(e instanceof Column column){
            String name=identifier(column.getColumnName());
            String qualifier=column.getTable()==null?null:identifier(column.getTable().getFullyQualifiedName());
            List<Projection> matches=new ArrayList<>();
            for(var relation:scope){
                if(qualifier!=null&&!qualifier.isBlank()&&!relation.matches(qualifier))continue;
                for(var field:relation.fields())if(name.equals(field.output()))matches.add(field);
            }
            return matches.size()==1?matches.getFirst():unknown();
        }
        if(e instanceof LongValue||e instanceof DoubleValue||e instanceof StringValue||e instanceof NullValue||
                e instanceof DateValue||e instanceof TimeValue||e instanceof TimestampValue||e instanceof JdbcParameter)
            return new Projection("",Set.of(),true);
        if(e instanceof NotExpression not)return expression(not.getExpression(),scope,ctes,depth+1);
        if(e instanceof Parenthesis par)return expression(par.getExpression(),scope,ctes,depth+1);
        if(e instanceof net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList<?> list
                &&list.size()==1&&!(list instanceof RowConstructor<?>))
            return expression(list.get(0),scope,ctes,depth+1);
        if(e instanceof SignedExpression signed)return expression(signed.getExpression(),scope,ctes,depth+1);
        if(e instanceof CastExpression cast)return expression(cast.getLeftExpression(),scope,ctes,depth+1);
        if(e instanceof BinaryExpression binary&&BINARY.contains(binary.getStringExpression().toUpperCase(Locale.ROOT)))
            return merge("",List.of(expression(binary.getLeftExpression(),scope,ctes,depth+1),
                    expression(binary.getRightExpression(),scope,ctes,depth+1)));
        if(e instanceof net.sf.jsqlparser.expression.operators.relational.Between between)
            return merge("",List.of(expression(between.getLeftExpression(),scope,ctes,depth+1),
                    expression(between.getBetweenExpressionStart(),scope,ctes,depth+1),
                    expression(between.getBetweenExpressionEnd(),scope,ctes,depth+1)));
        if(e instanceof net.sf.jsqlparser.expression.operators.relational.IsNullExpression isNull)
            return expression(isNull.getLeftExpression(),scope,ctes,depth+1);
        if(e instanceof net.sf.jsqlparser.expression.operators.relational.InExpression subquery
                &&subquery.getRightExpression() instanceof Select nested){
            return merge("",List.of(expression(subquery.getLeftExpression(),scope,ctes,depth+1),
                    expression(nested,scope,ctes,depth+1)));
        }
        if(e instanceof net.sf.jsqlparser.expression.operators.relational.InExpression in
                &&in.getRightExpression() instanceof net.sf.jsqlparser.expression.operators.relational.ExpressionList<?> list){
            List<Projection> parts=new ArrayList<>();
            parts.add(expression(in.getLeftExpression(),scope,ctes,depth+1));
            for(Object arg:list){
                if(!(arg instanceof Expression value))return unknown();
                parts.add(expression(value,scope,ctes,depth+1));
            }
            return merge("",parts);
        }
        if(e instanceof CaseExpression branch){
            List<Projection> parts=new ArrayList<>();
            if(branch.getSwitchExpression()!=null)parts.add(expression(branch.getSwitchExpression(),scope,ctes,depth+1));
            for(var when:branch.getWhenClauses()){
                parts.add(expression(when.getWhenExpression(),scope,ctes,depth+1));
                parts.add(expression(when.getThenExpression(),scope,ctes,depth+1));
            }
            if(branch.getElseExpression()!=null)parts.add(expression(branch.getElseExpression(),scope,ctes,depth+1));
            return merge("",parts);
        }
        if(e instanceof Function function&&FUNCTIONS.contains(function.getName().toUpperCase(Locale.ROOT))
                &&function.getParameters()!=null&&!function.isAllColumns()
                &&function.getNamedParameters()==null&&function.getAttribute()==null&&function.getKeep()==null
                &&(function.getOrderByElements()==null||function.getOrderByElements().isEmpty())){
            List<Projection> parts=new ArrayList<>();
            for(Expression arg:function.getParameters())parts.add(expression(arg,scope,ctes,depth+1));
            return merge("",parts);
        }
        return unknown();
    }
    private Projection analytic(AnalyticExpression window,List<Relation> scope,
                                Map<String,List<Projection>> ctes,int depth)throws Exception{
        tick(depth);
        String name=window.getName();
        if(name==null||!ANALYTIC.contains(name.toUpperCase(Locale.ROOT))
                ||window.getType()!=AnalyticType.OVER||window.getWindowName()!=null
                ||window.getKeep()!=null
                ||(window.getWindowDefinition()!=null&&window.getWindowDefinition().getWindowName()!=null))
            return unknown();
        List<Projection> parts=new ArrayList<>();
        for(Expression arg:new Expression[]{window.getExpression(),window.getOffset(),window.getDefaultValue(),window.getFilterExpression()})
            if(arg!=null)parts.add(expression(arg,scope,ctes,depth+1));
        if(window.getPartitionExpressionList()!=null)for(Object part:window.getPartitionExpressionList()){
            if(!(part instanceof Expression expr))return unknown();
            parts.add(expression(expr,scope,ctes,depth+1));
        }
        for(var order:List.of(Optional.ofNullable(window.getOrderByElements()).orElse(List.of()),
                              Optional.ofNullable(window.getFuncOrderBy()).orElse(List.of())))
            for(var item:order)parts.add(expression(item.getExpression(),scope,ctes,depth+1));
        var frame=window.getWindowElement();
        if(frame!=null){
            if(frame.getOffset()!=null&&frame.getOffset().getExpression()!=null)
                parts.add(expression(frame.getOffset().getExpression(),scope,ctes,depth+1));
            var range=frame.getRange();
            if(range!=null)for(WindowOffset offset:new WindowOffset[]{range.getStart(),range.getEnd()}){
                if(offset==null)return unknown();
                if(offset.getExpression()!=null)parts.add(expression(offset.getExpression(),scope,ctes,depth+1));
            }
        }
        return merge("",parts);
    }
    private static Projection unknown(){return new Projection("",Set.of(),false);}
    private static Projection merge(String output,List<Projection> parts){
        Set<Origin> origins=new LinkedHashSet<>();
        for(var part:parts){if(!part.complete())return new Projection(output,Set.of(),false);origins.addAll(part.origins());}
        if(origins.size()>1000)throw new IllegalArgumentException("Origin limit");
        return new Projection(output,Collections.unmodifiableSet(origins),true);
    }
    private static String identifier(String name){
        if(name==null)return null;
        // Strip quotes only from one simple identifier; do not normalize schema-qualified names.
        if(name.length()>1&&((name.startsWith("`")&&name.endsWith("`"))||(name.startsWith("\"")&&name.endsWith("\"")))
                &&name.substring(1,name.length()-1).indexOf('.')<0)
            return name.substring(1,name.length()-1);
        return name;
    }
}
