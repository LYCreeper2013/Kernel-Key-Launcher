package cn.lycreeper.ui.panels;

import cn.lycreeper.ui.UiKit;

import javax.swing.ImageIcon;
import javax.swing.JPanel;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;

/** 杂志页头图：等比裁剪填充，没图就用 Logo */
final class ArticleHeroPanel extends JPanel {

    private final BufferedImage image;
    private final ImageIcon fallbackIcon;

    ArticleHeroPanel(BufferedImage image) {
        this.image = image;
        this.fallbackIcon = image == null ? UiKit.imageIcon("/Minecraft.png", 96, 14) : null;
        setOpaque(false);
        setAlignmentX(LEFT_ALIGNMENT);
        setPreferredSize(new Dimension(0, 210));
        setMinimumSize(new Dimension(0, 210));
        setMaximumSize(new Dimension(Integer.MAX_VALUE, 210));
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

        int width = getWidth();
        int height = getHeight();
        RoundRectangle2D bounds = new RoundRectangle2D.Float(
                0.5f, 0.5f, width - 1f, height - 1f, 14, 14);
        g2.setClip(bounds);

        if (image != null) {
            double scale = Math.max(width / (double) image.getWidth(),
                    height / (double) image.getHeight());
            int drawWidth = (int) Math.ceil(image.getWidth() * scale);
            int drawHeight = (int) Math.ceil(image.getHeight() * scale);
            int x = (width - drawWidth) / 2;
            int y = (height - drawHeight) / 2;
            g2.drawImage(image, x, y, drawWidth, drawHeight, null);
        } else {
            g2.setColor(UiKit.PRIMARY_PALE);
            g2.fill(bounds);
            if (fallbackIcon != null) {
                int x = (width - fallbackIcon.getIconWidth()) / 2;
                int y = (height - fallbackIcon.getIconHeight()) / 2;
                fallbackIcon.paintIcon(this, g2, x, y);
            } else {
                g2.setColor(UiKit.PRIMARY_DARK);
                g2.setFont(UiKit.HEADING_FONT);
                String text = "Minecraft";
                FontMetrics metrics = g2.getFontMetrics();
                g2.drawString(text, (width - metrics.stringWidth(text)) / 2,
                        (height + metrics.getAscent()) / 2);
            }
        }

        g2.setClip(null);
        g2.setColor(UiKit.BORDER);
        g2.draw(bounds);
        g2.dispose();
    }
}
