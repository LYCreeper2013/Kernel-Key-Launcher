package cn.lycreeper.ui.panels;

import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.ui.VersionEvents;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.File;
import java.nio.file.Path;

/**
 * 「设置」页：与启动、下载、杂志、鸣谢同级的独立页面。
 *
 * <p>原先设置是一个弹窗 {@code SettingsDialog}，和四个主页面不是同级关系；
 * 用户要先回启动页、再点「设置」才能改配置。现在提升为标题栏的一级导航项，
 * 内部再分「通用」与「个性化」两页：</p>
 *
 * <ul>
 *   <li><b>通用</b>：游戏目录、版本隔离、下载源、并发数、校验、游戏窗口、
 *       高级启动参数、行为开关；</li>
 *   <li><b>个性化</b>：界面缩放、日志字号、页面过渡动画、远程图标加载、
 *       启动器窗口尺寸。</li>
 * </ul>
 *
 * <p>与弹窗版本的关键差别：这里改动即时生效并通过
 * {@link VersionEvents#fireSettingsChanged()} 通知其它面板，不再需要点「保存」。
 * 只有需要重启才生效的项（界面缩放）会给出明确提示。</p>
 */
public class SettingsPanel extends JPanel {

    private final LauncherConfig config = LauncherConfig.get();

    // ---- 通用页 ----
    private final JTextField gameDirField = new JTextField(28);
    private final JCheckBox versionIsolationBox =
            new JCheckBox("版本隔离（每个版本独立保存 mods、存档和配置）");
    private final JComboBox<LauncherConfig.Mirror> mirrorCombo =
            new JComboBox<>(LauncherConfig.Mirror.values());
    private final JSpinner threadsSpinner =
            new JSpinner(new SpinnerNumberModel(config.getDownloadThreads(), 1, 32, 1));
    private final JCheckBox verifyDownloadsBox = new JCheckBox("下载完成后校验文件 sha1（更稳但稍慢）");
    private final JSpinner windowWidthSpinner =
            new JSpinner(new SpinnerNumberModel(config.getWindowWidth(), 320, 7680, 1));
    private final JSpinner windowHeightSpinner =
            new JSpinner(new SpinnerNumberModel(config.getWindowHeight(), 240, 4320, 1));
    private final JTextField jvmArgsField = new JTextField(28);
    private final JTextField gameArgsField = new JTextField(28);
    private final JCheckBox closeAfterLaunchBox = new JCheckBox("启动游戏后自动关闭启动器");
    private final JCheckBox showGameLogBox = new JCheckBox("把游戏日志同步显示到启动页日志区");

    // ---- 个性化页 ----
    private final JSlider uiScaleSlider = new JSlider(80, 140, 100);
    private final JLabel uiScaleValueLabel = new JLabel("100%");
    private final JSpinner logFontSizeSpinner =
            new JSpinner(new SpinnerNumberModel(config.getLogFontSize(), 10, 18, 1));
    private final JCheckBox pageTransitionBox = new JCheckBox("页面切换淡入淡出动画");
    private final JCheckBox showRemoteIconsBox = new JCheckBox("在下载列表中加载远程封面图标");

    // ---- 主题色预览 ----
    private UiKit.RoundedPanel accentPreview;
    private JLabel accentPreviewTitle;
    private JLabel accentPreviewSubtitle;
    private JLabel accentHint;

    private JTabbedPane tabs;

    public SettingsPanel() {
        setLayout(new BorderLayout());
        setBackground(UiKit.BG);

        tabs = UiKit.leftNavTabs();
        tabs.addTab("通用", createGeneralPage());
        tabs.addTab("个性化", createAppearancePage());
        UiKit.refreshTabForegrounds(tabs);
        tabs.addChangeListener(e -> UiKit.refreshTabForegrounds(tabs));

        add(tabs, BorderLayout.CENTER);

        loadFromConfig();
        installChangeHandlers();
    }

    // ==================== 页面组装 ====================

    private JScrollPane wrapPage(JPanel content) {
        JScrollPane scroll = new JScrollPane(content);
        UiKit.styleScrollPane(scroll);
        scroll.getViewport().setBackground(UiKit.BG);
        scroll.setBorder(null);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(18);
        return scroll;
    }

    private JPanel createGeneralPage() {
        JPanel content = pageContent();
        content.add(UiKit.pageHeader("通用设置",
                "游戏目录、下载源、游戏窗口与高级启动参数；修改后会立即保存"));
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));

        addCard(content, createGameDirCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createDownloadCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createWindowCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createArgsCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createBehaviorCard());
        content.add(Box.createVerticalGlue());
        return content;
    }

    private JPanel createAppearancePage() {
        JPanel content = pageContent();
        content.add(UiKit.pageHeader("个性化",
                "主题配色、界面缩放、字号与动画效果；涉及整体缩放的项需要重启启动器"));
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));

        addCard(content, createAccentCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createScaleCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createFontCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createEffectCard());
        content.add(Box.createVerticalGlue());
        return content;
    }

    private JPanel pageContent() {
        JPanel content = new ScrollablePanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(UiKit.BG);
        content.setBorder(new EmptyBorder(UiKit.PAGE_PADDING, UiKit.PAGE_PADDING,
                UiKit.PAGE_PADDING, UiKit.PAGE_PADDING));
        return content;
    }

    private void addCard(JPanel content, JPanel card) {
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        // 卡片里混用左对齐与居中的组件时，BoxLayout 会给整组加偏移，这里统一贴左。
        for (Component child : card.getComponents()) {
            if (child instanceof JComponent jc) {
                jc.setAlignmentX(Component.LEFT_ALIGNMENT);
            }
        }
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, card.getPreferredSize().height));
        content.add(card);
    }

    private JPanel rowPanel() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, UiKit.GAP_SM, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        return row;
    }

    private JLabel hintLabel(String text) {
        JLabel label = new JLabel(text);
        label.setFont(UiKit.TINY_FONT);
        label.setForeground(UiKit.MUTED);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    // ==================== 通用页卡片 ====================

    private JPanel createGameDirCard() {
        JPanel card = UiKit.card("游戏目录");

        gameDirField.setFont(UiKit.LABEL_FONT);
        UiKit.styleTextField(gameDirField);
        gameDirField.setToolTipText("游戏文件（versions/assets/mods）所在目录，留空使用默认目录");
        gameDirField.setPreferredSize(new Dimension(320, UiKit.CONTROL_HEIGHT));

        JButton browseButton = UiKit.smallButton("浏览…", UiKit.NEUTRAL);
        browseButton.addActionListener(e -> browseGameDir());

        JButton defaultButton = UiKit.smallSecondaryButton("默认");
        defaultButton.addActionListener(e -> {
            gameDirField.setText(LauncherPaths.defaultGameDir().toString());
            saveAndNotify("游戏目录已改为默认目录");
        });

        JButton openButton = UiKit.smallSecondaryButton("打开");
        openButton.setToolTipText("在文件管理器中打开当前游戏目录");
        openButton.addActionListener(e -> openDirectory(config.resolveGameDir()));

        card.add(UiKit.settingRow("目录", gameDirField, browseButton, defaultButton, openButton));
        card.add(Box.createVerticalStrut(6));
        card.add(hintLabel("留空则使用默认目录：" + LauncherPaths.defaultGameDir()));

        card.add(Box.createVerticalStrut(UiKit.GAP_SM));
        card.add(UiKit.thinDivider());
        card.add(Box.createVerticalStrut(UiKit.GAP_XS));

        versionIsolationBox.setToolTipText(
                "开启后游戏目录为 <游戏目录>/versions/<版本名>；已有存档和 mods 不会自动迁移");
        card.add(UiKit.styleCheckBox(versionIsolationBox));
        card.add(hintLabel("开启后游戏目录为 versions/<版本名>，已有存档和 mods 不会自动迁移"));
        return card;
    }

    private JPanel createDownloadCard() {
        JPanel card = UiKit.card("下载");

        mirrorCombo.setFont(UiKit.LABEL_FONT);
        mirrorCombo.setPreferredSize(new Dimension(280, UiKit.CONTROL_HEIGHT));
        mirrorCombo.setMaximumRowCount(12);
        mirrorCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value,
                                                          int index, boolean isSelected,
                                                          boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                setBorder(new EmptyBorder(4, 8, 4, 8));
                setFont(UiKit.LABEL_FONT);
                setBackground(isSelected ? UiKit.PRIMARY_PALE : UiKit.CARD_BG);
                setForeground(UiKit.TEXT);
                if (value instanceof LauncherConfig.Mirror mirror) {
                    setText(mirror.label());
                }
                return this;
            }
        });

        card.add(UiKit.settingRow("下载源", mirrorCombo));
        card.add(Box.createVerticalStrut(4));
        card.add(hintLabel("中国大陆网络建议选择 BMCLAPI 镜像，下载速度更快"));

        card.add(Box.createVerticalStrut(UiKit.GAP_MD));

        UiKit.styleSpinner(threadsSpinner);
        threadsSpinner.setPreferredSize(new Dimension(76, UiKit.CONTROL_HEIGHT));
        JLabel threadsSuffix = hintLabel("个并发（1 - 32，网络不好时调小）");
        card.add(UiKit.settingRow("并发数", threadsSpinner, threadsSuffix));

        card.add(Box.createVerticalStrut(UiKit.GAP_SM));
        card.add(UiKit.thinDivider());
        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(UiKit.styleCheckBox(verifyDownloadsBox));
        return card;
    }

    private JPanel createWindowCard() {
        JPanel card = UiKit.card("游戏窗口尺寸");

        UiKit.styleSpinner(windowWidthSpinner);
        UiKit.styleSpinner(windowHeightSpinner);
        windowWidthSpinner.setPreferredSize(new Dimension(96, UiKit.CONTROL_HEIGHT));
        windowHeightSpinner.setPreferredSize(new Dimension(96, UiKit.CONTROL_HEIGHT));

        JLabel times = new JLabel("×");
        times.setFont(UiKit.LABEL_FONT);
        times.setForeground(UiKit.MUTED);
        times.setBorder(new EmptyBorder(0, 2, 0, 2));

        JButton preset854 = UiKit.smallSecondaryButton("854 × 480");
        preset854.addActionListener(e -> {
            windowWidthSpinner.setValue(854);
            windowHeightSpinner.setValue(480);
            saveAndNotify("游戏窗口尺寸已设为 854 × 480");
        });
        JButton preset1280 = UiKit.smallSecondaryButton("1280 × 720");
        preset1280.addActionListener(e -> {
            windowWidthSpinner.setValue(1280);
            windowHeightSpinner.setValue(720);
            saveAndNotify("游戏窗口尺寸已设为 1280 × 720");
        });
        JButton preset1920 = UiKit.smallSecondaryButton("1920 × 1080");
        preset1920.addActionListener(e -> {
            windowWidthSpinner.setValue(1920);
            windowHeightSpinner.setValue(1080);
            saveAndNotify("游戏窗口尺寸已设为 1920 × 1080");
        });

        card.add(UiKit.settingRow("分辨率", windowWidthSpinner, times, windowHeightSpinner));

        card.add(Box.createVerticalStrut(UiKit.GAP_MD));

        JPanel presetRow = rowPanel();
        JLabel presetLabel = new JLabel("常用尺寸");
        presetLabel.setFont(UiKit.LABEL_FONT);
        presetLabel.setForeground(UiKit.TEXT_SECONDARY);
        presetLabel.setPreferredSize(new Dimension(96, UiKit.CONTROL_HEIGHT));
        presetRow.add(presetLabel);
        presetRow.add(preset854);
        presetRow.add(preset1280);
        presetRow.add(preset1920);
        card.add(presetRow);

        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(hintLabel("进入游戏后仍可在游戏内的视频设置里调整"));
        return card;
    }

    private JPanel createArgsCard() {
        JPanel card = UiKit.card("高级启动参数");

        jvmArgsField.setFont(UiKit.LABEL_FONT);
        UiKit.styleTextField(jvmArgsField);
        jvmArgsField.setToolTipText("追加到 java 命令行的 JVM 参数，多个参数用空格分隔");
        jvmArgsField.setPreferredSize(new Dimension(320, UiKit.CONTROL_HEIGHT));
        card.add(UiKit.settingRow("JVM 参数", jvmArgsField));

        card.add(Box.createVerticalStrut(UiKit.GAP_SM));

        gameArgsField.setFont(UiKit.LABEL_FONT);
        UiKit.styleTextField(gameArgsField);
        gameArgsField.setToolTipText("追加到游戏命令行的参数，例如 --fullscreen");
        gameArgsField.setPreferredSize(new Dimension(320, UiKit.CONTROL_HEIGHT));
        card.add(UiKit.settingRow("游戏参数", gameArgsField));

        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(hintLabel("不确定时请留空；参数按空格拆分，含空格的片段可用双引号包裹"));
        return card;
    }

    private JPanel createBehaviorCard() {
        JPanel card = UiKit.card("行为");
        card.add(UiKit.styleCheckBox(closeAfterLaunchBox));
        card.add(UiKit.thinDivider());
        card.add(UiKit.styleCheckBox(showGameLogBox));
        return card;
    }

    // ==================== 个性化页卡片 ====================

    /**
     * 主题配色卡片：一排预设色块 + 自定义取色。
     *
     * <p>选中后立刻 {@code applyAccent} 重算配色，并对整个窗口做一次深度重绘，
     * 让已经存在的组件也换上新颜色——不需要重启。</p>
     */
    private JPanel createAccentCard() {
        JPanel card = UiKit.card("主题配色");

        UiKit.AccentPicker picker = new UiKit.AccentPicker();
        String saved = config.getAccentColor();
        Color initial = UiKit.parseHex(saved);
        picker.setSelectedSilently(initial == null ? UiKit.DEFAULT_ACCENT : initial);

        accentPreview = new UiKit.RoundedPanel(UiKit.PRIMARY, 9);
        accentPreview.setLayout(new BoxLayout(accentPreview, BoxLayout.Y_AXIS));
        accentPreview.setBorder(new EmptyBorder(12, 16, 12, 16));
        accentPreview.setAlignmentX(Component.LEFT_ALIGNMENT);
        accentPreview.setMaximumSize(new Dimension(Integer.MAX_VALUE, 70));

        accentPreviewTitle = new JLabel("示例标题");
        accentPreviewTitle.setFont(UiKit.font(Font.BOLD, 15));
        accentPreviewTitle.setAlignmentX(Component.LEFT_ALIGNMENT);

        accentPreviewSubtitle = new JLabel("主题色会应用到按钮、选中态、进度条与滑块");
        accentPreviewSubtitle.setFont(UiKit.SMALL_FONT);
        accentPreviewSubtitle.setAlignmentX(Component.LEFT_ALIGNMENT);

        accentPreview.add(accentPreviewTitle);
        accentPreview.add(Box.createVerticalStrut(3));
        accentPreview.add(accentPreviewSubtitle);

        // 首次显示时把预览块文字刷成与底色对比合适的颜色
        updatePreviewContrast(UiKit.PRIMARY);

        picker.setOnColorChosen(color -> {
            config.setAccentColor(UiKit.toHex(color));
            applyAccentLive(color);
            persist();
        });

        card.add(picker);
        card.add(Box.createVerticalStrut(UiKit.GAP_MD));
        card.add(accentPreview);

        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        accentHint = hintLabel("修改后立即生效，无需重启；配色会同步保存到配置");
        card.add(accentHint);
        return card;
    }

    /** 预览块上的文字颜色按底色亮度决定用白字还是深色字。 */
    private void updatePreviewContrast(Color background) {
        if (accentPreviewTitle == null || accentPreviewSubtitle == null) {
            return;
        }
        Color foreground = UiKit.contrastForeground(background);
        boolean dark = foreground.equals(UiKit.TEXT);
        accentPreviewTitle.setForeground(foreground);
        accentPreviewSubtitle.setForeground(dark
                ? UiKit.mix(UiKit.TEXT, background, 0.25f)
                : new Color(255, 255, 255, 205));
    }

    /** 应用强调色并刷新预览块与整个窗口。 */
    private void applyAccentLive(Color color) {
        UiKit.applyAccent(color);
        if (accentPreview != null) {
            accentPreview.setAccent(color);
            updatePreviewContrast(color);
        }
        // 深度重绘：让已存在的组件（按钮、下拉框、进度条等）也换上新配色。
        Window window = SwingUtilities.getWindowAncestor(this);
        if (window != null) {
            repaintDeep(window);
        } else {
            repaintDeep(this);
        }
    }

    private void repaintDeep(Component component) {
        component.repaint();
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                repaintDeep(child);
            }
        }
    }

    private JPanel createScaleCard() {
        JPanel card = UiKit.card("界面缩放");

        uiScaleSlider.setMajorTickSpacing(10);
        uiScaleSlider.setMinorTickSpacing(5);
        uiScaleSlider.setPaintTicks(true);
        uiScaleSlider.setPaintLabels(false);
        uiScaleSlider.setPreferredSize(new Dimension(320, 46));
        UiKit.styleSlider(uiScaleSlider);
        uiScaleSlider.addChangeListener(e -> {
            double scale = uiScaleSlider.getValue() / 100.0;
            uiScaleValueLabel.setText(Math.round(scale * 100) + "%");
            if (!uiScaleSlider.getValueIsAdjusting()) {
                config.setUiScale(scale);
                persist();
                uiScaleValueLabel.setText(Math.round(scale * 100) + "%（重启后生效）");
            }
        });

        uiScaleValueLabel.setFont(UiKit.BOLD_FONT);
        uiScaleValueLabel.setForeground(UiKit.PRIMARY_DARK);

        card.add(UiKit.settingRow("缩放比例", uiScaleSlider, uiScaleValueLabel));

        card.add(Box.createVerticalStrut(UiKit.GAP_MD));

        JPanel presetRow = rowPanel();
        JLabel presetLabel = new JLabel("预设");
        presetLabel.setFont(UiKit.LABEL_FONT);
        presetLabel.setForeground(UiKit.TEXT_SECONDARY);
        presetLabel.setPreferredSize(new Dimension(96, UiKit.CONTROL_HEIGHT));
        presetRow.add(presetLabel);
        for (int percent : new int[]{90, 100, 110, 125}) {
            JButton button = UiKit.smallSecondaryButton(percent + "%");
            button.addActionListener(e -> uiScaleSlider.setValue(percent));
            presetRow.add(button);
        }
        card.add(presetRow);

        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(hintLabel("缩放会同时影响字号与控件高度，修改后需要重启启动器"));
        return card;
    }

    private JPanel createFontCard() {
        JPanel card = UiKit.card("日志字号");

        UiKit.styleSpinner(logFontSizeSpinner);
        logFontSizeSpinner.setPreferredSize(new Dimension(76, UiKit.CONTROL_HEIGHT));
        card.add(UiKit.settingRow("字号", logFontSizeSpinner,
                hintLabel("10 - 18，重启启动器后应用到日志区")));

        card.add(Box.createVerticalStrut(UiKit.GAP_MD));

        JTextArea preview = new JTextArea("示例：正在启动 Minecraft 1.21.1 …");
        preview.setEditable(false);
        preview.setFont(UiKit.monoFont(Font.PLAIN, config.getLogFontSize()));
        preview.setBackground(UiKit.PRIMARY_PALE);
        preview.setForeground(UiKit.TEXT);
        preview.setRows(1);
        // 用圆角面板包一层，和卡片里的其它输入控件保持同一种圆角语言。
        UiKit.RoundedPanel previewBox = new UiKit.RoundedPanel(UiKit.PRIMARY_PALE, 7,
                UiKit.PRIMARY_SOFT, 1);
        previewBox.setLayout(new BorderLayout());
        previewBox.setBorder(new EmptyBorder(7, 10, 7, 10));
        previewBox.setAlignmentX(Component.LEFT_ALIGNMENT);
        previewBox.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        preview.setOpaque(false);
        previewBox.add(preview, BorderLayout.CENTER);

        logFontSizeSpinner.addChangeListener(e -> {
            int size = (Integer) logFontSizeSpinner.getValue();
            config.setLogFontSize(size);
            preview.setFont(UiKit.monoFont(Font.PLAIN, size));
            persist();
        });

        card.add(previewBox);
        return card;
    }

    private JPanel createEffectCard() {
        JPanel card = UiKit.card("动画与图标");

        pageTransitionBox.setToolTipText("关闭后页面切换会立即完成，不再淡出旧页面快照");
        showRemoteIconsBox.setToolTipText("关闭后列表只显示本地占位图标，可减少网络请求");

        card.add(UiKit.styleCheckBox(pageTransitionBox));
        card.add(UiKit.thinDivider());
        card.add(UiKit.styleCheckBox(showRemoteIconsBox));
        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(hintLabel("动画关闭后切换更干脆；关闭远程图标可显著减少流量"));
        return card;
    }

    // ==================== 数据 ====================

    private void loadFromConfig() {
        gameDirField.setText(config.getGameDir());
        gameDirField.setCaretPosition(0);
        versionIsolationBox.setSelected(config.isVersionIsolation());
        mirrorCombo.setSelectedItem(config.getDownloadMirror());
        threadsSpinner.setValue(config.getDownloadThreads());
        verifyDownloadsBox.setSelected(config.isVerifyDownloads());
        windowWidthSpinner.setValue(config.getWindowWidth());
        windowHeightSpinner.setValue(config.getWindowHeight());
        jvmArgsField.setText(config.getExtraJvmArgs());
        gameArgsField.setText(config.getExtraGameArgs());
        closeAfterLaunchBox.setSelected(config.isCloseAfterLaunch());
        showGameLogBox.setSelected(config.isShowGameLog());

        int scalePercent = (int) Math.round(config.getUiScale() * 100);
        uiScaleSlider.setValue(Math.max(80, Math.min(140, scalePercent)));
        uiScaleValueLabel.setText(scalePercent + "%");
        logFontSizeSpinner.setValue(config.getLogFontSize());
        pageTransitionBox.setSelected(config.isPageTransition());
        showRemoteIconsBox.setSelected(config.isShowRemoteIcons());

        // 预览块跟随当前主题色；保存的是空串时用默认石墨灰。
        if (accentPreview != null) {
            Color savedAccent = UiKit.parseHex(config.getAccentColor());
            accentPreview.setAccent(savedAccent == null ? UiKit.DEFAULT_ACCENT : savedAccent);
        }
    }

    private void installChangeHandlers() {
        versionIsolationBox.addActionListener(e -> applyGeneral());
        verifyDownloadsBox.addActionListener(e -> applyGeneral());
        closeAfterLaunchBox.addActionListener(e -> applyGeneral());
        showGameLogBox.addActionListener(e -> applyGeneral());
        mirrorCombo.addActionListener(e -> applyGeneral());
        threadsSpinner.addChangeListener(e -> applyGeneral());
        windowWidthSpinner.addChangeListener(e -> applyGeneral());
        windowHeightSpinner.addChangeListener(e -> applyGeneral());

        // 文本框逐字保存会产生大量写盘，这里等焦点离开再提交。
        gameDirField.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                applyGeneral();
            }
        });
        jvmArgsField.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                applyGeneral();
            }
        });
        gameArgsField.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                applyGeneral();
            }
        });

        pageTransitionBox.addActionListener(e -> {
            config.setPageTransition(pageTransitionBox.isSelected());
            persist();
        });
        showRemoteIconsBox.addActionListener(e -> {
            config.setShowRemoteIcons(showRemoteIconsBox.isSelected());
            persist();
        });
    }

    /** 把通用页的当前值写进配置并通知其它面板。 */
    private void applyGeneral() {
        config.setGameDir(gameDirField.getText().trim());
        config.setVersionIsolation(versionIsolationBox.isSelected());
        Object mirror = mirrorCombo.getSelectedItem();
        config.setDownloadMirror(mirror instanceof LauncherConfig.Mirror m
                ? m : LauncherConfig.Mirror.OFFICIAL);
        config.setDownloadThreads((Integer) threadsSpinner.getValue());
        config.setVerifyDownloads(verifyDownloadsBox.isSelected());
        config.setWindowWidth((Integer) windowWidthSpinner.getValue());
        config.setWindowHeight((Integer) windowHeightSpinner.getValue());
        config.setExtraJvmArgs(jvmArgsField.getText());
        config.setExtraGameArgs(gameArgsField.getText());
        config.setCloseAfterLaunch(closeAfterLaunchBox.isSelected());
        config.setShowGameLog(showGameLogBox.isSelected());

        if (persist()) {
            VersionEvents.fireSettingsChanged();
        }
    }

    private void saveAndNotify(String logMessage) {
        if (persist()) {
            VersionEvents.fireSettingsChanged();
        }
    }

    private boolean persist() {
        try {
            config.save();
            return true;
        } catch (RuntimeException e) {
            JOptionPane.showMessageDialog(this, "保存配置失败: " + e.getMessage(),
                    "保存失败", JOptionPane.ERROR_MESSAGE);
            return false;
        }
    }

    // ==================== 文件操作 ====================

    private void browseGameDir() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择游戏目录");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        String current = gameDirField.getText().trim();
        if (!current.isEmpty()) {
            File file = new File(current);
            if (file.isDirectory()) {
                chooser.setCurrentDirectory(file);
            }
        }
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            gameDirField.setText(chooser.getSelectedFile().getAbsolutePath());
            applyGeneral();
        }
    }

    private void openDirectory(Path dir) {
        try {
            Desktop desktop = Desktop.getDesktop();
            if (desktop.isSupported(Desktop.Action.OPEN)) {
                desktop.open(dir.toFile());
            } else {
                JOptionPane.showMessageDialog(this, "目录: " + dir,
                        "目录", JOptionPane.INFORMATION_MESSAGE);
            }
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "打开目录失败: " + e.getMessage(),
                    "打开失败", JOptionPane.WARNING_MESSAGE);
        }
    }

    /** 内容随滚动视口宽度伸展，避免出现横向滚动条。 */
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
