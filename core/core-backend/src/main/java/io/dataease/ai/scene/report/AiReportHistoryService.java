package io.dataease.ai.scene.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.ai.engine.conversation.AiConversationManage;
import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.enterprise.security.DataPolicyRevision;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class AiReportHistoryService {
    private static final ObjectMapper JSON=new ObjectMapper();
    static final long RETENTION=30L*24*60*60*1000;
    static final int MAX_RECORDS=50;
    public record Summary(String id,long createdAt,long expiresAt) {}
    private final JdbcTemplate jdbc;
    private final AiAccess access;
    private final AiRuntimeManage runtime;
    private final AiConversationManage conversations;
    private final AiReportCreateScene scene;
    private final DataPolicyRevision revisions;

    public AiReportHistoryService(JdbcTemplate jdbc,AiAccess access,AiRuntimeManage runtime,AiConversationManage conversations,
                                  AiReportCreateScene scene,DataPolicyRevision revisions) {
        this.jdbc=jdbc;this.access=access;this.runtime=runtime;this.conversations=conversations;this.scene=scene;this.revisions=revisions;
    }
    private AiAccess.Identity owner() {
        var owner=access.capture();
        runtime.verifyUsage(owner);
        scene.requireUsage();
        return owner;
    }
    @Transactional
    public String save(String sessionId) {
        return save(sessionId, false);
    }
    @Transactional
    public String save(String sessionId, boolean includePlan) {
        var owner=owner();
        var archive=includePlan ? conversations.reportArchive(sessionId, true) : conversations.reportArchive(sessionId);
        requireCurrent(archive);
        long now=System.currentTimeMillis();
        String id=UUID.randomUUID().toString();
        String payload;
        try { payload=JSON.writeValueAsString(archive); }
        catch(java.io.IOException malformed){throw AiErrors.error("response_invalid");}
        if(payload.length()>300000)throw AiErrors.error("output_limit");
        jdbc.update("DELETE FROM core_ai_report_history WHERE expires_at<=?",now);
        jdbc.update("INSERT INTO core_ai_report_history(id,owner_id,org_id,created_at,expires_at,payload) VALUES(?,?,?,?,?,?)",
                id,owner.actor(),owner.organization(),now,now+RETENTION,payload);
        var excess=jdbc.query("SELECT id FROM core_ai_report_history WHERE owner_id=? AND org_id=? ORDER BY created_at DESC,id DESC",
                (rs,n)->rs.getString(1),owner.actor(),owner.organization());
        for(int i=MAX_RECORDS;i<excess.size();i++) remove(excess.get(i),owner);
        return id;
    }
    public List<Summary> list() {
        var owner=owner();
        // List only neutral record IDs and timestamps. Names/questions require dataset reauthorization.
        return jdbc.query("SELECT id,created_at,expires_at FROM core_ai_report_history WHERE owner_id=? AND org_id=? AND expires_at>? ORDER BY created_at DESC,id DESC LIMIT 50",
                (rs,n)->new Summary(rs.getString(1),rs.getLong(2),rs.getLong(3)),owner.actor(),owner.organization(),System.currentTimeMillis());
    }
    public AiConversationManage.ReportArchive read(String id) {
        var owner=owner();
        var found=jdbc.query("SELECT payload FROM core_ai_report_history WHERE id=? AND owner_id=? AND org_id=? AND expires_at>?",
                (rs,n)->rs.getString(1),checkedId(id),owner.actor(),owner.organization(),System.currentTimeMillis());
        if(found.size()!=1)throw AiErrors.error("forbidden");
        try {
            var archive=JSON.readValue(found.getFirst(),AiConversationManage.ReportArchive.class);
            if (archive.checkpoint()!=null && owner.proxy()!=null) throw AiErrors.error("forbidden");
            requireCurrent(archive);
            if (!owner.equals(owner())) throw AiErrors.error("scope_changed");
            return archive;
        } catch(java.io.IOException malformed){throw AiErrors.error("response_invalid");}
    }
    public io.dataease.api.ai.conversation.AiConversationDtos.Session resume(String id,String editorId) {
        var archive = read(id);
        return conversations.resumeReport(archive,editorId);
    }
    @Transactional
    public void delete(String id) {
        // Deletion is available to the authenticated owner even when AI usage has been revoked.
        remove(checkedId(id),access.capture());
    }
    private void remove(String id,AiAccess.Identity owner) {
        jdbc.update("DELETE FROM core_ai_report_history WHERE id=? AND owner_id=? AND org_id=?",id,owner.actor(),owner.organization());
    }
    private void requireCurrent(AiConversationManage.ReportArchive archive) {
        Long primary=AiReportDraftService.parseId(archive.datasetId(),false);
        var ids=archive.datasetIds()==null?List.of(primary):archive.datasetIds().stream()
                .map(id->AiReportDraftService.parseId(id,false)).sorted().toList();
        if(ids.isEmpty()||ids.size()>4||!ids.contains(primary)||new HashSet<>(ids).size()!=ids.size())
            throw AiErrors.error("scope_changed");
        ids.forEach(scene::requireDataset);
        if(!revisions.versions(ids).toString().equals(archive.revision()))throw AiErrors.error("scope_changed");
    }
    static String checkedId(String id) {
        try {
            if(id==null||!UUID.fromString(id).toString().equals(id))throw new IllegalArgumentException();
            return id;
        }catch(IllegalArgumentException invalid){throw AiErrors.error("invalid");}
    }
}
