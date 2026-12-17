package io.dataease.ai.scene.report;

import io.dataease.ai.support.AiErrors;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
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
        return prepare(data).jpeg();
    }

    /** Transient data only. The hint is derived from pixels, never OCR, filenames or embedded metadata. */
    public record Reference(String jpeg, String colors) {
        @Override public String toString() { return "Reference[redacted]"; }
    }

    public static Reference prepare(String data) {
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
                    return new Reference(PREFIX + Base64.getEncoder().encodeToString(out.toByteArray()), sample(rgb));
                } finally { reader.dispose(); }
            }
        } catch (java.io.IOException | RuntimeException invalid) {
            throw AiErrors.error("invalid");
        }
    }

    // At most 9,216 samples. Merge nearby JPEG colors into 4-bit buckets and report their means.
    private static final class Bucket {
        int count, red, green, blue;
        void add(int rgb) {
            count++;
            red += (rgb >> 16) & 255;
            green += (rgb >> 8) & 255;
            blue += rgb & 255;
        }
        int rgb() { return ((red / count) << 16) | ((green / count) << 8) | (blue / count); }
        String hex() { return String.format(Locale.ROOT, "#%06X", rgb()); }
    }

    private static final Comparator<Bucket> FREQUENCY =
            Comparator.<Bucket>comparingInt(b -> b.count).reversed().thenComparingInt(Bucket::rgb);

    private static int distance(int a, int b) {
        int r = (a >> 16) - (b >> 16);
        int g = ((a >> 8) & 255) - ((b >> 8) & 255);
        int blue = (a & 255) - (b & 255);
        return r*r + g*g + blue*blue;
    }

    static String sample(BufferedImage image) {
        int w = image.getWidth(), h = image.getHeight();
        int nx = Math.min(w, 128), ny = Math.min(h, 72);
        var area = new HashMap<Integer,Bucket>();
        var edge = new HashMap<Integer,Bucket>();
        for (int y = 0; y < ny; y++) for (int x = 0; x < nx; x++) {
            int rgb = image.getRGB(x * (w - 1) / Math.max(1, nx - 1), y * (h - 1) / Math.max(1, ny - 1));
            int key = rgb & 0xf0f0f0;
            area.computeIfAbsent(key, ignored -> new Bucket()).add(rgb);
            if (x == 0 || y == 0 || x == nx - 1 || y == ny - 1)
                edge.computeIfAbsent(key, ignored -> new Bucket()).add(rgb);
        }
        var background = edge.values().stream().min(FREQUENCY).orElseThrow();
        var ranked = area.values().stream().sorted(FREQUENCY).toList();
        var panel = ranked.getFirst();
        var accents = new ArrayList<Bucket>();
        for (var color : ranked) {
            if (color.count < Math.max(2, nx * ny / 1000)) break;
            int rgb = color.rgb(), r = rgb >> 16, g = (rgb >> 8) & 255, b = rgb & 255;
            if (Math.max(r, Math.max(g,b)) - Math.min(r, Math.min(g,b)) < 45
                    || distance(rgb, background.rgb()) < 1600 || distance(rgb, panel.rgb()) < 1600
                    || accents.stream().anyMatch(a -> distance(a.rgb(), rgb) < 1600)) continue;
            accents.add(color);
            if (accents.size() == 8) break;
        }
        return "Edge mode " + background.hex() + ", area mode " + panel.hex()
                + ", accent candidates " + accents.stream().map(Bucket::hex).toList();
    }
}
