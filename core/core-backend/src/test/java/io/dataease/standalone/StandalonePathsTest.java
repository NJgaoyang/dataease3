package io.dataease.standalone;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
}
