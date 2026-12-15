package io.dataease.enterprise.security;

import io.dataease.enterprise.service.PerformanceMonitor;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.function.Supplier;

/** Small, short-lived immutable snapshots. No authorization decision or result
 * rows; no loader runs while the shared cache lock is held. */
final class VersionedChartCache {
    private record Key(EnterpriseIdentityContext.Identity actor,long revision,long securityRevision,String kind,Object id) {}
    private record Value(Object data,long expires,int weight) {}
    private final LinkedHashMap<Key,Value> entries=new LinkedHashMap<>(16,0.75f,true);
    private static final int MAX_WEIGHT=4*1024*1024, MAX_ENTRIES=128;
    private int weight;
    private long generation;
    synchronized void clear(){entries.clear();weight=0;generation++;}
    private void purgeExpired(long now){
        var it=entries.values().iterator();
        while(it.hasNext()){
            var value=it.next();
            if(now-value.expires()>=0){weight-=value.weight();it.remove();}
        }
    }
    static int stringWeight(long overhead,String... values){
        long bytes=overhead;
        for(String value:values)if(value!=null)bytes+=40L+2L*value.length();
        return (int)Math.min(Integer.MAX_VALUE,bytes);
    }
    @SuppressWarnings("unchecked")
    <T> T read(QueryPolicyGuard.Snapshot scope,String kind,Object id,Supplier<T> load,
               java.util.function.ToIntFunction<T> measure) {
        if(scope==null||scope.link()!=null||scope.permissionsOnly()||scope.identity()==null
                ||scope.identity().sessionId()==null||!Objects.equals(scope.identity(),EnterpriseIdentityContext.verifiedActor())
                ||org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            return load.get();
        // Dataset definitions and raw checked fields never depend on the
        // published chart snapshot. Other cache types retain the global guard.
        long version=("dataset".equals(kind)||"checkedFields".equals(kind))
                ?scope.metadataRevision():scope.revision();
        var key=new Key(scope.identity(),version,scope.securityRevision(),kind,id);
        long loadGeneration;
        synchronized(this){
            purgeExpired(System.nanoTime());
            loadGeneration=generation;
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
            // A loader begun before an administrative clear must not repopulate it.
            if(loadGeneration!=generation)return result;
            purgeExpired(System.nanoTime());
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
