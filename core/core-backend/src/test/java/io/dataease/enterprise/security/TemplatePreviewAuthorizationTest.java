package io.dataease.enterprise.security;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.chart.dao.auto.mapper.CoreChartViewRepository;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.dao.auto.entity.CoreChartView;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.exception.DEException;
import io.dataease.permission.model.LinkIdentity;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.visualization.dao.auto.mapper.DataVisualizationInfoRepository;
import io.dataease.visualization.dao.auto.mapper.SnapshotCoreChartViewRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TemplatePreviewAuthorizationTest extends MessageSourceTestSupport {
    private final DataVisualizationInfoRepository canvases = mock(DataVisualizationInfoRepository.class);
    private final CoreChartViewRepository charts = mock(CoreChartViewRepository.class);
    private final SnapshotCoreChartViewRepository drafts = mock(SnapshotCoreChartViewRepository.class);
    private final ResourceAuthorizationService authorization = mock(ResourceAuthorizationService.class);
    private final VisualizationResourceGuard guard = spy(new VisualizationResourceGuard(canvases, charts, drafts, authorization));

    private final io.dataease.enterprise.repository.TemplatePreviewRepository previews = mock(io.dataease.enterprise.repository.TemplatePreviewRepository.class);
    private final io.dataease.enterprise.repository.UserSessionRepository sessions = mock(io.dataease.enterprise.repository.UserSessionRepository.class);
    private final java.util.Map<Long,io.dataease.enterprise.domain.TemplatePreviewEntity> stored = new java.util.HashMap<>();

    TemplatePreviewAuthorizationTest() {
        when(previews.findById(anyLong())).thenAnswer(i -> Optional.ofNullable(stored.get(i.getArgument(0))));
        when(previews.existsById(anyLong())).thenAnswer(i -> stored.containsKey(i.getArgument(0)));
        when(previews.saveAndFlush(any())).thenAnswer(i -> {
            io.dataease.enterprise.domain.TemplatePreviewEntity row = i.getArgument(0);
            stored.put(row.getSceneId(), row);
            return row;
        });
        when(sessions.findById(anyString())).thenAnswer(i -> {
            var actor = EnterpriseIdentityContext.require();
            var row = new io.dataease.enterprise.domain.UserSessionEntity();
            row.setId(actor.sessionId()); row.setUserId(actor.userId()); row.setOrganizationId(actor.organizationId());
            row.setSessionFamily("refresh".equals(actor.sessionId()) ? "owner" : actor.sessionId());
            row.setExpiresAt(Long.MAX_VALUE);
            return Optional.of(row);
        });
        var cache = mock(io.dataease.template.dao.auto.mapper.VisualizationTemplateExtendDataRepository.class);
        var registry = new TemplatePreviewRegistry(previews, sessions, cache);
        org.springframework.test.util.ReflectionTestUtils.setField(guard, "templatePreviews", registry);
    }

    private void login(long uid, long org, String session, boolean admin) {
        V3UserUtil.clear();
        V3UserUtil.setUid(uid);
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(uid, org, admin, false, session, true));
    }

    @AfterEach void clear() {
        EnterpriseIdentityContext.clear();
        V3UserUtil.clear();
    }

    @Test void firstSaveReusesPreviewIdentityAndRejectsForeignOrMixedCharts() {
        login(2L, 1L, "owner", false);
        guard.registerTemplatePreview(10L, Set.of(20L));
        guard.registerTemplatePreview(11L, Set.of(21L));
        var view = new io.dataease.extensions.view.dto.ChartViewDTO();
        view.setId(20L);
        view.setSceneId(10L);
        view.setDataFrom("template");
        assertEquals(10L, guard.initialTemplateCanvasId(null, Set.of(20L), java.util.Map.of(20L, view)));
        assertEquals(10L, guard.initialTemplateCanvasId(10L, Set.of(20L), java.util.Map.of(20L, view)));
        assertThrows(DEException.class, () -> guard.initialTemplateCanvasId(99L, Set.of(20L), java.util.Map.of(20L, view)));
        var other = new io.dataease.extensions.view.dto.ChartViewDTO();
        other.setId(21L);
        other.setSceneId(11L);
        other.setDataFrom("template");
        assertThrows(DEException.class, () -> guard.initialTemplateCanvasId(null, Set.of(20L,21L), java.util.Map.of(20L,view,21L,other)));
        login(3L, 1L, "foreign", false);
        assertThrows(DEException.class, () -> guard.initialTemplateCanvasId(null, Set.of(20L), java.util.Map.of(20L,view)));
    }

    @Test void creatorCanPreviewBeforeCanvasIsSaved() {
        login(1L, 1L, "admin", true);
        guard.registerTemplatePreview(10L, Set.of(20L));
        assertDoesNotThrow(() -> guard.checkTemplateChartInput(20L, 10L, null));
        assertThrows(DEException.class, () -> guard.checkTemplateChartInput(21L, 10L, null));
        assertThrows(DEException.class, () -> guard.checkTemplateChartInput(20L, 11L, null));
        assertThrows(DEException.class, () -> guard.canvas(10L, AuthEnum.READ));
    }

    @Test void previewIsBoundToUserOrganizationAndSessionEvenForAdministrators() {
        login(2L, 1L, "owner", false);
        guard.registerTemplatePreview(10L, Set.of(20L));
        login(1L, 1L, "admin", true);
        assertThrows(DEException.class, () -> guard.checkTemplateChartInput(20L, 10L, null));
        login(2L, 2L, "owner", false);
        assertThrows(DEException.class, () -> guard.checkTemplateChartInput(20L, 10L, null));
        login(2L, 1L, "another-session", false);
        assertThrows(DEException.class, () -> guard.checkTemplateChartInput(20L, 10L, null));
        login(2L, 1L, "owner", false);
        V3UserUtil.setLink(new LinkIdentity(10L, 2L, 3L, 1L));
        assertThrows(DEException.class, () -> guard.checkTemplateChartInput(20L, 10L, null));
    }

    @Test void refreshWithinSameLoginKeepsPreviewButExpiryDeniesSave() {
        login(2L, 1L, "owner", false);
        guard.registerTemplatePreview(10L, Set.of(20L));
        login(2L, 1L, "refresh", false);
        assertDoesNotThrow(() -> guard.checkTemplateChartInput(20L, 10L, null));
        stored.get(10L).setExpiresAt(0L);
        assertThrows(DEException.class, () -> guard.checkTemplatePreviewSave(10L));
    }

    @Test void switchingToLiveDatasetStillRequiresDatasetPermission() {
        login(2L, 1L, "owner", false);
        guard.registerTemplatePreview(10L, Set.of(20L));
        doThrow(new SecurityException("denied")).when(guard).dataset(30L, AuthEnum.READ);
        assertThrows(SecurityException.class, () -> guard.checkChartInput(20L, 10L, 30L, false));
        verify(guard).dataset(30L, AuthEnum.READ);
        assertThrows(DEException.class, () -> guard.checkChartInput(20L, 10L, 30L, true));
    }

    @Test void templatePreviewCannotReferenceAnotherOrganizationEvenForSystemAdministrator() {
        login(1L, 1L, "admin", true);
        guard.registerTemplatePreview(10L, Set.of(20L));
        doThrow(DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN, "i18n_error_forbidden"))
                .when(authorization).requireReferenceOrganization(BusiResourceEnum.DATASET, 31L, 1L);
        assertThrows(DEException.class, () -> guard.checkChartInput(20L, 10L, 31L, false));
        assertThrows(DEException.class, () -> guard.authorizeFieldLookup(20L, 10L, 31L));
        assertDoesNotThrow(() -> guard.checkChartInput(20L, 10L, 30L, false));
        assertNull(guard.authorizeFieldLookup(20L, 10L, 30L));
        verify(authorization, times(2)).requireReferenceOrganization(BusiResourceEnum.DATASET, 30L, 1L);
    }

    @Test void initialSaveCannotOverwriteExistingCanvasOrOrphanedDraft() {
        login(2L, 1L, "owner", false);
        assertDoesNotThrow(() -> guard.checkInitialCanvas(10L, "dashboard", false, false));
        assertThrows(DEException.class, () -> guard.checkInitialCanvas(10L, "dashboard", false, true));
        var resource = new DataVisualizationInfo();
        resource.setId(10L);
        resource.setType("dashboard");
        resource.setPid(5L);
        resource.setCreateBy("2");
        resource.setOrgId(1L);
        when(canvases.findById(10L)).thenReturn(Optional.of(resource));
        assertThrows(DEException.class, () -> guard.checkInitialCanvas(10L, "dashboard", false, true));
        assertThrows(DEException.class, () -> guard.checkInitialCanvas(10L, "dashboard", true, true));
        resource.setPid(-1L);
        assertDoesNotThrow(() -> guard.checkInitialCanvas(10L, "dashboard", true, true));
        login(1L, 1L, "other", true);
        assertThrows(DEException.class, () -> guard.checkInitialCanvas(10L, "dashboard", true, true));
    }

    @Test void chartCannotBeReassignedToAnotherCanvasOnSave() {
        login(1L, 1L, "admin", true);
        var resource = new DataVisualizationInfo();
        resource.setId(10L);
        resource.setType("dashboard");
        when(canvases.findById(10L)).thenReturn(Optional.of(resource));
        var chart = new CoreChartView();
        chart.setSceneId(11L);
        when(charts.findById(20L)).thenReturn(Optional.of(chart));
        assertThrows(DEException.class, () -> guard.checkChartInput(20L, 10L, null, true));
    }

    @Test void onlyOwnerMayFinalizePreviewAndCommittedSaveRevokesIt() {
        login(2L, 1L, "owner", false);
        guard.registerTemplatePreview(10L, Set.of(20L));
        login(1L, 1L, "other", true);
        assertThrows(DEException.class, () -> guard.checkTemplatePreviewSave(10L));
        login(2L, 1L, "owner", false);
        assertDoesNotThrow(() -> guard.checkTemplatePreviewSave(10L));
        guard.finishTemplatePreview(10L);
        assertThrows(DEException.class, () -> guard.checkTemplateChartInput(20L, 10L, null));
    }

    @Test void persistedOrDeletedCanvasCannotUseTemporaryPreview() {
        login(1L, 1L, "admin", true);
        guard.registerTemplatePreview(10L, Set.of(20L));
        var resource = new DataVisualizationInfo();
        resource.setId(10L);
        resource.setType("dashboard");
        resource.setDeleteFlag(true);
        when(canvases.findById(10L)).thenReturn(Optional.of(resource));
        assertThrows(DEException.class, () -> guard.checkTemplateChartInput(20L, 10L, null));
        resource.setDeleteFlag(false);
        var chart = new CoreChartView();
        chart.setSceneId(10L);
        chart.setDataFrom("dataset");
        when(charts.findById(20L)).thenReturn(Optional.of(chart));
        assertThrows(DEException.class, () -> guard.checkTemplateChartInput(20L, 10L, null));
        chart.setDataFrom("template");
        assertDoesNotThrow(() -> guard.checkTemplateChartInput(20L, 10L, null));
        verify(authorization).require(any());
    }
}
