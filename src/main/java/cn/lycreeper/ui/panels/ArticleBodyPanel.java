package cn.lycreeper.ui.panels;

import cn.lycreeper.ui.UiKit;
import cn.lycreeper.util.MinecraftNewsService;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import java.awt.Color;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.font.FontRenderContext;
import java.awt.font.LineBreakMeasurer;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.text.AttributedString;
import java.util.List;

/**
 * 完整正文绘制面板。
 *
 * <p>文章很长，逐段创建 Swing 组件会让布局和滚动变得很重；这里用
 * {@link LineBreakMeasurer} 直接绘制换行文本，同时让
 * {@link #getPreferredSize()} 返回完整高度，交给外层页面滚动。</p>
 *
 * <p>从 {@code KnowledgePanel} 中抽出，避免「杂志页业务」和「正文排版」
 * 混在同一个类里；视觉参数与行为保持不变。</p>
 */
final class ArticleBodyPanel extends JPanel {

    private final List<MinecraftNewsService.Block> blocks;
    private final Font headingFont = UiKit.font(Font.BOLD, 17);
    private final Font subheadingFont = UiKit.font(Font.BOLD, 14);
    private final Font bodyFont = UiKit.font(Font.PLAIN, 13);
    private int lastWidth = -1;

    ArticleBodyPanel(List<MinecraftNewsService.Block> blocks) {
        this.blocks = blocks;
        setOpaque(false);
        setAlignmentX(LEFT_ALIGNMENT);
        setBorder(new EmptyBorder(0, 0, 0, 0));
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                if (getWidth() != lastWidth) {
                    lastWidth = getWidth();
                    revalidate();
                    Container parent = getParent();
                    if (parent != null) {
                        SwingUtilities.invokeLater(parent::revalidate);
                    }
                }
            }
        });
    }

    @Override
    public Dimension getPreferredSize() {
        int width = contentWidth();
        return new Dimension(width, layoutHeight(width));
    }

    @Override
    public Dimension getMinimumSize() {
        return new Dimension(0, 0);
    }

    @Override
    public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        int width = contentWidth();
        int x = getInsets().left;
        int y = getInsets().top + 6;
        FontRenderContext frc = new FontRenderContext(null, true, true);

        for (MinecraftNewsService.Block block : blocks) {
            Font font = fontFor(block);
            int lineHeight = lineHeight(font);
            int indent = block.type() == MinecraftNewsService.BlockType.BULLET ? 18 : 0;
            int textWidth = Math.max(40, width - indent);
            y += gapBefore(block);

            if (block.type() == MinecraftNewsService.BlockType.BULLET) {
                g2.setFont(bodyFont);
                g2.setColor(UiKit.PRIMARY);
                FontMetrics bulletMetrics = g2.getFontMetrics();
                g2.drawString("•", x + 2, y + bulletMetrics.getAscent());
            }

            AttributedString attributed = new AttributedString(block.text());
            attributed.addAttribute(TextAttribute.FONT, font);
            LineBreakMeasurer measurer = new LineBreakMeasurer(attributed.getIterator(), frc);
            g2.setColor(colorFor(block));
            while (measurer.getPosition() < block.text().length()) {
                TextLayout layout = measurer.nextLayout(textWidth);
                if (layout == null) {
                    break;
                }
                layout.draw(g2, x + indent, y + layout.getAscent());
                y += lineHeight;
            }
            y += gapAfter(block);
        }
        g2.dispose();
    }

    private int contentWidth() {
        int width = getWidth();
        if (width <= 0 && getParent() != null) {
            width = getParent().getWidth();
        }
        if (width <= 0) {
            width = 900;
        }
        Insets insets = getInsets();
        return Math.max(120, width - insets.left - insets.right);
    }

    private int layoutHeight(int width) {
        int height = getInsets().top + getInsets().bottom + 12;
        for (MinecraftNewsService.Block block : blocks) {
            Font font = fontFor(block);
            int indent = block.type() == MinecraftNewsService.BlockType.BULLET ? 18 : 0;
            int textWidth = Math.max(40, width - indent);
            int lines = countLines(block.text(), font, textWidth);
            height += gapBefore(block) + lines * lineHeight(font) + gapAfter(block);
        }
        return height;
    }

    private int countLines(String text, Font font, int width) {
        AttributedString attributed = new AttributedString(text);
        attributed.addAttribute(TextAttribute.FONT, font);
        LineBreakMeasurer measurer = new LineBreakMeasurer(attributed.getIterator(),
                new FontRenderContext(null, true, true));
        int lines = 0;
        while (measurer.getPosition() < text.length()) {
            TextLayout layout = measurer.nextLayout(width);
            if (layout == null) {
                break;
            }
            lines++;
        }
        return Math.max(1, lines);
    }

    private Font fontFor(MinecraftNewsService.Block block) {
        if (block.type() != MinecraftNewsService.BlockType.HEADING) {
            return bodyFont;
        }
        return block.level() <= 2 ? headingFont : subheadingFont;
    }

    private Color colorFor(MinecraftNewsService.Block block) {
        return block.type() == MinecraftNewsService.BlockType.HEADING
                ? UiKit.PRIMARY_DARK : UiKit.TEXT;
    }

    private int lineHeight(Font font) {
        return Math.max(font.getSize() + 8, 20);
    }

    private int gapBefore(MinecraftNewsService.Block block) {
        if (block.type() != MinecraftNewsService.BlockType.HEADING) {
            return block.type() == MinecraftNewsService.BlockType.BULLET ? 1 : 3;
        }
        return block.level() <= 2 ? 18 : 12;
    }

    private int gapAfter(MinecraftNewsService.Block block) {
        if (block.type() != MinecraftNewsService.BlockType.HEADING) {
            return block.type() == MinecraftNewsService.BlockType.BULLET ? 2 : 7;
        }
        return block.level() <= 2 ? 7 : 4;
    }
}
