package io.dataease.ai.scene.report;

import io.dataease.ai.engine.runtime.AiToolProtocol;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import java.util.Base64;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AiReportImageTest extends MessageSourceTestSupport {
    private static String jpeg(int width,int height) throws Exception {
        var bytes=new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB),"jpeg",bytes);
        return AiReportImage.PREFIX+Base64.getEncoder().encodeToString(bytes.toByteArray());
    }
    @Test void acceptsBoundedRasterAndUsesMultimodalWireProtocol() throws Exception {
        String image=AiReportImage.validate(jpeg(200,100));
        var message=new AiToolProtocol.Message("user","restore chart",List.of(),null,image);
        var input=new AiToolProtocol.Input(List.of(message),List.of());
        var parts=AiToolProtocol.payload(input).path("messages").get(0).path("content");
        assertEquals("restore chart",parts.get(0).path("text").asText());
        assertEquals(image,parts.get(1).path("image_url").path("url").asText());
        var wire=AiToolProtocol.payload(input).toString();
        var audit=AiToolProtocol.redactImagePayload(wire);
        assertTrue(audit.contains("[REPORT_IMAGE_REDACTED]"));
        assertFalse(audit.contains(image));
        assertTrue(audit.contains("restore chart"));
        assertEquals(wire,AiToolProtocol.payload(input).toString());
        assertNull(input.withoutImages().messages().getFirst().image());
        assertEquals("restore chart",AiToolProtocol.payload(input.withoutImages()).path("messages").get(0).path("content").asText());
        assertThrows(RuntimeException.class,()->new AiToolProtocol.Input(List.of(message,message),List.of()));
        assertThrows(RuntimeException.class,()->new AiToolProtocol.Message("assistant","bad",List.of(),null,image));
    }
    @Test void rejectsInvalidAndOversizedImages() throws Exception {
        assertThrows(RuntimeException.class,()->AiReportImage.validate("https://example.com/private.png"));
        assertThrows(RuntimeException.class,()->AiReportImage.validate("data:image/svg+xml;base64,PHN2Zz4="));
        assertThrows(RuntimeException.class,()->AiReportImage.validate(AiReportImage.PREFIX+"abcd"));
        assertThrows(RuntimeException.class,()->AiReportImage.validate(jpeg(2049,1)));
        assertThrows(RuntimeException.class,()->AiReportImage.validate(AiReportImage.PREFIX+"A".repeat(1048600)));
    }

    @Test void extractsOnlyBoundedRasterColorsAndOmitsImageFromDebugText() throws Exception {
        var image=new BufferedImage(100,60,BufferedImage.TYPE_INT_RGB);
        for(int x=0;x<100;x++)for(int y=0;y<60;y++)
            image.setRGB(x,y,x<4||x>95||y<4||y>55?0x142241:x>80?0x12cc33:0xf3f6ff);
        assertEquals("Edge mode #142241, area mode #F3F6FF, accent candidates [#12CC33]", AiReportImage.sample(image));
        var reference=AiReportImage.prepare(jpeg(1,1));
        assertTrue(reference.colors().contains("#000000"));
        assertFalse(reference.toString().contains(reference.jpeg()));
    }
}
