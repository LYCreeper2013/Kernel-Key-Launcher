package cn.lycreeper.ui;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 窗口背景图：按配置的铺法画图，再叠一层暗色遮罩。
 */
public final class BackgroundPainter {

    /** 图片按路径缓存，配置没变就不重复读盘 */
    private static Path cachedPath;
    private static long cachedModified;
    private static BufferedImage cachedImage;

    private BackgroundPainter() {
    }

    /** 读图并缓存；文件不存在或读不出来返回 null */
    public static synchronized BufferedImage image(Path path) {
        return image(path == null ? null : path.toString());
    }

    /** 读图并缓存；文件不存在或读不出来返回 null */
    public static synchronized BufferedImage image(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        Path file;
        try {
            file = Path.of(path);
        } catch (RuntimeException e) {
            return null;
        }
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            long modified = Files.getLastModifiedTime(file).toMillis();
            if (cachedImage != null && file.equals(cachedPath) && modified == cachedModified) {
                return cachedImage;
            }
            BufferedImage loaded = ImageIO.read(file.toFile());
            if (loaded == null) {
                return null;
            }
            cachedPath = file;
            cachedModified = modified;
            cachedImage = loaded;
            return loaded;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** 丢掉缓存，换了图之后调用 */
    public static synchronized void invalidate() {
        cachedPath = null;
        cachedImage = null;
        cachedModified = 0L;
    }

    /**
     * 在 (0,0,w,h) 里画背景。
     *
     * @param mode FILL 铺满裁切 / FIT 完整显示 / TILE 平铺 / CENTER 居中原始大小
     * @param dim  遮罩浓度 0~80
     */
    public static void paint(Graphics2D g, int w, int h, BufferedImage image,
                             String mode, int dim, Color backgroundColor) {
        if (w <= 0 || h <= 0) {
            return;
        }
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        if (image == null) {
            g.setColor(backgroundColor);
            g.fillRect(0, 0, w, h);
            return;
        }

        String how = mode == null ? "FILL" : mode.toUpperCase(java.util.Locale.ROOT);
        switch (how) {
            case "FIT" -> {
                g.setColor(backgroundColor);
                g.fillRect(0, 0, w, h);
                double scale = Math.min((double) w / image.getWidth(), (double) h / image.getHeight());
                int dw = Math.max(1, (int) Math.round(image.getWidth() * scale));
                int dh = Math.max(1, (int) Math.round(image.getHeight() * scale));
                g.drawImage(image, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
            }
            case "TILE" -> {
                g.setColor(backgroundColor);
                g.fillRect(0, 0, w, h);
                for (int y = 0; y < h; y += image.getHeight()) {
                    for (int x = 0; x < w; x += image.getWidth()) {
                        g.drawImage(image, x, y, null);
                    }
                }
            }
            case "CENTER" -> {
                g.setColor(backgroundColor);
                g.fillRect(0, 0, w, h);
                g.drawImage(image, (w - image.getWidth()) / 2,
                        (h - image.getHeight()) / 2, null);
            }
            default -> {
                // FILL：等比放大到覆盖整块再居中裁切
                double scale = Math.max((double) w / image.getWidth(), (double) h / image.getHeight());
                int dw = Math.max(1, (int) Math.round(image.getWidth() * scale));
                int dh = Math.max(1, (int) Math.round(image.getHeight() * scale));
                g.drawImage(image, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
            }
        }

        int alpha = Math.max(0, Math.min(80, dim));
        if (alpha > 0) {
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha / 100f));
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, w, h);
            g.setComposite(AlphaComposite.SrcOver);
        }
    }
}