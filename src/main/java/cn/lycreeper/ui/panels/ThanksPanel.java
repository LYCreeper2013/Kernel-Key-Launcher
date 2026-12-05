package cn.lycreeper.ui.panels;

import cn.lycreeper.ui.UiKit;

import javax.swing.*;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.MatteBorder;
import java.awt.*;
import java.net.URI;

/**
 * 「鸣谢」页：开发者、开源项目与特别感谢。
 */
public class ThanksPanel extends JPanel {

    public ThanksPanel() {
        setLayout(new BorderLayout());
        setBackground(UiKit.BG);
        setBorder(new EmptyBorder(12, 12, 12, 4));

        JScrollPane scrollPane = new JScrollPane(createContentPanel());
        UiKit.styleScrollPane(scrollPane);
        scrollPane.getViewport().setBackground(UiKit.BG);
        add(scrollPane, BorderLayout.CENTER);
    }

    private JPanel createContentPanel() {
        JPanel panel = new ScrollablePanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBackground(UiKit.BG);
        panel.setBorder(new EmptyBorder(0, 0, 10, 0));

        panel.add(UiKit.pageHeader("鸣谢", "感谢所有为 KKMCL 做出贡献的个人和项目"));
        panel.add(createProjectCard());
        panel.add(Box.createVerticalStrut(12));
        panel.add(createDeveloperCard());
        panel.add(Box.createVerticalStrut(12));
        panel.add(createOpenSourceCard());
        panel.add(Box.createVerticalStrut(12));
        panel.add(createSpecialThanksCard());
        panel.add(Box.createVerticalStrut(18));
        panel.add(createCopyrightSection());
        panel.add(Box.createVerticalGlue());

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

    // ========== 核心开发者 ==========

    private JPanel createDeveloperCard() {
        JPanel card = createCardPanel("核心开发者");

        UiKit.RoundedPanel devPanel = new UiKit.RoundedPanel(UiKit.PRIMARY_PALE, 12);
        devPanel.setLayout(new BorderLayout(16, 0));
        devPanel.setBorder(new EmptyBorder(14, 16, 14, 16));
        devPanel.setAlignmentX(LEFT_ALIGNMENT);

        JPanel avatarWrapper = new JPanel(new GridBagLayout());
        avatarWrapper.setOpaque(false);
        avatarWrapper.setPreferredSize(new Dimension(80, 80));
        JLabel avatarLabel = new JLabel();
        avatarLabel.setHorizontalAlignment(SwingConstants.CENTER);
        avatarLabel.setVerticalAlignment(SwingConstants.CENTER);
        avatarLabel.setPreferredSize(new Dimension(76, 76));
        ImageIcon avatar = UiKit.imageIcon("/LYCreeper.png", 70, 14);
        if (avatar != null) {
            avatarLabel.setIcon(avatar);
        } else {
            avatarLabel.setText("L");
            avatarLabel.setFont(UiKit.font(Font.BOLD, 30));
            avatarLabel.setForeground(UiKit.PRIMARY_DARK);
        }
        avatarLabel.setBorder(new CompoundBorder(
                new UiKit.RoundedBorder(UiKit.PRIMARY_SOFT, 14, 2),
                new EmptyBorder(2, 2, 2, 2)));
        avatarWrapper.add(avatarLabel);

        JPanel infoPanel = new JPanel();
        infoPanel.setOpaque(false);
        infoPanel.setLayout(new BoxLayout(infoPanel, BoxLayout.Y_AXIS));

        JLabel nameLabel = new JLabel("LYCreeper");
        nameLabel.setFont(UiKit.font(Font.BOLD, 18));
        nameLabel.setForeground(UiKit.TEXT);
        nameLabel.setAlignmentX(LEFT_ALIGNMENT);

        JLabel roleLabel = new JLabel("核心开发 · 架构设计 · 项目维护");
        roleLabel.setFont(UiKit.LABEL_FONT);
        roleLabel.setForeground(UiKit.TEXT_SECONDARY);
        roleLabel.setAlignmentX(LEFT_ALIGNMENT);

        JPanel tagPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        tagPanel.setOpaque(false);
        tagPanel.setAlignmentX(LEFT_ALIGNMENT);

        String[] tags = {"Java", "Swing", "Minecraft", "Modrinth API"};
        Color[] tagColors = {
                UiKit.DARK,
                UiKit.PRIMARY_DARK,
                UiKit.SUCCESS_DARK,
                UiKit.TEXT_SECONDARY
        };
        for (int i = 0; i < tags.length; i++) {
            Color color = tagColors[i % tagColors.length];
            JLabel tagLabel = UiKit.pill(tags[i], color, Color.WHITE);
            tagLabel.setFont(UiKit.TINY_FONT);
            tagLabel.setBorder(new CompoundBorder(
                    new UiKit.RoundedBorder(UiKit.mix(color, Color.WHITE, 0.72f), 10),
                    new EmptyBorder(2, 8, 2, 8)));
            tagPanel.add(tagLabel);
        }

        // 「金币！！！」打赏按钮：加入 tagPanel 才会显示
        JButton goldButton = UiKit.smallButton("金币！！！", UiKit.PRIMARY);
        String goldUrl = "https://ifdian.net/a/LYCreeper";
        goldButton.setToolTipText(goldUrl);
        goldButton.addActionListener(e -> openUrl(goldUrl));
        tagPanel.add(goldButton);

        infoPanel.add(nameLabel);
        infoPanel.add(Box.createVerticalStrut(3));
        infoPanel.add(roleLabel);
        infoPanel.add(Box.createVerticalStrut(6));
        infoPanel.add(tagPanel);

        devPanel.add(avatarWrapper, BorderLayout.WEST);
        devPanel.add(infoPanel, BorderLayout.CENTER);

        card.add(devPanel);

        // 内容加完之后，再按实际首选高度锁定（避免按钮被裁掉）
        int devHeight = Math.max(104, devPanel.getPreferredSize().height);
        devPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, devHeight));

        lockCardHeight(card);
        return card;
    }

    // ========== 项目主页 ==========

    /** 项目主页和问题反馈入口，点了直接开浏览器 */
    private JPanel createProjectCard() {
        JPanel card = createCardPanel("项目主页");

        card.add(createLinkRow("GitHub 仓库",
                "https://github.com/LYCreeper2013/Kernel-Key-Launcher",
                UiKit.DARK, "/Github.png"));
        card.add(Box.createVerticalStrut(7));
        card.add(createLinkRow("问题反馈 / Issues",
                "https://github.com/LYCreeper2013/Kernel-Key-Launcher/issues",
                UiKit.PRIMARY_DARK, "/Github.png"));

        lockCardHeight(card);
        return card;
    }

    private JPanel createLinkRow(String title, String url, Color color, String iconResource) {
        UiKit.RoundedPanel row = new UiKit.RoundedPanel(UiKit.SURFACE_SOFT, 9);
        row.setLayout(new BorderLayout(10, 0));
        row.setBorder(new EmptyBorder(8, 12, 8, 12));
        row.setAlignmentX(LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 54));

        JPanel textPanel = new JPanel();
        textPanel.setOpaque(false);
        textPanel.setLayout(new BoxLayout(textPanel, BoxLayout.Y_AXIS));

        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(UiKit.BOLD_FONT);
        titleLabel.setForeground(UiKit.TEXT);
        titleLabel.setAlignmentX(LEFT_ALIGNMENT);

        JLabel urlLabel = new JLabel(url);
        urlLabel.setFont(UiKit.SMALL_FONT);
        urlLabel.setForeground(UiKit.MUTED);
        urlLabel.setAlignmentX(LEFT_ALIGNMENT);

        textPanel.add(titleLabel);
        textPanel.add(Box.createVerticalStrut(1));
        textPanel.add(urlLabel);

        JButton openButton = UiKit.smallButton("打开", UiKit.PRIMARY);
        openButton.setToolTipText(url);
        openButton.addActionListener(e -> openUrl(url));

        JPanel buttonWrapper = new JPanel(new GridBagLayout());
        buttonWrapper.setOpaque(false);
        buttonWrapper.add(openButton);

        row.add(createProjectBadge(title, color, iconResource), BorderLayout.WEST);
        row.add(textPanel, BorderLayout.CENTER);
        row.add(buttonWrapper, BorderLayout.EAST);
        return row;
    }

    /** 用系统浏览器打开链接，失败就弹提示 */
    private static void openUrl(String url) {
        try {
            Desktop desktop = Desktop.getDesktop();
            if (desktop.isSupported(Desktop.Action.BROWSE)) {
                desktop.browse(URI.create(url));
                return;
            }
        } catch (Exception ignored) {
            // 落到下面的提示
        }
        JOptionPane.showMessageDialog(null, "打不开浏览器，地址是：\n" + url,
                "打开链接失败", JOptionPane.INFORMATION_MESSAGE);
    }



    // ========== 开源项目 ==========

    private JPanel createOpenSourceCard() {
        JPanel card = createCardPanel("使用的开源项目");

        card.add(createProjectItem("Gson", "Google 的 JSON 解析库",
                UiKit.PRIMARY_DARK, "/Gson.png"));
        card.add(Box.createVerticalStrut(7));
        card.add(createProjectItem("Java HttpClient", "JDK 内置 HTTP/2 客户端（无第三方网络依赖）",
                UiKit.TEXT_SECONDARY, "/Java.png"));
        card.add(Box.createVerticalStrut(7));
        card.add(createProjectItem("Microsoft OAuth", "OAuth 2.0 设备码流程",
                UiKit.DARK, "/Microsoft.png"));
        card.add(Box.createVerticalStrut(7));
        card.add(createProjectItem("Modrinth API", "Modrinth 平台 API 集成（模组 / 整合包）",
                UiKit.TEXT_SECONDARY, "/modrinth.png"));
        card.add(Box.createVerticalStrut(7));
        card.add(createProjectItem("麦块开放 API", "模组 / 资源包 / 光影 / 整合包的中文翻译",
                new Color(0x16A34A), "/mark.png"));

        lockCardHeight(card);
        return card;
    }

    private JPanel createProjectItem(String name, String description, Color color,
                                     String iconResource) {
        UiKit.RoundedPanel item = new UiKit.RoundedPanel(UiKit.SURFACE_SOFT, 9);
        item.setLayout(new BorderLayout(10, 0));
        item.setBorder(new EmptyBorder(8, 12, 8, 12));
        item.setAlignmentX(LEFT_ALIGNMENT);
        item.setMaximumSize(new Dimension(Integer.MAX_VALUE, 54));

        JComponent leading = createProjectBadge(name, color, iconResource);

        JPanel textPanel = new JPanel();
        textPanel.setOpaque(false);
        textPanel.setLayout(new BoxLayout(textPanel, BoxLayout.Y_AXIS));

        JLabel nameLabel = new JLabel(name);
        nameLabel.setFont(UiKit.BOLD_FONT);
        nameLabel.setForeground(UiKit.TEXT);
        nameLabel.setAlignmentX(LEFT_ALIGNMENT);

        JLabel descLabel = new JLabel(description);
        descLabel.setFont(UiKit.SMALL_FONT);
        descLabel.setForeground(UiKit.TEXT_SECONDARY);
        descLabel.setAlignmentX(LEFT_ALIGNMENT);

        textPanel.add(nameLabel);
        textPanel.add(Box.createVerticalStrut(1));
        textPanel.add(descLabel);

        item.add(leading, BorderLayout.WEST);
        item.add(textPanel, BorderLayout.CENTER);
        return item;
    }

    /**
     * 开源项目左侧图标：优先使用资源图片（保持比例），没有图片时回退为彩色字母徽标。
     */
    private JComponent createProjectBadge(String name, Color color, String iconResource) {
        UiKit.RoundedPanel badge = new UiKit.RoundedPanel(
                UiKit.mix(color, Color.WHITE, 0.90f), 9,
                UiKit.mix(color, Color.WHITE, 0.68f), 1);
        badge.setLayout(new GridBagLayout());
        badge.setBorder(new EmptyBorder(4, 4, 4, 4));
        badge.setPreferredSize(new Dimension(38, 38));
        badge.setMinimumSize(new Dimension(38, 38));
        badge.setMaximumSize(new Dimension(38, 38));

        ImageIcon icon = iconResource == null
                ? null
                : UiKit.fittedImageIcon(iconResource, 27, 27);
        if (icon != null) {
            JLabel iconLabel = new JLabel(icon);
            iconLabel.setHorizontalAlignment(SwingConstants.CENTER);
            iconLabel.setVerticalAlignment(SwingConstants.CENTER);
            badge.add(iconLabel);
        } else {
            JLabel letterLabel = new JLabel(name.substring(0, 1).toUpperCase());
            letterLabel.setFont(UiKit.BOLD_FONT);
            letterLabel.setForeground(color);
            badge.add(letterLabel);
        }
        return badge;
    }

    // ========== 特别鸣谢 ==========

    private JPanel createSpecialThanksCard() {
        JPanel card = createCardPanel("特别鸣谢");

        String[] thanks = {
                "IntelliJ IDEA - 提供强大的开发工具支持",
                "Minecraft 社区 - 提供丰富的技术参考文档",
                "参与测试的 KKMCL 用户 - 宝贵的支持与反馈",
                "所有开源项目维护者 - 让软件开发更美好"
        };

        for (int i = 0; i < thanks.length; i++) {
            JPanel item = new JPanel(new BorderLayout(8, 0));
            item.setOpaque(false);
            item.setBorder(new EmptyBorder(4, 2, 4, 2));
            item.setAlignmentX(LEFT_ALIGNMENT);
            item.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));

            JLabel dotLabel = new JLabel("•");
            dotLabel.setFont(UiKit.font(Font.BOLD, 16));
            dotLabel.setForeground(UiKit.PRIMARY);
            dotLabel.setPreferredSize(new Dimension(18, 18));

            JLabel textLabel = new JLabel(thanks[i]);
            textLabel.setFont(UiKit.LABEL_FONT);
            textLabel.setForeground(UiKit.TEXT_SECONDARY);

            item.add(dotLabel, BorderLayout.WEST);
            item.add(textLabel, BorderLayout.CENTER);
            card.add(item);
        }

        lockCardHeight(card);
        return card;
    }

    // ========== 版权信息 ==========

    private JPanel createCopyrightSection() {
        JPanel panel = new JPanel();
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setAlignmentX(LEFT_ALIGNMENT);
        panel.setBorder(new CompoundBorder(
                new MatteBorder(1, 0, 0, 0, UiKit.BORDER),
                new EmptyBorder(12, 0, 0, 0)));

        JLabel copyrightLabel = new JLabel("Copyright © 2026 LYCreeper", SwingConstants.CENTER);
        copyrightLabel.setFont(UiKit.SMALL_FONT);
        copyrightLabel.setForeground(UiKit.MUTED);
        copyrightLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel versionLabel = new JLabel("KKMCL - Minecraft 启动器  v1.3.0", SwingConstants.CENTER);
        versionLabel.setFont(UiKit.TINY_FONT);
        versionLabel.setForeground(UiKit.MUTED);
        versionLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        panel.add(copyrightLabel);
        panel.add(Box.createVerticalStrut(3));
        panel.add(versionLabel);
        return panel;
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