package io.dataease.template.manage;

import io.dataease.api.visualization.request.DataVisualizationBaseRequest;
import io.dataease.license.utils.LogUtil;
import io.dataease.template.dao.auto.entity.DeTemplateVersion;
import io.dataease.template.dao.auto.mapper.DeTemplateVersionRepository;
import io.dataease.utils.IDUtils;
import io.dataease.utils.JsonUtil;
import io.dataease.visualization.server.StaticResourceServer;
import jakarta.annotation.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * @author : WangJiaHao
 * @date : 2024/5/7
 */
@Service
public class TemplateLocalParseManage {

    @Resource
    private StaticResourceServer staticResourceServer;

    @Resource
    private DeTemplateVersionRepository deTemplateVersionRepository;

    @Resource(type = ResourceLoader.class)
    private ResourceLoader resourceLoader;

    public void doInit() throws Exception {
        org.springframework.core.io.Resource[] templateFiles = getAllFilesInResourceDirectory("template");
        if (templateFiles == null) return;
        for (org.springframework.core.io.Resource templateFile : templateFiles) {
            String templateName = templateFile.getFilename();
            if (templateName == null || !templateName.endsWith(".xml") || !templateFile.isReadable()) continue;
            Specification<DeTemplateVersion> spec = (root, query, cb) ->
                    cb.equal(root.get("script"), templateName);
            DeTemplateVersion version = deTemplateVersionRepository.findAll(spec).stream()
                    .max(java.util.Comparator.comparing(DeTemplateVersion::getInstalledRank))
                    .orElseGet(() -> {
                        DeTemplateVersion fresh = new DeTemplateVersion();
                        fresh.setScript(templateName);
                        fresh.setInstalledRank(IDUtils.snowID());
                        return fresh;
                    });
            boolean success;
            // The version record is not proof that files still exist on disk.
            // Reconcile packaged images at startup; the static-resource writer
            // validates content and only creates missing files, never overwriting user files.
            try (InputStream input = templateFile.getInputStream()) {
                String content = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                DataVisualizationBaseRequest template = JsonUtil.parseObject(content, DataVisualizationBaseRequest.class);
                if (template == null) throw new IOException("Invalid built-in template");
                parseCore(template);
                success = true;
            } catch (Exception e) {
                LogUtil.error("De Template Version Error : " + templateName + " (" + e.getClass().getSimpleName() + ")");
                success = false;
            }
            if (version.getInstalledOn() == null || !java.util.Objects.equals(version.getSuccess(), success)) {
                version.setInstalledOn(LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES));
                version.setSuccess(success);
                deTemplateVersionRepository.saveAndFlush(version);
            }
        }
    }

    public void parseCore(DataVisualizationBaseRequest template) {
        // 解析静态文件并保存
        staticResourceServer.saveFilesToServe(template.getStaticResource());
    }


    public org.springframework.core.io.Resource[] getAllFilesInResourceDirectory(String directoryName) throws Exception {
        // 创建一个 PathMatchingResourcePatternResolver 对象
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver(resourceLoader);

        // 获取 classpath 下 template 目录下所有文件的 Resource 数组
        org.springframework.core.io.Resource[] resources = resolver.getResources("classpath:" + directoryName + "/*.xml");

        return resources;
    }

    public static String readFileContent(File file) throws IOException {
        StringBuilder content = new StringBuilder();
        try (InputStream inputStream = Files.newInputStream(file.toPath());
             InputStreamReader inputStreamReader = new InputStreamReader(inputStream, StandardCharsets.UTF_8);
             BufferedReader bufferedReader = new BufferedReader(inputStreamReader)) {
            String line;
            while ((line = bufferedReader.readLine()) != null) {
                content.append(line);
            }
        }
        return content.toString();
    }

}
