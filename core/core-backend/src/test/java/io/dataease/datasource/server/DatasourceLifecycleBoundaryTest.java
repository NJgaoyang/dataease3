package io.dataease.datasource.server;

import io.dataease.api.ds.vo.BusiCreateFolderRequest;
import io.dataease.api.ds.vo.BusiRenameRequest;
import io.dataease.api.ds.vo.BusiDsRequest;
import io.dataease.exception.DEException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DatasourceLifecycleBoundaryTest {
    private final DatasourceServer server = new DatasourceServer();

    @Test void rejectsVirtualRootRename() {
        var request = new BusiRenameRequest();
        request.setId(1L);
        request.setOrgRoot(true);
        assertThrows(DEException.class, () -> server.reName(request));
    }

    @Test void rejectsMissingMoveDestination() {
        var request = new BusiCreateFolderRequest();
        request.setId(1L);
        request.setName("source");
        assertThrows(DEException.class, () -> server.move(request));
    }

    @Test void rejectsNonFolderCreation() {
        var request = new BusiCreateFolderRequest();
        request.setName("source");
        request.setNodeType("mysql");
        assertThrows(DEException.class, () -> server.createFolder(request));
    }

    @Test void rejectsFolderAsPhysicalDatasource() {
        var request = new BusiDsRequest();
        request.setType("folder");
        assertThrows(DEException.class, () -> server.save(request));
        assertThrows(DEException.class, () -> server.update(request));
    }

    @Test void rejectsVirtualRootDelete() {
        assertThrows(DEException.class, () -> server.delete(1L, true));
    }
}
