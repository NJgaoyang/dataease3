package io.dataease.enterprise.security;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DataPolicyRevisionTest {
    @Test void legacyArtifactsAndChangedPolicyAreNotReusable(){
        assertFalse(DataPolicyRevision.matches(null,0));
        assertTrue(DataPolicyRevision.matches(0L,0));
        assertFalse(DataPolicyRevision.matches(4L,5));
    }

    @Test void sessionRotationLockDoesNotIncrementGeneration(){
        var jdbc=org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        new DataPolicyRevision(jdbc).lockCurrent();
        org.mockito.Mockito.verify(jdbc).update(org.mockito.ArgumentMatchers.argThat(
                (String sql)->sql.contains("VALUES(1,0)")&&sql.contains("revision=revision")&&!sql.contains("revision+1")));
    }
}
