package io.dataease.enterprise.web;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.enterprise.domain.ResourceEntity;
import io.dataease.enterprise.repository.ResourceRepository;
import io.dataease.enterprise.security.EnterpriseAccessService;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.exception.DEException;
import io.dataease.permission.util.V3UserUtil;
import org.junit.jupiter.api.*;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InteractiveDestinationTest extends MessageSourceTestSupport {
    private final ResourceRepository resources = mock(ResourceRepository.class);
    private final ResourceAuthorizationService authorization = mock(ResourceAuthorizationService.class);
    private final EnterpriseAccessService access = mock(EnterpriseAccessService.class);
    private final EnterpriseInteractiveAuthServer service =
            new EnterpriseInteractiveAuthServer(authorization, resources, null, null, null, null, null, null, access);

    @BeforeEach void setup() {
        when(access.forbidden()).thenReturn(DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN, "i18n_error_forbidden"));
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L, 10L, true, false, "session", true));
    }

    @AfterEach void clear() { EnterpriseIdentityContext.clear(); V3UserUtil.clear(); }

    @Test void aCallerCannotDowngradeTheRequiredWritePermission() {
        var folder = new ResourceEntity();
        folder.setOrganizationId(10L); folder.setLeaf(false);
        when(resources.findByResourceTypeAndResourceId("panel", 20L)).thenReturn(Optional.of(folder));
        service.checkWriteDestination(new BusiPerCheckDTO(20L, BusiResourceEnum.PANEL, AuthEnum.READ));
        verify(authorization).require(new BusiPerCheckDTO(20L, BusiResourceEnum.PANEL, AuthEnum.MANAGE));
        verify(authorization, never()).require(new BusiPerCheckDTO(20L, BusiResourceEnum.PANEL, AuthEnum.READ));
    }

    @Test void evenSystemAdminCannotWriteIntoAnotherOrganizationOrLeaf() {
        var folder = new ResourceEntity();
        folder.setOrganizationId(11L); folder.setLeaf(false);
        when(resources.findByResourceTypeAndResourceId("screen", 20L)).thenReturn(Optional.of(folder));
        var dto = new BusiPerCheckDTO(20L, BusiResourceEnum.SCREEN, AuthEnum.MANAGE);
        assertThrows(DEException.class, () -> service.checkWriteDestination(dto));
        folder.setOrganizationId(10L); folder.setLeaf(true);
        assertThrows(DEException.class, () -> service.checkWriteDestination(dto));
        assertThrows(DEException.class, () -> service.checkWriteDestination(new BusiPerCheckDTO(20L, BusiResourceEnum.MENU, AuthEnum.MANAGE)));
        verifyNoInteractions(authorization);
    }
}
