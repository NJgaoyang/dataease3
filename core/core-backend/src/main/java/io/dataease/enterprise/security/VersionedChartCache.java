package io.dataease.enterprise.security;

import io.dataease.enterprise.service.PerformanceMonitor;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.function.Supplier;

/** Small, short-lived immutable snapshots. No authorization decision or result
 * rows; no loader runs while the shared cache lock is held. */
final class VersionedChartCache {
    private record Key(EnterpriseIdentityContext.Identity actor,long revision,String kind,Object id) {}
    private record Value(Object data,long expires,int weight) {}
    private final LinkedHashMap<Key,Value> entries=new LinkedHashMap<>(16,0.75f,true);
    private static final int MAX_WEIGHT=4*1024*1024, MAX_ENTRIES=128;
    private int weight;
    synchronized void clear(){entries.clear();weight=0;}
    @SuppressWarnings("unchecked")
    <T> T read(QueryPolicyGuard.Snapshot scope,String kind,Object id,Supplier<T> load,
               java.util.function.ToIntFunction<T> measure) {
        if(scope==null||scope.link()!=null||scope.permissionsOnly()||scope.identity()==null
                ||scope.identity().sessionId()==null||!Objects.equals(scope.identity(),EnterpriseIdentityContext.verifiedActor())
                ||org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            return load.get();
        var key=new Key(scope.identity(),scope.revision(),kind,id);
        synchronized(this){
            var cached=entries.get(key);
            if(cached!=null){
                if(cached.expires()>System.nanoTime()){
                    PerformanceMonitor.counter("versionCacheHit",1);
                    return (T)cached.data();
                }
                entries.remove(key);weight-=cached.weight();
            }
        }
        T result=load.get();
        if(result==null)return null;
        int bytes=measure.applyAsInt(result);
        if(bytes<=0||bytes>256*1024)return result;
        synchronized(this){
            var previous=entries.put(key,new Value(result,System.nanoTime()+30_000_000_000L,bytes));
            if(previous!=null)weight-=previous.weight();
            weight+=bytes;
            while(weight>MAX_WEIGHT||entries.size()>MAX_ENTRIES){
                var it=entries.values().iterator();weight-=it.next().weight();it.remove();
            }
        }
        return result;
    }
}
