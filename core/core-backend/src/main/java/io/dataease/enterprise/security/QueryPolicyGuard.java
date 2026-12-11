package io.dataease.enterprise.security;

import io.dataease.constant.AuthConstant;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.permission.model.LinkIdentity;
import io.dataease.permission.template.LinkTokenVerifier;
import io.dataease.permission.util.V3UserUtil;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Objects;

/** Rejects results computed against an obsolete committed permission generation or session. */
@Service
public class QueryPolicyGuard {
    private final DataPolicyRevision revision;
    private final EnterpriseJwtService jwt;
    private final EnterpriseAccessService access;
    private final LinkTokenVerifier links;
    @jakarta.annotation.Resource
    private QueryIdentityReader queryIdentityReader;

    public QueryPolicyGuard(DataPolicyRevision revision,EnterpriseJwtService jwt,EnterpriseAccessService access,
                            @Qualifier("linkTokenValidationManage") LinkTokenVerifier links){
        this.revision=revision;this.jwt=jwt;this.access=access;this.links=links;
    }

    public record Snapshot(long revision,EnterpriseIdentityContext.Identity identity,LinkIdentity link,
                           long securityRevision,boolean permissionsOnly,long metadataRevision,long deletionRevision){
        public Snapshot(long revision,EnterpriseIdentityContext.Identity identity,LinkIdentity link,
                        long securityRevision,boolean permissionsOnly,long metadataRevision){
            this(revision,identity,link,securityRevision,permissionsOnly,metadataRevision,0);
        }
        public Snapshot(long revision,EnterpriseIdentityContext.Identity identity,LinkIdentity link,
                        long securityRevision,boolean permissionsOnly){
            this(revision,identity,link,securityRevision,permissionsOnly,revision,0);
        }
        public Snapshot(long revision,EnterpriseIdentityContext.Identity identity,LinkIdentity link){
            this(revision,identity,link,revision,false,revision);
        }
    }

    @org.springframework.transaction.annotation.Transactional(readOnly=true,propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Snapshot capture(){
        var batch = ChartBatchContext.current();
        if (batch != null) {
            requireCurrent(batch.snapshot());
            return batch.snapshot();
        }
        return capture(false);
    }

    /** Menu and heartbeat responses depend on authorization, not draft content. */
    @org.springframework.transaction.annotation.Transactional(readOnly=true,propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Snapshot capturePermissions(){
        return capture(true);
    }

    private Snapshot capture(boolean permissionsOnly){
        var link=V3UserUtil.getLink();
        if (V3UserUtil.getProxy().isProxy() || (link != null && EnterpriseIdentityContext.get() != null)) throw denied();
        var identity=link==null?EnterpriseIdentityContext.requireVerifiedActor():null;
        long global = permissionsOnly ? 0 : revision.current();
        long security = revision.securityCurrent();
        long metadata = permissionsOnly ? 0 : revision.sharedMetadataCurrent();
        long deletion=revision.deletionCurrent();
        var snapshot=new Snapshot(permissionsOnly ? security : global,identity,link,security,permissionsOnly,metadata,deletion);
        requireCurrent(snapshot);
        return snapshot;
    }

    // Fresh persistence context: do not reuse session/user entities read before the SQL ran.
    @org.springframework.transaction.annotation.Transactional(readOnly=true,propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void requireCurrent(Snapshot snapshot){
        verifyCurrent(snapshot,java.util.List.of(),false);
    }

    private DataPolicyRevision.Versions verifyCurrent(Snapshot snapshot,java.util.Collection<Long> datasetIds,boolean stream){
        if(snapshot==null||!matchesCurrent(snapshot))throw stale();
        if (V3UserUtil.getProxy().isProxy()) throw denied();
        if (snapshot.link() == null && !Objects.equals(snapshot.identity(), EnterpriseIdentityContext.requireVerifiedActor())) throw denied();
        if (snapshot.link() != null && EnterpriseIdentityContext.get() != null) throw denied();
        var batch = ChartBatchContext.current();
        var attributes=RequestContextHolder.getRequestAttributes();
        var servlet = attributes instanceof ServletRequestAttributes http ? http : null;
        if (batch == null && servlet == null) throw denied();
        if (batch != null && (snapshot != batch.snapshot() || snapshot.link() != null)) throw denied();
        var request = servlet == null ? null : servlet.getRequest();
        try{
            if(snapshot.link()!=null){
                if(!Objects.equals(snapshot.link(),links.verify(request.getHeader(AuthConstant.LINK_TOKEN_KEY))))throw denied();
                var creator=access.requireUser(snapshot.link().creator());
                if(!creator.isEnabled()||creator.isLocked())throw denied();
            }else{
                var token = batch == null ? request.getHeader(AuthConstant.TOKEN_KEY) : batch.token();
                if(token==null||token.isBlank())throw denied();
                var current=queryIdentityReader==null?access.identity(jwt.verify(token)):queryIdentityReader.verify(token);
                if(!Objects.equals(snapshot.identity(),current))throw denied();
            }
        }catch(com.auth0.jwt.exceptions.JWTVerificationException|SecurityException|IllegalArgumentException e){throw denied();}
        boolean scoped=batch==null && datasetIds!=null && (stream || !datasetIds.isEmpty())
                && datasetIds.size()<=256 && snapshot.link()==null && !snapshot.permissionsOnly();
        DataPolicyRevision.Versions versions=scoped?revision.versions(datasetIds):null;
        if(scoped) {
            if(versions.global()!=snapshot.revision() || versions.security()!=snapshot.securityRevision())throw stale();
        } else if(!matchesCurrent(snapshot))throw stale();
        if(!Objects.equals(snapshot.link(),V3UserUtil.getLink())
                ||!Objects.equals(snapshot.identity(),EnterpriseIdentityContext.get()))throw denied();
        var response=servlet == null ? null : servlet.getResponse();
        if(response!=null) {
            response.setHeader("X-DE-Data-Policy-Revision",Long.toString(snapshot.securityRevision()));
            response.setHeader("X-DE-Data-Policy-Deletion-Revision",Long.toString(snapshot.deletionRevision()));
            if(versions!=null && !versions.datasets().isEmpty()) {
                String scopes=versions.datasets().entrySet().stream()
                        .map(entry->entry.getKey()+":"+entry.getValue())
                        .collect(java.util.stream.Collectors.joining(","));
                response.setHeader("X-DE-Data-Policy-Scope",versions.broad()+";"+scopes);
            }
        }
        return versions;
    }

    /** A scoped response is published only after the same global generation is rechecked.
     * The global guard remains authoritative for SQL and exports. */
    @org.springframework.transaction.annotation.Transactional(readOnly=true,propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void requireCurrent(Snapshot snapshot, Long datasetId){
        requireCurrentScoped(snapshot,datasetId==null||datasetId<=0?java.util.List.of():java.util.List.of(datasetId));
    }

    @org.springframework.transaction.annotation.Transactional(readOnly=true,propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void requireCurrentScoped(Snapshot snapshot, java.util.Collection<Long> datasetIds){
        verifyCurrent(snapshot,datasetIds,false);
    }

    @org.springframework.transaction.annotation.Transactional(readOnly=true,propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public DataPolicyRevision.Versions requireStreamCurrent(Snapshot snapshot,java.util.Collection<Long> datasetIds){
        if(snapshot==null||snapshot.link()!=null||snapshot.permissionsOnly()||datasetIds==null||datasetIds.size()>256)
            throw denied();
        var versions=verifyCurrent(snapshot,datasetIds,true);
        if(versions==null)throw denied();
        return versions;
    }

    public DataPolicyRevision.Versions versions(Snapshot snapshot, java.util.Collection<Long> datasets){
        var versions=revision.versions(datasets);
        if((!snapshot.permissionsOnly() && versions.global()!=snapshot.revision()) || versions.security()!=snapshot.securityRevision())throw stale();
        return versions;
    }

    public DataPolicyRevision.CacheVersions cacheVersions(Snapshot snapshot, Long canvasId){
        if(snapshot==null||snapshot.permissionsOnly()||snapshot.link()!=null||canvasId==null||canvasId<=0)return null;
        var versions=revision.cacheVersions(canvasId);
        return versions!=null && versions.global()==snapshot.revision()
                && versions.shared()==snapshot.metadataRevision()?versions:null;
    }

    private boolean matchesCurrent(Snapshot snapshot){
        // All security writes also advance the global generation in the same transaction.
        // For normal data queries this is sufficient; menu/heartbeat use the narrower one.
        return snapshot.permissionsOnly() ? snapshot.securityRevision()==revision.securityCurrent()
                && snapshot.deletionRevision()==revision.deletionCurrent()
                : snapshot.revision()==revision.current();
    }

    private static DEException stale(){return DEException.of(ErrorCategory.CONFLICT,"i18n_error_version_conflict");}
    private static DEException denied(){return DEException.of(ErrorCategory.UNAUTHENTICATED,"i18n_user_not_logged_in");}
}
