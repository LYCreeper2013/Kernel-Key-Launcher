package cn.lycreeper.ui.panels;

import cn.lycreeper.ui.UiKit;
import cn.lycreeper.util.ArticleTranslationService;
import cn.lycreeper.util.MinecraftNewsService;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.net.URI;
import java.util.List;

/**
 * 「杂志」页：从 Minecraft.net 获取最新 Java 版快照文章，并保留原版生存知识入口。
 *
 * <p>文章地址由 Mojang 版本清单中的最新快照号生成，例如
 * {@code 26.4-snapshot-5 → minecraft-26-4-snapshot-5}。网络请求在
 * {@link SwingWorker} 后台线程执行，不阻塞 EDT。</p>
 */
public class KnowledgePanel extends JPanel {

    private JPanel contentPanel;
    private JScrollPane pageScroll;
    private JPanel newsBody;
    private JButton refreshNewsButton;
    private JButton openArticleButton;
    private SwingWorker<MinecraftNewsService.Article, Void> newsWorker;
    private MinecraftNewsService.Article currentArticle;

    public KnowledgePanel() {
        setLayout(new BorderLayout());
        setBackground(UiKit.BG);
        setBorder(new EmptyBorder(12, 12, 12, 4));

        contentPanel = createContentPanel();
        pageScroll = new JScrollPane(contentPanel);
        UiKit.styleScrollPane(pageScroll);
        pageScroll.getViewport().setBackground(UiKit.BG);
        add(pageScroll, BorderLayout.CENTER);

        // CardLayout 切换页面时，隐藏期间的高度变化可能让视口停在中部；
        // 页面显示时回到顶部，保证「杂志」标题与刷新按钮可见。
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentShown(ComponentEvent e) {
                resetScrollToTop();
            }
        });

        loadNews(false);
    }

    private JPanel createContentPanel() {
        JPanel panel = new ScrollablePanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBackground(UiKit.BG);
        panel.setBorder(new EmptyBorder(0, 0, 10, 0));

        panel.add(UiKit.pageHeader("杂志",
                "获取 Minecraft 最新版本资讯，以及原版生存的实用资料"));

        panel.add(createNewsCard());
        panel.add(Box.createVerticalStrut(12));

        panel.add(Box.createVerticalStrut(12));
        panel.add(createLinksSection());

        return panel;
    }

    private JPanel createCardPanel(String title) {
        JPanel card = UiKit.card(title);
        card.setAlignmentX(LEFT_ALIGNMENT);
        return card;
    }

    private void lockCardHeight(JPanel card) {
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, card.getPreferredSize().height));
    }

    // ========== 最新版本资讯 ==========

    private JPanel createNewsCard() {
        JPanel card = UiKit.card();
        card.setAlignmentX(LEFT_ALIGNMENT);

        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.setOpaque(false);
        header.setAlignmentX(LEFT_ALIGNMENT);
        header.add(UiKit.sectionHeader("最新版本资讯"), BorderLayout.WEST);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);

        openArticleButton = UiKit.smallButton("查看原文", UiKit.PRIMARY);
        openArticleButton.setPreferredSize(new Dimension(90, UiKit.CONTROL_HEIGHT));
        openArticleButton.setEnabled(false);
        openArticleButton.setToolTipText("在浏览器中打开 Minecraft.net 完整文章");
        openArticleButton.addActionListener(e -> openCurrentArticle());

        refreshNewsButton = UiKit.smallSecondaryButton("刷新");
        refreshNewsButton.setPreferredSize(new Dimension(64, UiKit.CONTROL_HEIGHT));
        refreshNewsButton.setToolTipText("重新获取最新版本资讯");
        refreshNewsButton.addActionListener(e -> loadNews(true));

        actions.add(openArticleButton);
        actions.add(refreshNewsButton);
        header.add(actions, BorderLayout.EAST);
        header.setMaximumSize(new Dimension(Integer.MAX_VALUE, header.getPreferredSize().height));

        card.add(header);
        card.add(Box.createVerticalStrut(10));

        newsBody = new JPanel();
        newsBody.setOpaque(false);
        newsBody.setLayout(new BoxLayout(newsBody, BoxLayout.Y_AXIS));
        newsBody.setAlignmentX(LEFT_ALIGNMENT);
        newsBody.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        newsBody.add(createLoadingPanel());
        card.add(newsBody);

        return card;
    }

    private void loadNews(boolean force) {
        if (newsWorker != null && !newsWorker.isDone()) {
            return;
        }
        refreshNewsButton.setEnabled(false);
        openArticleButton.setEnabled(false);
        showLoading();

        newsWorker = new SwingWorker<>() {
            @Override
            protected MinecraftNewsService.Article doInBackground() throws Exception {
                MinecraftNewsService.Article article = MinecraftNewsService.fetchLatest(force);
                return ArticleTranslationService.translate(article);
            }

            @Override
            protected void done() {
                refreshNewsButton.setEnabled(true);
                try {
                    MinecraftNewsService.Article article = get();
                    currentArticle = article;
                    openArticleButton.setEnabled(true);
                    showArticle(article);
                } catch (Exception e) {
                    showError(rootMessage(e));
                }
            }
        };
        newsWorker.execute();
    }

    private JPanel createLoadingPanel() {
        JPanel panel = createStatePanel(160);
        JPanel center = new JPanel();
        center.setOpaque(false);
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));

        JProgressBar progressBar = new JProgressBar();
        progressBar.setIndeterminate(true);
        progressBar.setStringPainted(false);
        progressBar.setUI(new UiKit.FlatProgressBarUI());
        progressBar.setPreferredSize(new Dimension(190, 8));
        progressBar.setMaximumSize(new Dimension(190, 8));
        progressBar.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel label = new JLabel("正在从 Minecraft.net 获取并翻译最新版本资讯…");
        label.setFont(UiKit.SMALL_FONT);
        label.setForeground(UiKit.MUTED);
        label.setAlignmentX(Component.CENTER_ALIGNMENT);

        center.add(progressBar);
        center.add(Box.createVerticalStrut(12));
        center.add(label);
        panel.add(center);
        return panel;
    }

    private void showLoading() {
        replaceNewsBody(createLoadingPanel());
    }

    private void showError(String message) {
        JPanel panel = createStatePanel(170);
        JPanel center = new JPanel();
        center.setOpaque(false);
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));

        JLabel iconLabel = new JLabel("!");
        iconLabel.setFont(UiKit.font(Font.BOLD, 26));
        iconLabel.setForeground(UiKit.DANGER);
        iconLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel titleLabel = new JLabel("资讯加载失败");
        titleLabel.setFont(UiKit.TITLE_FONT);
        titleLabel.setForeground(UiKit.TEXT_SECONDARY);
        titleLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel detailLabel = new JLabel("<html><div style='width:620px;text-align:center'>"
                + escapeHtml(message) + "</div></html>");
        detailLabel.setFont(UiKit.SMALL_FONT);
        detailLabel.setForeground(UiKit.MUTED);
        detailLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        JButton retryButton = UiKit.smallSecondaryButton("重试");
        retryButton.setAlignmentX(Component.CENTER_ALIGNMENT);
        retryButton.addActionListener(e -> loadNews(true));

        center.add(iconLabel);
        center.add(Box.createVerticalStrut(5));
        center.add(titleLabel);
        center.add(Box.createVerticalStrut(5));
        center.add(detailLabel);
        center.add(Box.createVerticalStrut(10));
        center.add(retryButton);
        panel.add(center);

        replaceNewsBody(panel);
    }

    private void showArticle(MinecraftNewsService.Article article) {
        JPanel panel = new JPanel();
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setAlignmentX(LEFT_ALIGNMENT);

        panel.add(new ArticleHeroPanel(article.image()));
        panel.add(Box.createVerticalStrut(14));

        JPanel info = new JPanel();
        info.setOpaque(false);
        info.setLayout(new BoxLayout(info, BoxLayout.Y_AXIS));
        info.setAlignmentX(LEFT_ALIGNMENT);
        info.setBorder(new EmptyBorder(0, 2, 0, 2));

        JLabel titleLabel = new JLabel(article.title());
        titleLabel.setFont(UiKit.font(Font.BOLD, 22));
        titleLabel.setForeground(UiKit.TEXT);
        titleLabel.setAlignmentX(LEFT_ALIGNMENT);

        JPanel metaRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        metaRow.setOpaque(false);
        metaRow.setAlignmentX(LEFT_ALIGNMENT);

        JLabel typePill = UiKit.pill(article.versionType(), Color.WHITE, UiKit.PRIMARY);
        typePill.setFont(UiKit.TINY_FONT);
        JLabel versionPill = UiKit.pill(article.versionId(), UiKit.PRIMARY_DARK, UiKit.PRIMARY_PALE);
        versionPill.setFont(UiKit.TINY_FONT);
        metaRow.add(typePill);
        metaRow.add(versionPill);
        if (article.translated()) {
            JLabel translatedPill = UiKit.pill("机翻", UiKit.MUTED, UiKit.SURFACE_SOFT);
            translatedPill.setFont(UiKit.TINY_FONT);
            metaRow.add(translatedPill);
        }

        if (!article.published().isBlank()) {
            JLabel dateLabel = new JLabel("发布于 " + article.published());
            dateLabel.setFont(UiKit.SMALL_FONT);
            dateLabel.setForeground(UiKit.MUTED);
            metaRow.add(dateLabel);
        }
        if (!article.category().isBlank()) {
            JLabel categoryLabel = new JLabel("· " + article.category());
            categoryLabel.setFont(UiKit.SMALL_FONT);
            categoryLabel.setForeground(UiKit.MUTED);
            metaRow.add(categoryLabel);
        }
        metaRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, metaRow.getPreferredSize().height));

        info.add(titleLabel);
        info.add(Box.createVerticalStrut(7));
        info.add(metaRow);

        if (!article.subtitle().isBlank()) {
            JLabel subtitleLabel = new JLabel(article.subtitle());
            subtitleLabel.setFont(UiKit.SMALL_FONT);
            subtitleLabel.setForeground(UiKit.TEXT_SECONDARY);
            subtitleLabel.setAlignmentX(LEFT_ALIGNMENT);
            info.add(Box.createVerticalStrut(5));
            info.add(subtitleLabel);
        }

        info.add(Box.createVerticalStrut(14));

        JLabel contentHeading = new JLabel("完整更新内容");
        contentHeading.setFont(UiKit.BOLD_FONT);
        contentHeading.setForeground(UiKit.PRIMARY_DARK);
        contentHeading.setAlignmentX(LEFT_ALIGNMENT);
        info.add(contentHeading);
        info.add(Box.createVerticalStrut(8));

        List<MinecraftNewsService.Block> blocks = article.blocks();
        if (blocks.isEmpty() && !article.intro().isBlank()) {
            blocks = List.of(new MinecraftNewsService.Block(
                    MinecraftNewsService.BlockType.PARAGRAPH, 0, article.intro()));
        }
        ArticleBodyPanel bodyPanel = new ArticleBodyPanel(blocks);
        info.add(bodyPanel);
        info.add(Box.createVerticalStrut(14));

        JPanel actionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actionRow.setOpaque(false);
        actionRow.setAlignmentX(LEFT_ALIGNMENT);

        JButton readButton = UiKit.smallButton("查看原文（含图片与视频）", UiKit.PRIMARY);
        readButton.setPreferredSize(new Dimension(190, 32));
        readButton.setFocusable(false);
        readButton.addActionListener(e -> openCurrentArticle());

        JLabel sourceLabel = new JLabel(article.translated()
                ? "完整文字内容来自 Minecraft.net，正文由机器翻译"
                : "完整文字内容来自 Minecraft.net，按原文展示");
        sourceLabel.setFont(UiKit.TINY_FONT);
        sourceLabel.setForeground(UiKit.MUTED);
        if (article.translated()) {
            sourceLabel.setToolTipText("机器翻译可能存在误差，可点击左侧按钮查看英文原文。");
        }

        actionRow.add(readButton);
        actionRow.add(sourceLabel);
        actionRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, actionRow.getPreferredSize().height));
        info.add(actionRow);

        panel.add(info);
        replaceNewsBody(panel);
    }

    private void replaceNewsBody(JPanel panel) {
        newsBody.removeAll();
        newsBody.add(panel);
        newsBody.revalidate();
        newsBody.repaint();
        contentPanel.revalidate();
        contentPanel.repaint();
        resetScrollToTop();
    }

    /**
     * 文章加载完成后，Swing 可能因为焦点或首次布局把视口推向中部。
     * 这里连续两次归零（立即 + 延迟），确保用户先看到页头和标题。
     */
    private void resetScrollToTop() {
        SwingUtilities.invokeLater(() -> {
            setScrollToTop();
            Timer timer = new Timer(180, e -> setScrollToTop());
            timer.setRepeats(false);
            timer.start();
        });
    }

    private void setScrollToTop() {
        if (pageScroll == null) {
            return;
        }
        pageScroll.getVerticalScrollBar().setValue(0);
        pageScroll.getViewport().setViewPosition(new Point(0, 0));
    }

    private JPanel createStatePanel(int height) {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setOpaque(false);
        panel.setAlignmentX(LEFT_ALIGNMENT);
        panel.setPreferredSize(new Dimension(0, height));
        panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
        return panel;
    }

    private void openCurrentArticle() {
        if (currentArticle != null && currentArticle.url() != null) {
            openLink(currentArticle.url());
        }
    }

    private static String rootMessage(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String message = cause.getMessage();
        return message == null || message.isBlank()
                ? cause.getClass().getSimpleName() : message;
    }

    // ========== 核心知识 ==========



    private JPanel createInfoCard(String title, String htmlContent) {
        UiKit.RoundedPanel box = new UiKit.RoundedPanel(UiKit.SURFACE_SOFT, 10);
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        box.setBorder(new EmptyBorder(12, 14, 12, 14));

        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(UiKit.BOLD_FONT);
        titleLabel.setForeground(UiKit.PRIMARY_DARK);
        titleLabel.setAlignmentX(LEFT_ALIGNMENT);

        JLabel contentLabel = new JLabel("<html>" + htmlContent + "</html>");
        contentLabel.setFont(UiKit.SMALL_FONT);
        contentLabel.setForeground(UiKit.TEXT_SECONDARY);
        contentLabel.setAlignmentX(LEFT_ALIGNMENT);

        box.add(titleLabel);
        box.add(Box.createVerticalStrut(5));
        box.add(contentLabel);
        return box;
    }

    // ========== 新手技巧 ==========



    private JPanel createLinksSection() {
        JPanel card = createCardPanel("更多资源");

        JPanel linksPanel = new JPanel(new GridLayout(2, 3, 10, 10));
        linksPanel.setOpaque(false);
        linksPanel.setAlignmentX(LEFT_ALIGNMENT);

        linksPanel.add(createLinkButton("MC百科", "中文 Mod 百科", "https://www.mcmod.cn"));
        linksPanel.add(createLinkButton("Minecraft Wiki", "官方维基百科", "https://minecraft.wiki"));
        linksPanel.add(createLinkButton("Minecraft 官网", "官方网站", "https://www.minecraft.net"));
        linksPanel.add(createLinkButton("Modrinth", "现代 Mod 平台", "https://modrinth.com"));
        linksPanel.add(createLinkButton("CurseForge", "Mod 资源平台", "https://www.curseforge.com/minecraft"));
        linksPanel.add(createLinkButton("PCL2", "Plain Craft Launcher", "https://github.com/Meloong-Git/PCL"));

        card.add(linksPanel);
        lockCardHeight(card);
        return card;
    }

    private JButton createLinkButton(String title, String subtitle, String url) {
        String html = "<html><center><font color='#1370F3'><b>" + escapeHtml(title)
                + "</b></font><br><font color='#737373' size='2'>" + escapeHtml(subtitle)
                + "</font></center></html>";
        UiKit.RoundedButton button = new UiKit.RoundedButton(html, UiKit.SURFACE_SOFT,
                UiKit.TEXT, UiKit.PRIMARY_PALE, UiKit.BORDER, 10, UiKit.SMALL_FONT, 8, 10);
        button.setHorizontalAlignment(SwingConstants.CENTER);
        button.setVerticalAlignment(SwingConstants.CENTER);
        button.setPreferredSize(new Dimension(0, 58));
        button.setToolTipText(url);
        button.addActionListener(e -> openLink(url));
        return button;
    }

    private void openLink(String url) {
        try {
            if (!Desktop.isDesktopSupported()
                    || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                throw new UnsupportedOperationException("当前系统不支持打开浏览器");
            }
            Desktop.getDesktop().browse(new URI(url));
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this,
                    "无法打开链接：\n" + url + "\n\n" + e.getMessage(),
                    "打开失败", JOptionPane.WARNING_MESSAGE);
        }
    }

    private static String escapeHtml(String value) {
        return value == null ? "" : value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    /** 内容随滚动视口宽度伸展。 */
    private static final class ScrollablePanel extends JPanel implements Scrollable {
        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 18;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(60, visibleRect.height - 40);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }
}
