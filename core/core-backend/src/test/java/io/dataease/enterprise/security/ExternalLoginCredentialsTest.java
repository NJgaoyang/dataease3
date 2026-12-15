package io.dataease.enterprise.security;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.exception.DEException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ExternalLoginCredentialsTest extends MessageSourceTestSupport {
    @Test void simpleSignatureReplayIsPersistentCaseInsensitiveAndAtomic() throws Exception {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
        var jdbc=new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE core_external_login_credential(id VARCHAR(66) PRIMARY KEY,expires_at BIGINT NOT NULL)");
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        var first=new ExternalLoginCredentials(jdbc);
        var restarted=new ExternalLoginCredentials(jdbc);
        String sign="ab".repeat(32);
        long deadline=System.currentTimeMillis()+120_001;
        try(var pool=Executors.newFixedThreadPool(2)){
            var latch=new CountDownLatch(1);
            Callable<Boolean> lower=()->{
                latch.await();
                try{tx.executeWithoutResult(s->first.reserveSignature(sign,deadline));return true;}
                catch(DEException rejected){return false;}
            };
            Callable<Boolean> upper=()->{
                latch.await();
                try{tx.executeWithoutResult(s->restarted.reserveSignature(sign.toUpperCase(java.util.Locale.ROOT),deadline));return true;}
                catch(DEException rejected){return false;}
            };
            var a=pool.submit(lower);var b=pool.submit(upper);latch.countDown();
            assertNotEquals(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS));
        }
        assertThrows(DEException.class,()->tx.executeWithoutResult(s->restarted.reserveSignature(sign,deadline)));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM core_external_login_credential",Integer.class));
        assertEquals(deadline,jdbc.queryForObject("SELECT expires_at FROM core_external_login_credential",Long.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM core_external_login_credential WHERE id=?",Integer.class,sign));
        tx.executeWithoutResult(s->restarted.cleanup());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM core_external_login_credential",Integer.class));
    }

    @Test void persistentReplayAndConcurrentTicketConsumption() throws Exception {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
        var jdbc=new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE core_external_login_credential(id VARCHAR(66) PRIMARY KEY,user_id BIGINT,org_id BIGINT,account VARCHAR(128),redirect_path VARCHAR(2048),expires_at BIGINT NOT NULL)");
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        var first=new ExternalLoginCredentials(jdbc);
        long now=System.currentTimeMillis();
        tx.executeWithoutResult(s->first.reserve("app","nonce",now+300000));
        var restarted=new ExternalLoginCredentials(jdbc);
        assertThrows(DEException.class,()->tx.executeWithoutResult(s->restarted.reserve("app","nonce",now+300000)));
        String ticket=tx.execute(s->first.create(7L,10L,"13800138001","/preview",now+60000));
        assertNotNull(ticket);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM core_external_login_credential WHERE id=?",Integer.class,ticket));
        try(var pool=Executors.newFixedThreadPool(2)){
            var latch=new CountDownLatch(1);
            Callable<Boolean> exchange=()->{
                latch.await();
                try {
                    var result=tx.execute(s->restarted.consume(ticket,now));
                    return result!=null&&result.userId()==7L;
                }catch(DEException rejected){return false;}
            };
            var a=pool.submit(exchange);var b=pool.submit(exchange);latch.countDown();
            assertNotEquals(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS));
        }
        assertThrows(DEException.class,()->tx.execute(s->restarted.consume(ticket,now)));
        String expired=tx.execute(s->first.create(7L,10L,"13800138001","/preview",now-1));
        assertThrows(DEException.class,()->tx.execute(s->restarted.consume(expired,now)));
        tx.executeWithoutResult(s->restarted.cleanup());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM core_external_login_credential",Integer.class));
    }
}
