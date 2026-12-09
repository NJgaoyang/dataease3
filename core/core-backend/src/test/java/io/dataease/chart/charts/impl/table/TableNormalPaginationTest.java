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
