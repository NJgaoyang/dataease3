package io.dataease.ai.scene.report;

import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import org.springframework.stereotype.Component;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bound foreground report queries independently from model execution slots.
 * Never expire an active permit while JDBC is still running. */
@Component
public class AiReportQueryAdmission {
    private record Key(Long actor,Long organization){}
    private final Set<Key> active=new HashSet<>();
    private static final int MAX_ACTIVE=4;
    public interface Permit extends AutoCloseable {
        @Override void close();
    }
    public synchronized Permit acquire(AiAccess.Identity owner){
        if(owner==null||owner.actor()==null||owner.organization()==null)throw AiErrors.error("forbidden");
        var key=new Key(owner.actor(),owner.organization());
        if(active.size()>=MAX_ACTIVE||!active.add(key))throw AiErrors.error("concurrency");
        var closed=new AtomicBoolean();
        return ()->{if(closed.compareAndSet(false,true))synchronized(this){active.remove(key);}};
    }
}
