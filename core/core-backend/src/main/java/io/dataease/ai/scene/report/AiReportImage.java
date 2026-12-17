package io.dataease.ai.scene.report;

import io.dataease.ai.support.AiErrors;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** Only bounded raster screenshots. No remote URL, SVG, metadata, or persisted file. */
public final class AiReportImage {
    private AiReportImage() {}
    public static final String PREFIX = "data:image/jpeg;base64,";
    private static final int MAX_BYTES = 768 * 1024;
    private static final int MAX_DIMENSION = 2048;

    public static String validate(String data) {
        if (data == null || !data.startsWith(PREFIX) || data.length() > 1048600) throw AiErrors.error("invalid");
        try {
            byte[] raw = Base64.getDecoder().decode(data.substring(PREFIX.length()));
            if (raw.length < 4 || raw.length > MAX_BYTES || (raw[0] & 255) != 255 || (raw[1] & 255) != 216)
                throw new IllegalArgumentException();
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(raw))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw new IllegalArgumentException();
                var reader = readers.next();
                try {
                    if (!"JPEG".equalsIgnoreCase(reader.getFormatName())) throw new IllegalArgumentException();
                    reader.setInput(input, true, true);
                    int width = reader.getWidth(0), height = reader.getHeight(0);
                    if (width < 1 || height < 1 || width > MAX_DIMENSION || height > MAX_DIMENSION)
                        throw new IllegalArgumentException();
                    BufferedImage image = reader.read(0);
                    if (image == null) throw new IllegalArgumentException();
                    // Re-encode only decoded pixels; removes EXIF, trailing data and other metadata.
                    var rgb = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                    var graphics = rgb.createGraphics();
                    try { graphics.drawImage(image, 0, 0, null); } finally { graphics.dispose(); }
                    var out = new ByteArrayOutputStream();
                    try (var output = new MemoryCacheImageOutputStream(out)) {
                        if (!ImageIO.write(rgb, "jpeg", output)) throw new IllegalArgumentException();
                        output.flush();
                    }
                    if (out.size() > MAX_BYTES) throw new IllegalArgumentException();
                    return PREFIX + Base64.getEncoder().encodeToString(out.toByteArray());
                } finally { reader.dispose(); }
            }
        } catch (java.io.IOException | RuntimeException invalid) {
            throw AiErrors.error("invalid");
        }
    }
}
