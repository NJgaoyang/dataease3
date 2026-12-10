package io.dataease.chart.charts.impl.table;

import io.dataease.engine.sql.SQLProvider;
import io.dataease.extensions.datasource.model.SQLMeta;
import io.dataease.extensions.datasource.model.SQLObj;
import io.dataease.extensions.view.dto.ChartViewDTO;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class TableNormalPaginationTest {
    @Test void groupedAndFilteredPageProbeMatchesExactCount() {
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:table_page_"+java.util.UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE sales(city VARCHAR(30), amount INT, org_id INT)");
        jdbc.update("INSERT INTO sales VALUES ('A',10,1),('A',20,1),('B',20,1),('C',5,1),('D',999,2)");
        var meta=new SQLMeta();
        meta.setTable(SQLObj.builder().tableName("sales").tableAlias("s").build());
        meta.setXFields(List.of(SQLObj.builder().fieldName("city").fieldAlias("city").build()));
        meta.setYFields(List.of(SQLObj.builder().fieldName("SUM(amount)").fieldAlias("total").build()));
        meta.setWhereTrees("org_id=1");
        meta.setYWheres(List.of("total>=20"));
        var view=new ChartViewDTO();view.setType("table-normal");
        var sql=SQLProvider.createQuerySQL(meta,true,true,view);
        var countSql="SELECT COUNT(*) FROM ("+SQLProvider.createQuerySQLNoSort(meta,true,view)+") c";
        long total=jdbc.queryForObject(countSql,Long.class);
        assertEquals(2L,total);
        for(long pageSize: new long[]{1L,2L,3L}) {
            long requested=TableNormalHandler.firstPageFetchSize(pageSize,null);
            var data=jdbc.queryForList(sql+" LIMIT "+requested+" OFFSET 0");
            Long inferred=TableNormalHandler.exactFirstPageTotal(pageSize,data.size(),null);
            if(pageSize<total)assertNull(inferred);
            else assertEquals(total,inferred);
            var expected=jdbc.queryForList(sql+" LIMIT "+pageSize+" OFFSET 0");
            assertEquals(expected,data.subList(0,Math.min(data.size(),(int)pageSize)));
        }
        meta.setYWheres(List.of("total>1000"));
        assertEquals(0, jdbc.queryForList(SQLProvider.createQuerySQL(meta,true,true,view)+" LIMIT 3 OFFSET 0").size());
        assertEquals(0L,TableNormalHandler.exactFirstPageTotal(2,0,null));
    }

    @Test void mergedWindowPreservesOrderFiltersAndStripsInternalColumn() {
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:table_window_"+java.util.UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE sales(city VARCHAR(30), amount INT, org_id INT)");
        jdbc.update("INSERT INTO sales VALUES ('A',10,1),('A',20,1),('B',20,1),('C',5,1),('D',999,2)");
        var meta=new SQLMeta();
        meta.setTable(SQLObj.builder().tableName("sales").tableAlias("s").build());
        meta.setXFields(List.of(SQLObj.builder().fieldName("city").fieldAlias("city").build()));
        meta.setYFields(List.of(SQLObj.builder().fieldName("SUM(amount)").fieldAlias("total").build()));
        meta.setWhereTrees("org_id=1");
        meta.setYWheres(List.of("total>=20"));
        var view=new ChartViewDTO();view.setType("table-normal");
        var source=new io.dataease.extensions.datasource.dto.DatasourceSchemaDTO();
        source.setType("StarRocks");
        var provider=new io.dataease.datasource.provider.CalciteProvider();
        var sources=java.util.Map.of(1L,source);
        for(int size:new int[]{1,2,20}) {
            var normal=SQLProvider.createQuerySQL(meta,true,true,view)+" LIMIT "+size+" OFFSET 0";
            var merged=SQLProvider.createQuerySQL(meta,true,true,view,true)+" LIMIT "+size+" OFFSET 0";
            var converted=provider.transSqlDialect(merged,sources,true);
            assertTrue(converted.toUpperCase(java.util.Locale.ROOT).contains("OVER"));
            var expected=jdbc.query(normal,(rs,i)->new String[]{rs.getString(1),rs.getString(2)});
            var raw=jdbc.query(merged,(rs,i)->new String[]{rs.getString(1),rs.getString(2),rs.getString(3)});
            var result=TableNormalHandler.extractWindowCount(raw);
            assertEquals(2,result.total());
            assertEquals(expected.size(),result.rows().size());
            for(int i=0;i<expected.size();i++)assertArrayEquals(expected.get(i),result.rows().get(i));
        }
        meta.setYWheres(List.of("total>1000"));
        var raw=jdbc.query(SQLProvider.createQuerySQL(meta,true,true,view,true)+" LIMIT 20 OFFSET 0",
                (rs,i)->new String[]{rs.getString(1),rs.getString(2),rs.getString(3)});
        assertEquals(0,TableNormalHandler.extractWindowCount(raw).total());
        assertThrows(IllegalStateException.class,()->TableNormalHandler.extractWindowCount(
                List.of(new String[]{"a","3"},new String[]{"b","4"})));
    }

    @Test void deferredCountOnlyRunsExactlyOneAuthorizedCountAndNoDataQuery() {
        var handler=new TableNormalHandler();
        org.springframework.test.util.ReflectionTestUtils.setField(handler,"asyncCountEnabled",true);
        var source=new io.dataease.extensions.datasource.dto.DatasourceSchemaDTO();source.setType("StarRocks");
        var provider=org.mockito.Mockito.mock(io.dataease.extensions.datasource.provider.Provider.class);
        var ds=java.util.Map.of(1L,source);
        org.mockito.Mockito.when(provider.rebuildSQL(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq(false),org.mockito.ArgumentMatchers.eq(ds)))
                .thenAnswer(invocation->invocation.getArgument(0));
        org.mockito.Mockito.when(provider.fetchResultField(org.mockito.ArgumentMatchers.any()))
                .thenReturn(java.util.Map.of("data",List.<String[]>of(new String[]{"42"})));
        var view=new ChartViewDTO();view.setType("table-normal");view.setPaginationCountMode("only");
        var ext=new io.dataease.extensions.view.dto.ChartExtRequest();ext.setGoPage(1L);ext.setPageSize(20L);view.setChartExtRequest(ext);
        var dataset=new io.dataease.api.dataset.union.DatasetGroupInfoDTO();dataset.setIsCross(false);
        var context=new java.util.HashMap<String,Object>();
        context.put("dataset",dataset);context.put("allFields",List.of());context.put("tablePageMode","page");
        var axes=new io.dataease.extensions.view.dto.AxisFormatResult(java.util.Map.of(
                io.dataease.extensions.view.dto.ChartAxis.xAxis,List.of(),io.dataease.extensions.view.dto.ChartAxis.yAxis,List.of()),context);
        var filters=new io.dataease.extensions.view.dto.CustomFilterResult(List.of(),context);
        var meta=new SQLMeta();meta.setTable(SQLObj.builder().tableName("sales").tableAlias("s").build());
        io.dataease.enterprise.security.EnterpriseIdentityContext.set(
                new io.dataease.enterprise.security.EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true));
        try{
            var result=handler.calcChartResult(view,axes,filters,java.util.Map.of("dsMap",ds),meta,provider);
            assertEquals(42L,view.getTotalItems());
            assertEquals(3L,view.getTotalPage());
            assertEquals(Boolean.FALSE,view.getPaginationCountPending());
            assertEquals(Boolean.TRUE,result.getContext().get("countOnly"));
            var request=org.mockito.ArgumentCaptor.forClass(io.dataease.extensions.datasource.dto.DatasourceRequest.class);
            org.mockito.Mockito.verify(provider,org.mockito.Mockito.times(1)).fetchResultField(request.capture());
            assertTrue(request.getValue().getQuery().startsWith("SELECT COUNT(*) FROM ("));
        }finally{io.dataease.enterprise.security.EnterpriseIdentityContext.clear();}
    }

    @Test void fullPageLookaheadAndCustomCapNeverGuessTotals() {
        assertEquals(11L,TableNormalHandler.firstPageFetchSize(10,null));
        assertEquals(10L,TableNormalHandler.firstPageFetchSize(10,10L));
        assertEquals(11L,TableNormalHandler.firstPageFetchSize(10,100L));
        assertEquals(10L,TableNormalHandler.exactFirstPageTotal(10,10,null));
        assertNull(TableNormalHandler.exactFirstPageTotal(10,11,null));
        assertEquals(10L,TableNormalHandler.exactFirstPageTotal(10,10,10L));
        assertNull(TableNormalHandler.exactFirstPageTotal(0,0,null));
    }
}
