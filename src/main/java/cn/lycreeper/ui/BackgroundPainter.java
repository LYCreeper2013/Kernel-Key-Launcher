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
    /** stat 结果缓存：paint 每帧都会问路径，磁盘查询本身也占时间 */
    private static String lastQuery;
    private static BufferedImage lastQueryImage;
    private static long lastQueryNanos;

    /**
     * 成品背景缓存：把「源图 + 目标尺寸 + 模式 + 遮罩」算好的画布存下来。
     *
     * <p>窗口每次重绘（hover 动画、页面切换）都会调用 paint，
     * 若不缓存就是每帧把 1920x1080 的图缩放一次，125% 缩放下要 10ms+。</p>
     */
    private static String cachedPaintKey;
    private static BufferedImage cachedPaint;
    /** 缓存对应的源图实例，引用相同才复用，避免 identityHashCode 撞值后画成旧图 */
    private static BufferedImage cachedPaintSource;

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
        // 2 秒内同一路径直接返回，避免绘制线程每帧 stat 磁盘
        long now = System.nanoTime();
        if (path.equals(lastQuery) && now - lastQueryNanos < 2_000_000_000L) {
            return lastQueryImage;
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
            lastQuery = path;
            lastQueryNanos = now;
            lastQueryImage = loaded;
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
        cachedPaintKey = null;
        cachedPaint = null;
        cachedPaintSource = null;
        lastQuery = null;
        lastQueryImage = null;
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
        // 背景每次重绘都会走这里。双三次 1240x780 一次要 30~40ms，
        // 任何动画（hover 渐变、页面切换）都会把帧率拖到个位数。
        // 这里改用双线性（约 1/4 成本），并且下面按尺寸缓存成品位图。
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        if (image == null) {
            g.setColor(backgroundColor);
            g.fillRect(0, 0, w, h);
            return;
        }

        String how = mode == null ? "FILL" : mode.toUpperCase(java.util.Locale.ROOT);

        // 尺寸、模式、遮罩、图都没变时直接用上次画好的成品，整帧只剩一次 drawImage
        String paintKey = System.identityHashCode(image) + "|" + w + "x" + h
                + "|" + how + "|" + dim + "|" + (backgroundColor == null ? 0
                : backgroundColor.getRGB());
        if (paintKey.equals(cachedPaintKey) && cachedPaintSource == image
                && cachedPaint != null
                && cachedPaint.getWidth() == w && cachedPaint.getHeight() == h) {
            g.drawImage(cachedPaint, 0, 0, null);
            return;
        }

        BufferedImage result = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D rg = result.createGraphics();
        rg.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        rg.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        paintTo(rg, w, h, image, how, dim, backgroundColor);
        rg.dispose();
        cachedPaintKey = paintKey;
        cachedPaint = result;
        cachedPaintSource = image;
        g.drawImage(result, 0, 0, null);
    }

    /** 真正画背景的那部分，独立出来给缓存路径复用。 */
    private static void paintTo(Graphics2D g, int w, int h, BufferedImage image,
                                String how, int dim, Color backgroundColor) {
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