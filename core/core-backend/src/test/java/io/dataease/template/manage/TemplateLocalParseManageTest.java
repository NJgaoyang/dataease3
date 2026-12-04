package io.dataease.template.manage;

import io.dataease.api.visualization.request.DataVisualizationBaseRequest;
import io.dataease.template.dao.auto.entity.DeTemplateVersion;
import io.dataease.template.dao.auto.mapper.DeTemplateVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TemplateLocalParseManageTest {
    private static Resource template(String name) {
        return new ByteArrayResource("{}".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return name;
            }
        };
    }

    @Test
    void reconcilesMissingImagesEvenWhenVersionPreviouslySucceeded() throws Exception {
        var repository = mock(DeTemplateVersionRepository.class);
        var manage = spy(new TemplateLocalParseManage());
        ReflectionTestUtils.setField(manage, "deTemplateVersionRepository", repository);
        doReturn(new Resource[]{template("sql"), template("v1_inner_demo_tea.xml")})
                .when(manage).getAllFilesInResourceDirectory("template");
        doNothing().when(manage).parseCore(any(DataVisualizationBaseRequest.class));
        var version = new DeTemplateVersion();
        version.setInstalledRank(1L);
        version.setScript("v1_inner_demo_tea.xml");
        version.setInstalledOn(LocalDateTime.now());
        version.setSuccess(true);
        when(repository.findAll(any(Specification.class))).thenReturn(List.of(version));
        manage.doInit();
        manage.doInit();
        verify(manage, times(2)).parseCore(any(DataVisualizationBaseRequest.class));
        verify(repository, never()).saveAndFlush(any(DeTemplateVersion.class));
    }

    @Test
    void retriesFailedVersionInsteadOfSkippingIt() throws Exception {
        var repository = mock(DeTemplateVersionRepository.class);
        var manage = spy(new TemplateLocalParseManage());
        ReflectionTestUtils.setField(manage, "deTemplateVersionRepository", repository);
        doReturn(new Resource[]{template("v1_inner_demo_tea.xml")})
                .when(manage).getAllFilesInResourceDirectory("template");
        doNothing().when(manage).parseCore(any(DataVisualizationBaseRequest.class));
        var version = new DeTemplateVersion();
        version.setInstalledRank(1L);
        version.setInstalledOn(LocalDateTime.now());
        version.setSuccess(false);
        version.setScript("v1_inner_demo_tea.xml");
        when(repository.findAll(any(Specification.class))).thenReturn(List.of(version));
        manage.doInit();
        assertTrue(version.getSuccess());
        verify(repository).saveAndFlush(same(version));
    }
}
