package io.dataease.share.interceptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ShareQueryBindingsTest {
    @Test void onlyActualQueryBindingsAreEligible() throws Exception {
        var json = new ObjectMapper().readTree("""
                [{"component":"Text","propValue":"999"},
                 {"component":"VQuery","id":"888","propValue":[
                   {"field":{"id":"10"},"displayId":"11","sortId":"12",
                    "dataset":{"id":"20","fields":[{"id":"777"}]},
                    "checkedFieldsMap":{"chart":"13"},"treeFieldList":[{"id":"14"}]}
                 ]}]
                """);
        assertEquals(Set.of(10L,11L,12L,13L,14L), ShareQueryScopeAop.queryBindings(json));
    }
}
