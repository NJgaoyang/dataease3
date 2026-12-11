package io.dataease.visualization.manage;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.visualization.dao.auto.entity.SnapshotDataVisualizationInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VisualizationDraftMetadataTest extends MessageSourceTestSupport {
    @Test
    void rejectsInvalidCanvasTypeBeforePersistence(){
        var manager = new CoreVisualizationManage();
        var canvas = new DataVisualizationInfo();
        canvas.setType("unsupported");
        canvas.setNodeType("leaf");
        assertThrows(io.dataease.exception.DEException.class, () -> manager.preInnerSave(canvas));
    }

    @Test
    void rejectsSelfMoveBeforePersistence(){
        var manager = new CoreVisualizationManage();
        var request = new io.dataease.api.visualization.request.DataVisualizationBaseRequest();
        request.setId(9L);
        request.setPid(9L);
        assertThrows(io.dataease.exception.DEException.class, () -> manager.move(request));
    }

    @Test
    void sparseMetadataPatchPreservesCanvasAndImmutableIdentity(){
        var draft=new SnapshotDataVisualizationInfo();
        draft.setId(100L);
        draft.setOrgId(10L);
        draft.setType("dashboard");
        draft.setNodeType("leaf");
        draft.setCreateBy("1");
        draft.setPid(20L);
        draft.setComponentData("saved canvas");
        draft.setCanvasStyleData("saved style");
        draft.setDeleteFlag(false);
        var patch=new DataVisualizationInfo();
        patch.setId(200L);
        patch.setOrgId(99L);
        patch.setType("dataV");
        patch.setNodeType("folder");
        patch.setCreateBy("9");
        patch.setDeleteFlag(true);
        patch.setName("renamed");
        patch.setStatus(1);
        CoreVisualizationManage.patchDraft(draft,patch);
        assertEquals(100L,draft.getId());
        assertEquals(10L,draft.getOrgId());
        assertEquals("dashboard",draft.getType());
        assertEquals("leaf",draft.getNodeType());
        assertEquals("1",draft.getCreateBy());
        assertEquals(20L,draft.getPid());
        assertEquals("saved canvas",draft.getComponentData());
        assertEquals("saved style",draft.getCanvasStyleData());
        assertFalse(draft.getDeleteFlag());
        assertEquals("renamed",draft.getName());
        assertEquals(1,draft.getStatus());
    }
    @Test
    void identicalPublishedCanvasDoesNotTreatDraftStatusAsVisibilityChange() {
        var core = new DataVisualizationInfo();
        core.setId(41L); core.setOrgId(10L); core.setPid(7L);
        core.setType("dashboard"); core.setNodeType("leaf"); core.setCreateBy("1");
        core.setName("sales"); core.setStatus(2); core.setComponentData("[]");
        core.setCanvasStyleData("{}"); core.setMobileLayout(false);
        var draft = io.dataease.utils.BeanUtils.copyBean(new SnapshotDataVisualizationInfo(), core);
        assertTrue(VisualizationResourceStore.samePublishedCanvas(core,draft,null));
        assertFalse(VisualizationResourceStore.samePublishedCanvas(core,draft,true));
        draft.setComponentData("[{}]");
        assertFalse(VisualizationResourceStore.samePublishedCanvas(core,draft,null));
        draft.setComponentData("[]"); draft.setSelfWatermarkStatus(true);
        assertFalse(VisualizationResourceStore.samePublishedCanvas(core,draft,null));
        draft.setSelfWatermarkStatus(null); core.setStatus(0);
        assertFalse(VisualizationResourceStore.samePublishedCanvas(core,draft,null));
        core.setStatus(1); draft.setOrgId(11L);
        assertFalse(VisualizationResourceStore.samePublishedCanvas(core,draft,null));
    }

    @Test
    void scopedPresentationChangesOnlyPermitNumericGeometry() {
        assertTrue(VisualizationResourceStore.sameSafeCanvasStyle("{\"width\":100,\"scale\":1}", "{\"width\":200,\"scale\":2}"));
        assertFalse(VisualizationResourceStore.sameSafeCanvasStyle("{\"width\":100}", "{\"width\":\"url(secret)\"}"));
        assertFalse(VisualizationResourceStore.sameSafeCanvasStyle("{\"background\":\"a\"}", "{\"background\":\"b\"}"));
        String before = "[{\"id\":1,\"style\":{\"left\":10,\"width\":20},\"tableId\":7}]";
        assertTrue(VisualizationResourceStore.sameSafeComponents(before,before.replace("\"left\":10","\"left\":12")));
        assertFalse(VisualizationResourceStore.sameSafeComponents(before,before.replace("\"tableId\":7","\"tableId\":8")));
        assertFalse(VisualizationResourceStore.sameSafeComponents(before,before.replace("\"id\":1","\"id\":2")));
        assertFalse(VisualizationResourceStore.sameSafeComponents(before,before.replace("\"left\":10","\"left\":\"unknown\"")));
    }

    @Test
    void firstEditorSaveOfLegacyLightThemeMayFillOnlyKnownRenderingDefaults() throws Exception {
        String oldStyle = """
                {"width":1920,"height":1080,"dashboard":{"themeColor":"light","gap":"yes"},
                 "component":{"chartColor":{},"seniorStyleSetting":{},"formatterItem":{}},"background":""}
                """;
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var normalized = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(oldStyle);
        PublicationStyleCompatibility.normalize(normalized);
        assertTrue(VisualizationResourceStore.sameSafeCanvasStyle(oldStyle,normalized.toString()));
        assertEquals(14,normalized.at("/component/seniorStyleSetting/pagerSize").asInt());
        assertEquals("#FFFFFF",normalized.at("/component/chartColor/tooltip/backgroundColor").asText());
        normalized.put("width",1921);
        assertTrue(VisualizationResourceStore.sameSafeCanvasStyle(oldStyle,normalized.toString()));
        normalized.put("background","material_41");
        assertFalse(VisualizationResourceStore.sameSafeCanvasStyle(oldStyle,normalized.toString()));
        normalized.put("background","");
        ((com.fasterxml.jackson.databind.node.ObjectNode)normalized.get("component")).put("materialId","41");
        assertFalse(VisualizationResourceStore.sameSafeCanvasStyle(oldStyle,normalized.toString()));
        ((com.fasterxml.jackson.databind.node.ObjectNode)normalized.get("component")).remove("materialId");
        normalized.put("refreshBrowserEnable",true);
        assertFalse(VisualizationResourceStore.sameSafeCanvasStyle(oldStyle,normalized.toString()));
        assertFalse(VisualizationResourceStore.sameSafeCanvasStyle(
                "{\"dashboard\":{\"themeColor\":\"unknown\"}}",
                "{\"dashboard\":{\"themeColor\":\"unknown\"},\"refreshBrowserEnable\":false}"));
    }

    @Test
    void nativePrivateChartQueryAndDatasetChangeIsLocalButResourceBoundariesRemainExact() {
        var core = new io.dataease.dao.auto.entity.CoreChartView();
        core.setId(1L); core.setSceneId(41L); core.setTableId(22L);
        core.setChartType("private"); core.setDataFrom("dataset"); core.setCustomFilter("[]");
        var next = io.dataease.utils.BeanUtils.copyBean(new io.dataease.dao.auto.entity.CoreChartView(), core);
        next.setCustomFilter("[1]"); next.setTableId(23L);
        assertTrue(VisualizationResourceStore.sameScopedChartRows(java.util.List.of(core),java.util.List.of(next)));
        assertFalse(VisualizationResourceStore.sameRows(java.util.List.of(core),java.util.List.of(next),true));
        next.setSceneId(42L);
        assertFalse(VisualizationResourceStore.sameScopedChartRows(java.util.List.of(core),java.util.List.of(next)));
        next.setSceneId(41L); next.setDataFrom("template");
        assertFalse(VisualizationResourceStore.sameScopedChartRows(java.util.List.of(core),java.util.List.of(next)));
        next.setDataFrom("dataset"); next.setCustomAttr("{\"map\":{\"id\":\"custom_1\"}}");
        assertFalse(VisualizationResourceStore.sameScopedChartRows(java.util.List.of(core),java.util.List.of(next)));
        next.setCustomAttr(null); next.setIsPlugin(true);
        assertFalse(VisualizationResourceStore.sameScopedChartRows(java.util.List.of(core),java.util.List.of(next)));
        assertFalse(VisualizationResourceStore.sameScopedChartRows(java.util.List.of(core),java.util.List.of()));
    }

    @Test
    void unchangedPublicationComparesChartContentsAndAssociationMultiplicity() {
        var core = new io.dataease.dao.auto.entity.CoreChartView();
        core.setId(1L); core.setSceneId(41L); core.setTableId(22L);
        core.setDataFrom("dataset"); core.setCustomFilter("[]"); core.setUpdateTime(1L);
        var next = io.dataease.utils.BeanUtils.copyBean(new io.dataease.dao.auto.entity.CoreChartView(),core);
        next.setUpdateTime(2L);
        assertTrue(VisualizationResourceStore.sameRows(java.util.List.of(core),java.util.List.of(next),true));
        next.setCustomFilter("[1]");
        assertFalse(VisualizationResourceStore.sameRows(java.util.List.of(core),java.util.List.of(next),true));
        next.setCustomFilter("[]"); next.setTableId(23L);
        assertFalse(VisualizationResourceStore.sameRows(java.util.List.of(core),java.util.List.of(next),true));
        assertFalse(VisualizationResourceStore.sameRows(java.util.List.of(core),java.util.List.of(),true));
        var a = java.util.Map.of("id",1,"target",22);
        var b = java.util.Map.of("id",2,"target",23);
        assertTrue(VisualizationResourceStore.sameRows(java.util.List.of(a,b),java.util.List.of(b,a),false));
        assertFalse(VisualizationResourceStore.sameRows(java.util.List.of(a,b),java.util.List.of(a,a),false));
    }
}
