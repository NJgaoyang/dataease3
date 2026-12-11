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
}
