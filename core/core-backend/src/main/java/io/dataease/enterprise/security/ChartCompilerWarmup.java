package io.dataease.enterprise.security;

import io.dataease.engine.sql.SQLProvider;
import io.dataease.extensions.datasource.model.SQLMeta;
import io.dataease.extensions.datasource.model.SQLObj;
import io.dataease.extensions.view.dto.ChartViewDTO;
import org.apache.calcite.sql.parser.SqlParser;
import org.apache.calcite.config.Lex;
import org.apache.calcite.sql.dialect.MysqlSqlDialect;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.util.List;

/** Synchronous, bounded CPU-only warmup; never executes a datasource statement. */
@Component
@org.springframework.core.annotation.Order(24)
public class ChartCompilerWarmup implements ApplicationRunner {
    @Value("${dataease.query.compiler.warmup:true}") private boolean enabled;
    @Value("${dataease.query.compiler.version-cache:false}") private boolean shared;
    @Override public void run(ApplicationArguments args){
        ChartBatchContext.configureShared(shared);
        if(!enabled)return;
        long started=System.nanoTime();
        try{
            for(int i=0;i<8;i++){
                var meta=new SQLMeta();
                meta.setTable(SQLObj.builder().tableName("warmup_sales").tableAlias("s").build());
                meta.setXFields(List.of(SQLObj.builder().fieldName("city").fieldAlias("city").build()));
                meta.setYFields(List.of(SQLObj.builder().fieldName("SUM(amount)").fieldAlias("total").build()));
                meta.setWhereTrees("org_id=1");
                meta.setYWheres(List.of("total>=20"));
                var view=new ChartViewDTO();view.setType("table-normal");
                for(String sql:List.of(SQLProvider.createQuerySQL(meta,true,true,view)+" LIMIT 20",
                        SQLProvider.createQuerySQL(meta,true,true,view,true)+" LIMIT 20",
                        "SELECT COUNT(*) FROM ("+SQLProvider.createQuerySQLNoSort(meta,true,view)+") c"))
                    SqlParser.create(sql,SqlParser.Config.DEFAULT.withLex(Lex.JAVA)).parseStmt()
                            .toSqlString(MysqlSqlDialect.DEFAULT);
            }
            io.dataease.utils.LogUtil.info("Chart compiler CPU warmup ms="+(System.nanoTime()-started)/1_000_000);
        }catch(Exception failure){io.dataease.utils.LogUtil.warn("Chart compiler warmup unavailable");}
    }
}
