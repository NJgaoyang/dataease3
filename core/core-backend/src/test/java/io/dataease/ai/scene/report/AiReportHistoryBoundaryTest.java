package io.dataease.ai.scene.report;

import io.dataease.ai.engine.conversation.AiConversationManage;
import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.enterprise.security.DataPolicyRevision;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReportHistoryBoundaryTest extends MessageSourceTestSupport {
    @Test void checkpointAddressIsBoundToTheSessionFamilyAndExactAttempt() {
        var key = "report-" + "a".repeat(32);
        var first = new AiAccess.Identity(1L, 2L, null, null, "family-1");
        String id = AiReportHistoryService.checkpointId(first, key, null);
        assertEquals(id, AiReportHistoryService.checkedId(id));
        assertEquals(id, AiReportHistoryService.checkpointId(first, key, null));
        assertNotEquals(id, AiReportHistoryService.checkpointId(first, key, "a".repeat(32)));
        for (var other : List.of(new AiAccess.Identity(1L, 2L, null, null, "family-2"),
                new AiAccess.Identity(3L, 2L, null, null, "family-1"),
                new AiAccess.Identity(1L, 4L, null, null, "family-1")))
            assertNotEquals(id, AiReportHistoryService.checkpointId(other, key, null));
        assertThrows(AiErrors.Failure.class, () -> AiReportHistoryService.checkpointId(
                new AiAccess.Identity(1L, 2L, 3L, null, "family-1"), key, null));
        assertThrows(AiErrors.Failure.class, () -> AiReportHistoryService.checkpointId(
                new AiAccess.Identity(1L, 2L, null, null, null), key, null));
    }
    @Test void archiveIsOwnerScopedAndFailsClosedOnPolicyChanges() {
        var jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE core_ai_report_history(id VARCHAR(36) PRIMARY KEY, owner_id BIGINT NOT NULL, org_id BIGINT NOT NULL, created_at BIGINT NOT NULL, expires_at BIGINT NOT NULL, payload CLOB NOT NULL)");
        var access=mock(AiAccess.class);var runtime=mock(AiRuntimeManage.class);
        var conversations=mock(AiConversationManage.class);var scene=mock(AiReportCreateScene.class);
        var revisions=mock(DataPolicyRevision.class);
        var owner=new AiAccess.Identity(1L,2L,null,null,"family");
        var outsider=new AiAccess.Identity(3L,2L,null,null,"other");
        var otherOrg=new AiAccess.Identity(1L,4L,null,null,"other-org");
        var version=new DataPolicyRevision.Versions(1,1,1,Map.of(19L,1L));
        when(access.capture()).thenReturn(owner);
        when(revisions.versions(List.of(19L))).thenReturn(version);
        var archive=new AiConversationManage.ReportArchive("19","Sales",version.toString(),
                List.of(new AiConversationManage.ReportArchiveTurn("question","answer",null)));
        when(conversations.reportArchive("session")).thenReturn(archive);
        var service=new AiReportHistoryService(jdbc,access,runtime,conversations,scene,revisions);
        String id=service.save("session");
        assertEquals(id,service.list().getFirst().id());
        assertEquals(archive,service.read(id));
        for(var foreign:List.of(outsider,otherOrg)) {
            when(access.capture()).thenReturn(foreign);
            assertTrue(service.list().isEmpty());
            assertThrows(AiErrors.Failure.class,()->service.read(id));
            service.delete(id);
        }
        when(access.capture()).thenReturn(owner);
        assertEquals(archive,service.read(id));
        when(revisions.versions(List.of(19L))).thenReturn(new DataPolicyRevision.Versions(2,1,2,Map.of(19L,2L)));
        assertEquals("scope_changed",assertThrows(AiErrors.Failure.class,()->service.read(id)).safeCode());
        doThrow(AiErrors.error("forbidden")).when(runtime).verifyUsage(owner);
        service.delete(id);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM core_ai_report_history",Integer.class));
    }
    @Test void multiDatasetArchiveChecksEveryOriginalDatasetAndRevision(){
        var jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE core_ai_report_history(id VARCHAR(36) PRIMARY KEY, owner_id BIGINT NOT NULL, org_id BIGINT NOT NULL, created_at BIGINT NOT NULL, expires_at BIGINT NOT NULL, payload CLOB NOT NULL)");
        var access=mock(AiAccess.class);var runtime=mock(AiRuntimeManage.class);
        var conversations=mock(AiConversationManage.class);var scene=mock(AiReportCreateScene.class);
        var revisions=mock(DataPolicyRevision.class);
        var owner=new AiAccess.Identity(1L,2L,null,null,"family");
        when(access.capture()).thenReturn(owner);
        var ids=List.of(19L,20L);
        var version=new DataPolicyRevision.Versions(1,1,1,Map.of(19L,1L,20L,2L));
        when(revisions.versions(ids)).thenReturn(version);
        var archive=new AiConversationManage.ReportArchive("20","联合",version.toString(),
                List.of(new AiConversationManage.ReportArchiveTurn("question","answer",null)),List.of("19","20"));
        when(conversations.reportArchive("session")).thenReturn(archive);
        var service=new AiReportHistoryService(jdbc,access,runtime,conversations,scene,revisions);
        String id=service.save("session");
        assertEquals(archive,service.read(id));
        doThrow(AiErrors.error("forbidden")).when(scene).requireDataset(19L);
        assertThrows(AiErrors.Failure.class,()->service.read(id));
        assertThrows(AiErrors.Failure.class,()->service.save("session"));
        doNothing().when(scene).requireDataset(19L);
        when(revisions.versions(ids)).thenReturn(new DataPolicyRevision.Versions(2,1,2,Map.of(19L,2L,20L,2L)));
        assertEquals("scope_changed",assertThrows(AiErrors.Failure.class,()->service.read(id)).safeCode());
        service.delete(id);
    }
}
