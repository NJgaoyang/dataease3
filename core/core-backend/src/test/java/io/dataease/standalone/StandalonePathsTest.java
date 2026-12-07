package io.dataease.standalone;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import java.nio.file.*;

import static org.assertj.core.api.Assertions.assertThat;

class StandalonePathsTest {
    @TempDir
    Path temp;

    @Test
    void onlyExistingFilesInsideWebRootArePublic() throws Exception {
        String previous = System.getProperty("dataease.home");
        try {
            System.setProperty("dataease.home", temp.toString());
            Path web = temp.resolve("web");
            Files.createDirectories(web.resolve("images"));
            Files.writeString(web.resolve("images/logo.png"), "x");

            assertThat(StandalonePaths.isWebResource("/images/logo.png")).isTrue();
            assertThat(StandalonePaths.isWebResource("/images/missing.png")).isFalse();
            assertThat(StandalonePaths.isWebResource("/../conf/application.yml")).isFalse();
            assertThat(StandalonePaths.isWebResource("/api/user/info")).isFalse();
            Files.createDirectories(web.resolve("de2api"));
            Files.writeString(web.resolve("de2api/private.svg"), "x");
            assertThat(StandalonePaths.isWebResource("/de2api/private.svg")).isFalse();
        } finally {
            if (previous == null) System.clearProperty("dataease.home");
            else System.setProperty("dataease.home", previous);
        }
    }

    @Test
    void excelPathsResolveRelativeToInstallation(){
        String previous=System.getProperty("dataease.home");
        try{
            System.setProperty("dataease.home",temp.toString());
            assertThat(StandalonePaths.resolveExcelDirectory(null)).isEqualTo(temp.resolve("data/excel"));
            assertThat(StandalonePaths.resolveExcelDirectory("data/custom-excel")).isEqualTo(temp.resolve("data/custom-excel"));
            assertThat(StandalonePaths.resolveExcelDirectory(temp.resolve("absolute").toString())).isEqualTo(temp.resolve("absolute"));
        }finally{
            if(previous==null)System.clearProperty("dataease.home");else System.setProperty("dataease.home",previous);
        }
    }
    @Test
    void runtimePathsFollowInstallationAndConfiguredDataDirectory() {
        String previous = System.getProperty("dataease.home");
        try {
            System.setProperty("dataease.home", temp.toString());
            var environment = new MockEnvironment().withProperty("dataease.path.data", "custom-data")
                    .withProperty("dataease.path.static-resource", "custom-material")
                    .withProperty("dataease.path.export", "custom-export");
            StandalonePaths.configureRuntimePaths(environment);
            assertThat(environment.getProperty("dataease.path.data")).isEqualTo(temp.resolve("custom-data").toString());
            assertThat(environment.getProperty("dataease.path.static-resource")).isEqualTo(temp.resolve("custom-material").toString());
            assertThat(environment.getProperty("dataease.path.exportData")).isEqualTo(temp.resolve("custom-export").toString());
            assertThat(environment.getProperty("dataease.path.font")).isEqualTo(temp.resolve("custom-data/font").toString());
            assertThat(environment.getProperty("dataease.path.report")).isEqualTo(temp.resolve("custom-data/report").toString());
            assertThat(Files.isDirectory(temp.resolve("custom-data/report"))).isTrue();
            assertThat(environment.getProperty("dataease.path.share-secret")).isEqualTo(temp.resolve("conf/share-secret.json").toString());
            assertThat(Files.isDirectory(temp.resolve("custom-data/geo"))).isTrue();
            assertThat(Files.isDirectory(temp.resolve("custom-material"))).isTrue();
        } finally {
            if (previous == null) System.clearProperty("dataease.home");
            else System.setProperty("dataease.home", previous);
        }
    }
}
