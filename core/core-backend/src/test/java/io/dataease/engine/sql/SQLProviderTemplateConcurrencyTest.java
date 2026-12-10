package io.dataease.engine.sql;

import io.dataease.extensions.datasource.model.SQLMeta;
import io.dataease.extensions.datasource.model.SQLObj;
import io.dataease.extensions.view.dto.ChartViewDTO;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class SQLProviderTemplateConcurrencyTest {
    @Test void sharedCompiledTemplateDoesNotShareRenderAttributes() throws Exception {
        try(var pool=Executors.newFixedThreadPool(8)) {
            var jobs=new ArrayList<Future<String>>();
            for(int i=0;i<64;i++){
                final int n=i;
                jobs.add(pool.submit(()->{
                    var meta=new SQLMeta();
                    meta.setTable(SQLObj.builder().tableName("source_"+n).tableAlias("s").build());
                    meta.setXFields(List.of(SQLObj.builder().fieldName("city").fieldAlias("city").build()));
                    meta.setWhereTrees("org_id = "+n);
                    var view=new ChartViewDTO();view.setType("table-normal");
                    return SQLProvider.createQuerySQL(meta,true,true,view);
                }));
            }
            for(int i=0;i<jobs.size();i++) {
                String sql=jobs.get(i).get(5,TimeUnit.SECONDS);
                assertTrue(sql.contains("source_"+i+" "));
                assertTrue(sql.contains("org_id = "+i));
                assertEquals(1,sql.split("org_id = ",-1).length-1);
            }
        }
    }
}
