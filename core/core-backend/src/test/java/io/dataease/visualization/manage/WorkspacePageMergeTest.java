package io.dataease.visualization.manage;

import io.dataease.visualization.dao.ext.po.VisualizationResourcePO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class WorkspacePageMergeTest {
    private VisualizationResourcePO row(long id, String type, long time) {
        var row = new VisualizationResourcePO();
        row.setResourceId(id);
        row.setType(type);
        row.setLastEditTime(time);
        return row;
    }

    private WorkspacePageMerge.Source source(List<VisualizationResourcePO> rows) {
        return new WorkspacePageMerge.Source(rows.size(), (offset, size) ->
                rows.subList((int) offset.longValue(), Math.min(rows.size(), offset.intValue() + size)));
    }

    @Test void mergesStableOrderAcrossKindsAndPreservesTotal() {
        var sources = List.of(source(List.of(row(1,"dataset",9),row(2,"dataset",3))),
                source(List.of(row(3,"panel",9),row(4,"panel",2))));
        var page = WorkspacePageMerge.page(sources, 1, 2, false);
        assertEquals(List.of(3L,2L), page.rows().stream().map(VisualizationResourcePO::getResourceId).toList());
        assertEquals(4, page.total());
        assertTrue(WorkspacePageMerge.page(sources, 4, 2, false).rows().isEmpty());
    }

    @Test void onlyCustomRolesRequireExplicitWorkspaceGrants() {
        var system = new io.dataease.enterprise.security.EnterpriseIdentityContext.Identity(1L, 1L, true, false, "system", true);
        var organization = new io.dataease.enterprise.security.EnterpriseIdentityContext.Identity(2L, 2L, false, true, "org", true);
        var custom = new io.dataease.enterprise.security.EnterpriseIdentityContext.Identity(3L, 2L, false, false, "custom", true);
        assertFalse(CoreVisualizationManage.requiresExplicitWorkspaceGrants(system));
        assertFalse(CoreVisualizationManage.requiresExplicitWorkspaceGrants(organization));
        assertTrue(CoreVisualizationManage.requiresExplicitWorkspaceGrants(custom));
    }

    @Test void singleKindUsesDatabaseOffsetDirectly() {
        var offset = new AtomicLong(-1);
        var source = new WorkspacePageMerge.Source(10000, (start,size) -> {
            offset.set(start);
            assertEquals(50, size);
            return List.of(row(7,"datasource",1));
        });
        var page = WorkspacePageMerge.page(List.of(source), 9500, 50, true);
        assertEquals(9500, offset.get());
        assertEquals(10000, page.total());
    }
}
