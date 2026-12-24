package io.dataease.enterprise.security;

import io.dataease.ai.server.AiReportCombinationCanvasServer;
import io.dataease.chart.server.ChartDataServer;
import io.dataease.exception.DEException;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.dataset.server.DatasetTreeServer;
import io.dataease.enterprise.domain.UserSessionEntity;
import io.dataease.enterprise.repository.UserSessionRepository;
import io.dataease.enterprise.service.SecuritySettingService;
import io.dataease.exportCenter.server.ExportCenterServer;
import io.dataease.visualization.server.DataVisualizationServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MobileReportAccessTest extends MessageSourceTestSupport {
    @AfterEach void clear() { EnterpriseIdentityContext.clear(); }

    @Test void mobileDestinationsAndBrowserSignalsOnlyRestrict() {
        assertTrue(MobileReportAccess.mobileRedirect("/index"));
        assertTrue(MobileReportAccess.mobileRedirect("/panel/mobile?dvId=7"));
        assertTrue(MobileReportAccess.mobileRedirect("/preview?miniProgram=%31"));
        assertFalse(MobileReportAccess.mobileRedirect("/preview?url=miniProgram%3D1"));
        var request = new MockHttpServletRequest();
        assertFalse(MobileReportAccess.restricted(request));
        request.addHeader("X-DE-MOBILE", "true");
        assertTrue(MobileReportAccess.restricted(request));
        request.removeHeader("X-DE-MOBILE");
        request.addHeader("User-Agent", "Android miniProgram");
        assertTrue(MobileReportAccess.restricted(request));
    }

    @Test void mobileSessionsRemainRestrictedAcrossMfaRefreshAndOrganizationSwitch() {
        var sessions = mock(UserSessionRepository.class);
        var jwt = new EnterpriseJwtService(sessions, mock(SecuritySettingService.class), "x".repeat(64), 300000L);
        when(sessions.save(any(UserSessionEntity.class))).thenAnswer(call -> {
            UserSessionEntity session = call.getArgument(0);
            when(sessions.findById(session.getId())).thenReturn(Optional.of(session));
            return session;
        });
        when(sessions.consumeActive(anyString(), anyLong(), anyLong(), anyLong())).thenReturn(1);
        var mobile = jwt.issueMobile(7L, 10L, false, null, null, Long.MAX_VALUE);
        assertTrue(jwt.verify(mobile.token()).mobile());
        var pending = new EnterpriseIdentityContext.Identity(7L, 10L, false, false, mobile.sessionId(), false, true);
        var verified = jwt.completeMfa(pending, null, null);
        assertTrue(jwt.signedClaims(verified.token()).mobile());
        var actor = new EnterpriseIdentityContext.Identity(7L, 10L, false, false, verified.sessionId(), true, true);
        var refresh = jwt.rotate(actor, null, null);
        assertTrue(jwt.verify(refresh.token()).mobile());
        var renewed = new EnterpriseIdentityContext.Identity(7L, 10L, false, false, refresh.sessionId(), true, true);
        assertTrue(jwt.verify(jwt.rotateToOrganization(renewed, 20L, null, null).token()).mobile());
        assertFalse(jwt.verify(jwt.issue(7L, 10L, true, null, null).token()).mobile());
    }

    @Test void mobileExcelQueryFlagIsRejectedBeforeDataAccess() {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(7L, 10L, false, false, "session", true, true));
        var input = new ChartViewDTO();
        input.setIsExcelExport(true);
        assertThrows(DEException.class, () -> new ChartDataServer().getData(input));
    }

    @Test void mobileAdminCannotSubmitOrRetrieveExportsEvenWithoutMobileHeaders() throws Exception {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(7L, 10L, true, true, "session", true, true));
        var interceptor = new EnterpriseApiAuthorizationInterceptor(null);
        var response = new MockHttpServletResponse();
        var handler = new HandlerMethod(new ExportCenterServer(), "generateDownloadUri", String.class);
        assertFalse(interceptor.preHandle(new MockHttpServletRequest(), response, handler));
        assertEquals(403, response.getStatus());
        assertTrue(MobileReportAccess.exportOperation(ChartDataServer.class, "innerExportDetails"));
        assertTrue(MobileReportAccess.exportOperation(ChartDataServer.class, "innerExportDataSetDetails"));
        assertTrue(MobileReportAccess.exportOperation(AiReportCombinationCanvasServer.class, "export"));
        assertTrue(MobileReportAccess.exportOperation(DatasetTreeServer.class, "exportDataset"));
        assertTrue(MobileReportAccess.exportOperation(DataVisualizationServer.class, "export2AppCheck"));
        assertTrue(MobileReportAccess.exportOperation(ExportCenterServer.class, "retry"));
        assertTrue(MobileReportAccess.exportOperation(ExportCenterServer.class, "download"));
        assertFalse(MobileReportAccess.exportOperation(ChartDataServer.class, "getData"));
        assertFalse(MobileReportAccess.exportOperation(ExportCenterServer.class, "exportLimit"));
    }
}
