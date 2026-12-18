package cn.lccuc.browser;

import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.IIOImage;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

/** Encode once per requested tier. Every viewer sees the same captured browser instant. */
public final class FrameTranscoder {
    public static Map<BrowserQuality, byte[]> encode(byte[] jpeg, Set<BrowserQuality> tiers) throws IOException {
        if (tiers.size() == 1 && tiers.contains(BrowserQuality.HIGH) && jpeg.length <= 240000) {
            return Map.of(BrowserQuality.HIGH, jpeg);
        }
        BufferedImage source = ImageIO.read(new ByteArrayInputStream(jpeg));
        if (source == null || source.getWidth() > 1280 || source.getHeight() > 720) throw new IOException("无效浏览器画面");
        Map<BrowserQuality, byte[]> result = new EnumMap<>(BrowserQuality.class);
        for (BrowserQuality tier : tiers) {
            if (tier == BrowserQuality.HIGH && jpeg.length <= 240000) { result.put(tier, jpeg); continue; }
            double scale = Math.min(1, Math.min((double)tier.width / source.getWidth(), (double)tier.height / source.getHeight()));
            BufferedImage image = new BufferedImage(Math.max(1, (int)(source.getWidth() * scale)), Math.max(1, (int)(source.getHeight() * scale)), BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics();
            try {
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                graphics.drawImage(source, 0, 0, image.getWidth(), image.getHeight(), null);
            } finally { graphics.dispose(); }
            byte[] bytes = compress(image, tier.jpeg / 100f);
            if (bytes.length > 240000) bytes = compress(image, .25f);
            if (bytes.length > 240000) throw new IOException("画面超过传输上限");
            result.put(tier, bytes);
        }
        return result;
    }
    private static byte[] compress(BufferedImage image, float quality) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (var output = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(output);
            var params = writer.getDefaultWriteParam();
            params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            params.setCompressionQuality(quality);
            writer.write(null, new IIOImage(image, null, null), params);
        } finally { writer.dispose(); }
        return bytes.toByteArray();
    }
    private FrameTranscoder() { }
}
