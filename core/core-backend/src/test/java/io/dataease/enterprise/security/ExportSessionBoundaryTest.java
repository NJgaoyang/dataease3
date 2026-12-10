package io.dataease.enterprise.security;

import io.dataease.dao.auto.entity.CoreExportTask;
import io.dataease.enterprise.repository.UserSessionRepository;
import io.dataease.enterprise.repository.UserRepository;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExportSessionBoundaryTest extends io.dataease.testutil.MessageSourceTestSupport {
    @Test void taskOwnerAndOrganizationCannotBeSubstituted() {
        var access = mock(EnterpriseAccessService.class);
        when(access.forbidden()).thenReturn(io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden"));
        var users = mock(UserRepository.class);
        var authorization = mock(ResourceAuthorizationService.class);
        var service = new EnterpriseExportSecurityService(users, access, authorization, null, null);
        var task = new CoreExportTask();
        task.setUserId(11L);
        task.setOrganizationId(20L);
        assertThrows(io.dataease.exception.DEException.class, () -> service.require(task, 12L, 20L));
        assertThrows(io.dataease.exception.DEException.class, () -> service.require(task, 11L, 21L));
        verifyNoInteractions(users, authorization);
    }

    @Test void staleOrLegacySessionCannotAuthorizeAnExport() {
        var access = mock(EnterpriseAccessService.class);
        when(access.forbidden()).thenReturn(io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden"));
        var service = new EnterpriseExportSecurityService(mock(UserRepository.class), access,
                mock(ResourceAuthorizationService.class), null, null);
        var sessions = mock(UserSessionRepository.class);
        ReflectionTestUtils.setField(service,"sessions",sessions);
        var task = new CoreExportTask();
        task.setUserId(11L);
        task.setOrganizationId(20L);
        assertThrows(io.dataease.exception.DEException.class, () -> ReflectionTestUtils.invokeMethod(service,"requireActiveSession",task,11L,20L));
        task.setSessionFamily("session-family");
        assertThrows(io.dataease.exception.DEException.class, () -> ReflectionTestUtils.invokeMethod(service,"requireActiveSession",task,11L,20L));
        when(sessions.countActiveFamily(eq(11L),eq(20L),eq("session-family"),anyLong())).thenReturn(1L);
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(service,"requireActiveSession",task,11L,20L));
        assertThrows(io.dataease.exception.DEException.class, () -> ReflectionTestUtils.invokeMethod(service,"requireActiveSession",task,11L,21L));
    }
}
