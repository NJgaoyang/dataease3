package io.dataease.visualization.server;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.api.visualization.request.VisualizationWorkbranchQueryRequest;
import io.dataease.api.visualization.vo.VisualizationResourceVO;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.exception.DEException;
import io.dataease.permission.model.LinkIdentity;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.result.PageResult;
import io.dataease.visualization.manage.CoreVisualizationManage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkspaceAllResourcesTest extends MessageSourceTestSupport {
    private final CoreVisualizationManage manage = mock(CoreVisualizationManage.class);
    private final QueryPolicyGuard policy = mock(QueryPolicyGuard.class);
    private final DataVisualizationServer server = new DataVisualizationServer();

    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(server, "coreVisualizationManage", manage);
        ReflectionTestUtils.setField(server, "queryPolicy", policy);
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L, 1L, true, false, "s", true));
    }

    @AfterEach
    void clear() {
        EnterpriseIdentityContext.clear();
        V3UserUtil.clear();
    }

    @Test
    void allResourcesUsesIndependentPaginatedQueryAndRechecksPolicy() {
        var request = new VisualizationWorkbranchQueryRequest();
        request.setQueryFrom("recent");
        var expected = new PageResult<VisualizationResourceVO>();
        expected.setTotal(87L);
        var snapshot = new QueryPolicyGuard.Snapshot(1L, EnterpriseIdentityContext.require(), null);
        when(policy.capture()).thenReturn(snapshot);
        when(manage.query(2, 50, request)).thenReturn(expected);
        assertSame(expected, server.findAllResources(2, 50, request));
        assertEquals("all", request.getQueryFrom());
        verify(manage).query(2, 50, request);
        verify(policy).requireCurrent(snapshot);
    }

    @Test
    void rejectsInvalidPageAndAnonymousShare() {
        var request = new VisualizationWorkbranchQueryRequest();
        assertThrows(DEException.class, () -> server.findAllResources(1, 101, request));
        V3UserUtil.setLink(new LinkIdentity(1L, 1L, 200L, 1L));
        assertThrows(DEException.class, () -> server.findAllResources(1, 50, request));
        verifyNoInteractions(manage, policy);
    }
}
