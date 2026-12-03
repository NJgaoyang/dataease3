package io.dataease.enterprise.service;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SqlProjectionLineageTest {
    private List<String> columns(String table){return switch(table){
        case "orders"->List.of("id","amount","customer_id");
        case "customers"->List.of("id","name");
        default->throw new IllegalArgumentException("Unknown table");
    };}
    @Test void aliasesAndJoin()throws Exception{
        var result=SqlProjectionLineage.parse("select o.amount * 2 as total,c.name from orders o join customers c on o.customer_id=c.id",this::columns);
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount")),result.get(0).origins());
        assertEquals(Set.of(new SqlProjectionLineage.Origin("customers","name")),result.get(1).origins());
    }
    @Test void resolvesWindowValueAndPartitionOrderDependencies()throws Exception{
        var result=SqlProjectionLineage.parse(
                "select sum(amount) over(partition by customer_id order by id rows between 6 preceding and current row) as total from orders",this::columns);
        assertTrue(result.getFirst().complete());
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount"),new SqlProjectionLineage.Origin("orders","customer_id"),
                new SqlProjectionLineage.Origin("orders","id")),result.getFirst().origins());
        var rank=SqlProjectionLineage.parse("select row_number() over(order by amount) as rn from orders",this::columns);
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount")),rank.getFirst().origins());
    }
    @Test void resolvesExplicitCteColumnAliasesAndScalarSubquery()throws Exception{
        var result=SqlProjectionLineage.parse("with x(v) as (select amount from orders) select (select max(v) from x) as total from customers",this::columns);
        assertTrue(result.getFirst().complete());
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount")),result.getFirst().origins());
    }
    @Test void positionalAliasWithWildcardIsNotGuessed(){
        assertThrows(Exception.class,()->SqlProjectionLineage.parse("with x(a,b,c) as (select * from orders) select a from x",this::columns));
    }
    @Test void ambiguousColumnIsNotGuessed()throws Exception{
        var result=SqlProjectionLineage.parse("select id from orders o join customers c on o.customer_id=c.id",this::columns);
        assertFalse(result.getFirst().complete());
        assertTrue(result.getFirst().origins().isEmpty());
    }
    @Test void cteAndUnion()throws Exception{
        var result=SqlProjectionLineage.parse("with x as (select amount as v from orders) select v from x union all select id from customers",this::columns);
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount"),new SqlProjectionLineage.Origin("customers","id")),result.getFirst().origins());
    }
    @Test void expandsSingleTableWildcard()throws Exception{
        var result=SqlProjectionLineage.parse("select * from orders",this::columns);
        assertEquals(List.of("id","amount","customer_id"),result.stream().map(SqlProjectionLineage.Projection::output).toList());
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount")),result.get(1).origins());
    }
    @Test void expandsQualifiedJoinWildcard()throws Exception{
        var result=SqlProjectionLineage.parse("select c.*,o.amount from orders o join customers c on o.customer_id=c.id",this::columns);
        assertEquals(List.of("id","name","amount"),result.stream().map(SqlProjectionLineage.Projection::output).toList());
        assertEquals(Set.of(new SqlProjectionLineage.Origin("customers","id")),result.getFirst().origins());
    }
    @Test void expandsCteWildcard()throws Exception{
        var result=SqlProjectionLineage.parse("with x as (select amount as v from orders) select x.* from x",this::columns);
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount")),result.getFirst().origins());
    }
    @Test void wildcardInCteCannotBypassSetOperationGuard(){
        assertThrows(Exception.class,()->SqlProjectionLineage.parse(
                "with x as (select * from orders) select id from x union all select id from customers",this::columns));
        assertThrows(Exception.class,()->SqlProjectionLineage.parse(
                "with x as (select id from orders union all select id from customers) select * from x",this::columns));
    }
    @Test void unsafeWildcardsAreNotGuessed(){
        assertThrows(Exception.class,()->SqlProjectionLineage.parse("select * from orders o join customers c on o.customer_id=c.id",this::columns));
        assertThrows(Exception.class,()->SqlProjectionLineage.parse("select * from orders union all select * from orders",this::columns));
        assertThrows(Exception.class,()->SqlProjectionLineage.parse("select x.* from orders",this::columns));
        assertThrows(Exception.class,()->SqlProjectionLineage.parse("select * from orders",table->List.of("id","id")));
        assertThrows(Exception.class,()->SqlProjectionLineage.parse("select * from orders",table->List.of()));
    }

    @Test void predicatesInsideComputedOutputTrackAllSources()throws Exception{
        var result=SqlProjectionLineage.parse("select case when amount between id and customer_id then amount else 0 end as total from orders",this::columns);
        assertTrue(result.getFirst().complete());
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount"),new SqlProjectionLineage.Origin("orders","id"),
                new SqlProjectionLineage.Origin("orders","customer_id")),result.getFirst().origins());
        var in=SqlProjectionLineage.parse("select case when id in (customer_id,1) then amount else 0 end as total from orders",this::columns);
        assertTrue(in.getFirst().complete());
        assertEquals(result.getFirst().origins(),in.getFirst().origins());
    }
    @Test void supportedStarRocksFunctionsResolveExplicitArguments()throws Exception{
        var result=SqlProjectionLineage.parse("select greatest(amount,id) as value from orders",this::columns);
        assertTrue(result.getFirst().complete());
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount"),new SqlProjectionLineage.Origin("orders","id")),result.getFirst().origins());
    }

    @Test void recursiveCtePropagatesPhysicalOriginsToFixedPoint()throws Exception{
        var result=SqlProjectionLineage.parse(
            "with recursive x(a,b) as (select id,amount from orders union all select b,a from x) select a,b from x",this::columns);
        var expected=Set.of(new SqlProjectionLineage.Origin("orders","id"),new SqlProjectionLineage.Origin("orders","amount"));
        assertEquals(expected,result.get(0).origins());
        assertEquals(expected,result.get(1).origins());
        assertTrue(result.get(0).complete());
    }
    @Test void recursiveTermContributesNewPhysicalColumns()throws Exception{
        var result=SqlProjectionLineage.parse(
            "with recursive x(v) as (select id from orders union all select x.v+c.id from x join customers c on 1=1) select v from x",this::columns);
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","id"),new SqlProjectionLineage.Origin("customers","id")),result.getFirst().origins());
    }
    @Test void recursiveAnchorCannotResolveItselfOrGuessWildcardPositions(){
        assertThrows(Exception.class,()->SqlProjectionLineage.parse(
            "with recursive x(v) as (select v from x union all select id from orders) select v from x",this::columns));
        assertThrows(Exception.class,()->SqlProjectionLineage.parse(
            "with recursive x(a,b,c) as (select * from orders union all select a,b,c from x) select a from x",this::columns));
    }

    @Test void scalarTemplatePredicateDoesNotHideValueLineage()throws Exception{
        var result=SqlProjectionLineage.parse("select amount from orders where customer_id = ${city}",this::columns);
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount")),result.getFirst().origins());
    }

    @Test void controlDependenciesRemainSeparateFromOutputValues()throws Exception{
        var result=SqlProjectionLineage.analyze("select sum(o.amount) as total from orders o join customers c on o.customer_id=c.id where o.id>1 group by c.name having sum(o.amount)>0 order by total",this::columns);
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount")),result.projections().getFirst().origins());
        var controls=new HashMap<String,SqlProjectionLineage.Control>();
        result.controls().forEach(control->controls.put(control.kind(),control));
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","customer_id"),new SqlProjectionLineage.Origin("customers","id")),controls.get("JOIN").origins());
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","id")),controls.get("WHERE").origins());
        assertEquals(Set.of(new SqlProjectionLineage.Origin("customers","name")),controls.get("GROUP_BY").origins());
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount")),controls.get("HAVING").origins());
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount")),controls.get("ORDER_BY").origins());
    }
    @Test void unknownControlDoesNotBecomeValueOrigin()throws Exception{
        var result=SqlProjectionLineage.analyze("select amount from orders where unknown_fn(id)=1",this::columns);
        assertTrue(result.projections().getFirst().complete());
        assertFalse(result.controls().getFirst().complete());
    }

    @Test void recursiveMarkerAppliesToLaterCte()throws Exception{
        var result=SqlProjectionLineage.parse("with recursive seed as (select id,amount from orders), x(a,b) as (select id,amount from seed union all select b,a from x) select a,b from x",this::columns);
        var expected=Set.of(new SqlProjectionLineage.Origin("orders","id"),new SqlProjectionLineage.Origin("orders","amount"));
        assertEquals(expected,result.get(0).origins());
        assertEquals(expected,result.get(1).origins());
    }
    @Test void ambiguousPhysicalNameDoesNotResolveToOutputAlias()throws Exception{
        var result=SqlProjectionLineage.analyze("select o.amount as id from orders o join customers c on o.customer_id=c.id order by id",this::columns);
        assertFalse(result.controls().stream().filter(c->c.kind().equals("ORDER_BY")).findFirst().orElseThrow().complete());
    }
    @Test void inSubqueryAndNegationTrackControlSources()throws Exception{
        var result=SqlProjectionLineage.analyze("select amount from orders where not (customer_id in (select id from customers))",this::columns);
        var where=result.controls().stream().filter(c->c.kind().equals("WHERE")).findFirst().orElseThrow();
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","customer_id"),new SqlProjectionLineage.Origin("customers","id")),where.origins());
    }

    @Test void optionalPredicateTracksPotentialControlDependencies()throws Exception{
        var result=SqlProjectionLineage.analyze("select amount from orders where $DE_PARAM{id between $[start] and $[end]}",this::columns);
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","amount")),result.projections().getFirst().origins());
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","id")),result.controls().getFirst().origins());
    }

    @Test void composedDynamicPredicatesTrackBothPhysicalFields()throws Exception{
        var result=SqlProjectionLineage.analyze("select amount from orders where $DE_PARAM{(id=$[id]) AND (customer_id=$[customer])}",this::columns);
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","id"),new SqlProjectionLineage.Origin("orders","customer_id")),result.controls().getFirst().origins());
    }

    @Test void knownPredicateBranchesSurviveAnUnsupportedBranch()throws Exception{
        var result=SqlProjectionLineage.analyze("select amount from orders where (id>1 AND unsupported_fn(customer_id)=2)",this::columns);
        var where=result.controls().stream().filter(c->c.kind().equals("WHERE")).findFirst().orElseThrow();
        assertFalse(where.complete());
        assertEquals(Set.of(new SqlProjectionLineage.Origin("orders","id")),where.origins());
    }
    @Test void optionalLikeDecorationsRemainScalarBindings()throws Exception{
        var result=SqlProjectionLineage.analyze("select id from customers where $DE_PARAM{name like '%$[name]%'}",this::columns);
        assertEquals(Set.of(new SqlProjectionLineage.Origin("customers","name")),result.controls().getFirst().origins());
        assertThrows(IllegalArgumentException.class,()->LineageSqlTemplate.normalize("select id from customers where $DE_PARAM{name like '%$[name]%' OR 1=1}"));
    }
}
