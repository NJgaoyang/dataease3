package io.dataease.ai.scene.report;

import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.scene.report.AiReportDetailJoinService.Request;
import io.dataease.ai.scene.report.AiReportDetailJoinService.Side;
import io.dataease.ai.scene.report.AiReportJoinPlanService.Plan;
import io.dataease.ai.scene.report.AiReportJoinPlanService.Save;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiReportPlan.Filter;
import io.dataease.api.dataset.DatasetTreeApi;
import io.dataease.dataset.manage.DatasetQueryManage;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReportJoinPlanServiceTest extends MessageSourceTestSupport {
    @Test void plansHaveAnOwnerAndNoResultPayloadAndRequireFreshGrants() throws Exception {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE core_ai_join_plan(id VARCHAR(36) PRIMARY KEY, owner_id BIGINT NOT NULL, "
                + "org_id BIGINT NOT NULL, created_at BIGINT NOT NULL, plan_name VARCHAR(80), payload CLOB NOT NULL)");
        var access = mock(AiAccess.class);
        var runtime = mock(AiRuntimeManage.class);
        var fields = mock(DatasetTableFieldManage.class);
        var tree = mock(DatasetTreeApi.class);
        var reports = mock(AiReportCreateScene.class);
        var service = new AiReportJoinPlanService(access, runtime, reports, fields, mock(DatasetQueryManage.class),
                tree, mock(ResourceAuthorizationService.class), mock(QueryPolicyGuard.class), jdbc);
        var owner = new AiAccess.Identity(1L, 2L, null, null, "family");
        var actor = new EnterpriseIdentityContext.Identity(1L, 2L, false, false, "session", true);
        when(access.capture()).thenReturn(owner);
        when(runtime.usageRevision(owner)).thenReturn("v1");
        var l = AiReportJoinDatasetTest.source(1, 7);
        var r = AiReportJoinDatasetTest.source(2, 7);
        when(fields.listFieldsWithPermissions(1L)).thenReturn(l.getAllFields());
        when(fields.listFieldsWithPermissions(2L)).thenReturn(r.getAllFields());
        var filters = List.of(new Filter("12", "ge", "20"), new Filter("12", "lt", "30"));
        var left = new Side("1", "11", List.of("11", "12"), filters);
        var right = new Side("2", "21", List.of("21", "22"), null);
        var plan = new Plan("bounded", new Request(left, right, "inner", true));
        try (var actors = mockStatic(EnterpriseIdentityContext.class)) {
            actors.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(actor);
            var preview = service.accept(service.begin(), plan, "never-persist-this-row");
            assertFalse(preview.datasetCandidate());
            var save = new Save(preview.ticket(), "关联", false);
            String id = service.save(save).id();
            assertEquals(plan, service.read(id));
            assertEquals(id, service.list().getFirst().id());
            assertFalse(jdbc.queryForObject("SELECT payload FROM core_ai_join_plan", String.class)
                    .contains("never-persist-this-row"));
            assertThrows(AiErrors.Failure.class, () -> service.save(save));
            var receipt = service.accept(service.begin(), plan, "rows");
            assertThrows(AiErrors.Failure.class, () -> service.save(new Save(receipt.ticket(), "独立", true)));
            verifyNoInteractions(tree);
            when(access.capture()).thenReturn(new AiAccess.Identity(1L, 3L, null, null, "other"));
            actors.when(EnterpriseIdentityContext::requireVerifiedActor)
                    .thenReturn(new EnterpriseIdentityContext.Identity(1L, 3L, false, false, "other", true));
            assertTrue(service.list().isEmpty());
            assertThrows(AiErrors.Failure.class, () -> service.read(id));
            service.delete(id);
            when(access.capture()).thenReturn(owner);
            actors.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(actor);
            assertEquals(plan, service.read(id));
            var revoked = service.accept(service.begin(), plan, "rows");
            r.getAllFields().getFirst().setDesensitized(true);
            assertThrows(AiErrors.Failure.class, () -> service.save(new Save(revoked.ticket(), "撤权", false)));
            assertThrows(AiErrors.Failure.class, () -> service.read(id));
            service.delete(id);
            assertTrue(service.list().isEmpty());
        }
    }
}
