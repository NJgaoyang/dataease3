package io.dataease.enterprise.security;

import io.dataease.permission.util.V3UserUtil;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/** Best-effort JDBC cancellation for explicit authenticated HTTP query requests.
 * Never looks up statements by a caller-supplied ID alone, or reuses a statement
 * after it has been returned to the pool.
 */
public final class JdbcQueryCancellation {
    private JdbcQueryCancellation() {}
    private static final ConcurrentHashMap<Key,Entry> ACTIVE=new ConcurrentHashMap<>();
    private static final Semaphore CAPACITY=new Semaphore(2048);
    private record Key(Long user, Long org, String session, String request) {}
    private static Key key(String id){
        var actor=EnterpriseIdentityContext.get();
        if(actor==null||actor.sessionId()==null||!actor.mfaVerified()||V3UserUtil.getLink()!=null
                ||V3UserUtil.getProxy().isProxy()||id==null||!id.matches("[0-9a-f]{32}"))return null;
        return new Key(actor.userId(),actor.organizationId(),actor.sessionId(),id);
    }

    public static Registration track(Statement statement) throws SQLException {
        var attrs=RequestContextHolder.getRequestAttributes();
        if(!(attrs instanceof ServletRequestAttributes http))return ()->{};
        Key key=key(http.getRequest().getHeader("X-DE-Request-ID"));
        if(key==null)return ()->{};
        if(!CAPACITY.tryAcquire())throw new SQLException("Too many active queries");
        Entry entry=new Entry(statement);
        if(ACTIVE.putIfAbsent(key,entry)!=null){
            CAPACITY.release();
            throw new SQLException("Duplicate active query request");
        }
        return ()->{
            synchronized(entry){
                if(entry.closed)return;
                entry.closed=true;
                ACTIVE.remove(key,entry);
                CAPACITY.release();
            }
        };
    }

    public static void cancel(String id) throws SQLException {
        Key key=key(id);
        if(key==null)return;
        Entry entry=ACTIVE.get(key);
        if(entry==null)return;
        synchronized(entry){
            if(!entry.closed)entry.statement.cancel();
        }
    }

    private static final class Entry {
        final Statement statement;
        boolean closed;
        Entry(Statement statement){this.statement=statement;}
    }

    @FunctionalInterface
    public interface Registration extends AutoCloseable {
        @Override void close();
    }
}
