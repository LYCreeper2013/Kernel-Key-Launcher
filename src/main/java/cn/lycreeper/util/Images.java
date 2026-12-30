package cn.lycreeper.util;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 图片解码统一入口。
 *
 * <p>JDK 自带的 ImageIO 只认 png / jpg / gif / bmp，而 Modrinth 与麦块的
 * 图标现在大量是 WebP，直接 {@code ImageIO.read} 会返回 null，表现为
 * 「只有个别图标能显示」。这里先走默认 read，失败后再按 ImageIO 的
 * reader 列表逐个尝试，工程里带了 TwelveMonkeys 的 WebP 插件即可解出。</p>
 */
public final class Images {

    /** Modrinth 缩略图：https://cdn.modrinth.com/data/<项目ID>/<hash>_96.webp */
    private static final Pattern MODRINTH_ICON =
            Pattern.compile("^https?://cdn\\.modrinth\\.com/data/([A-Za-z0-9]+)/[^/]+$");

    private Images() {
    }

    /** 解码一段图片字节；格式不支持或数据损坏时返回 null。 */
    public static BufferedImage decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        BufferedImage image = readFully(bytes);
        if (image != null) {
            return image;
        }
        // 默认 read 解不出来的格式（例如 WebP），显式遍历 ImageIO 的 reader
        try (ImageInputStream in = ImageIO.createImageInputStream(
                new ByteArrayInputStream(bytes))) {
            if (in == null) {
                return null;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            while (readers.hasNext()) {
                ImageReader reader = readers.next();
                try {
                    reader.setInput(in, true, true);
                    return reader.read(0);
                } catch (IOException | RuntimeException ignored) {
                    // 换下一个 reader
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // 走不通就当解码失败
        }
        return null;
    }

    /** 从输入流解码，调用方负责关闭流。 */
    public static BufferedImage decode(InputStream stream) {
        if (stream == null) {
            return null;
        }
        try {
            return decode(stream.readAllBytes());
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static BufferedImage readFully(byte[] bytes) {
        try {
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * 解码失败时的备选地址。
     *
     * <p>Modrinth 缩略图是 {@code /data/<ID>/<hash>_96.webp}，而项目历史上
     * 传的 {@code /data/<ID>/icon.png} 往往还在；WebP 插件缺失时靠它兜底。
     * 其它地址返回 null。</p>
     */
    public static String fallbackIconUrl(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        Matcher matcher = MODRINTH_ICON.matcher(url.trim());
        if (!matcher.matches()) {
            return null;
        }
        String projectId = matcher.group(1);
        String fallback = "https://cdn.modrinth.com/data/" + projectId + "/icon.png";
        return fallback.equals(url) ? null : fallback;
    }
}
