package cn.lycreeper.ui.panels;

import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.core.Async;
import cn.lycreeper.ui.BackgroundPainter;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.ui.VersionEvents;
import cn.lycreeper.ui.dialogs.JavaDownloadDialog;
import cn.lycreeper.util.BackgroundMusicPlayer;
import cn.lycreeper.util.JavaUtil;
import cn.lycreeper.util.KernelAssets;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.File;
import java.nio.file.Path;

/** 设置页：和启动、下载、杂志、鸣谢同级 */
public class SettingsPanel extends JPanel {

    private final LauncherConfig config = LauncherConfig.get();

    // ---- 通用页 ----

    /** Java 下拉框里的一项；path 为空表示自动选择 */
    private record JavaEntry(String path, int version, String type) {
        boolean automatic() {
            return path == null || path.isBlank();
        }

        @Override
        public String toString() {
            if (automatic()) {
                return "自动选择（推荐）";
            }
            if (version > 0) {
                return "Java " + version + "（" + type + "）· " + path;
            }
            return path;
        }
    }

    private final JComboBox<JavaEntry> javaCombo = new JComboBox<>();
    private final JLabel javaHintLabel = new JLabel(" ");
    private JTextField minMemoryField;
    private JTextField maxMemoryField;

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
    private final JCheckBox darkModeBox = new JCheckBox("深色主题");
    private UiKit.RoundedPanel lightSample;
    private UiKit.RoundedPanel darkSample;
    private JLabel[] lightSampleLabels;
    private JLabel[] darkSampleLabels;
    private final JSlider uiScaleSlider = new JSlider(80, 140, 100);
    private final JLabel uiScaleValueLabel = new JLabel("100%");
    private final JSpinner logFontSizeSpinner =
            new JSpinner(new SpinnerNumberModel(config.getLogFontSize(), 10, 18, 1));
    private final JCheckBox pageTransitionBox = new JCheckBox("页面切换淡入淡出动画");
    private final JCheckBox showRemoteIconsBox = new JCheckBox("在下载列表中加载远程封面图标");

    // ---- 背景 / 音乐 / 自定义主页：都从 Kernel 文件夹里选 ----
    private final JComboBox<String> backgroundCombo = new JComboBox<>();
    private final JComboBox<String> musicCombo = new JComboBox<>();
    private final JComboBox<String> homeCombo = new JComboBox<>();
    private static final String NONE_ITEM = "（不使用）";
    /** 正在按配置填充控件时，别触发保存 */
    private boolean loadingControls;

    private final JComboBox<String> backgroundModeCombo =
            new JComboBox<>(new String[]{"铺满裁切", "完整显示", "平铺", "居中"});
    private final JSlider dimSlider = new JSlider(0, 80, 35);
    private final JLabel dimValueLabel = new JLabel("35%");
    private final JSlider opacitySlider = new JSlider(60, 100, 100);
    private final JLabel opacityValueLabel = new JLabel("100%");

    private final JSlider volumeSlider = new JSlider(0, 100, 70);
    private final JLabel volumeValueLabel = new JLabel("70%");
    private final JCheckBox musicLoopBox = new JCheckBox("循环播放");
    private final JCheckBox musicAutoplayBox = new JCheckBox("启动器打开时自动播放");
    private final JLabel musicStateLabel = new JLabel("未播放");

    private final JCheckBox customHomeBox = new JCheckBox("启用自定义主页（替换启动页右栏）");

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
        // 每页都要包一层滚动面板，否则内容一长就被裁掉、滚不动
        tabs.addTab("通用", wrapPage(createGeneralPage()));
        tabs.addTab("个性化", wrapPage(createAppearancePage()));
        UiKit.refreshTabForegrounds(tabs);
        tabs.addChangeListener(e -> UiKit.refreshTabForegrounds(tabs));

        add(tabs, BorderLayout.CENTER);

        loadFromConfig();
        installChangeHandlers();
    }

    // ==================== 页面组装 ====================

    private JScrollPane wrapPage(JPanel content) {
        JScrollPane scroll = new JScrollPane(content,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        UiKit.styleScrollPane(scroll);
        scroll.getViewport().setBackground(UiKit.BG);
        scroll.getViewport().setOpaque(false);
        scroll.setOpaque(false);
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
        addCard(content, createJavaCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createMemoryCard());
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
                "主题、背景图、背景音乐、自定义主页都在这里"));
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));

        addCard(content, createAccentCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createThemeModeCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createBackgroundCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createMusicCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createCustomHomeCard());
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
        // 混用对齐方式会让 BoxLayout 整体偏移，统一贴左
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

    /**
     * Java 设置卡片：从启动页搬过来。
     *
     * <p>下拉框列出本机探测到的 Java，第一项「自动选择」表示交给启动引擎挑。
     * 手动选择的路径与自动下载的 JRE 都写回配置。</p>
     */
    private JPanel createJavaCard() {
        JPanel card = UiKit.card("Java 设置");

        javaCombo.setPreferredSize(new Dimension(360, UiKit.CONTROL_HEIGHT));
        UiKit.styleComboBox(javaCombo);
        javaCombo.setToolTipText("启动游戏使用的 Java；选「自动选择」由启动器按版本要求挑选");
        javaCombo.addActionListener(e -> {
            if (loadingControls) {
                return;
            }
            JavaEntry entry = (JavaEntry) javaCombo.getSelectedItem();
            if (entry != null) {
                config.setJavaPath(entry.path);
                if (persist()) {
                    VersionEvents.fireSettingsChanged();
                }
                updateJavaHint();
            }
        });

        JButton browse = UiKit.smallSecondaryButton("浏览…");
        browse.setToolTipText("手动指定 java 可执行文件");
        browse.addActionListener(e -> browseJavaPath());

        JButton download = UiKit.smallButton("下载 Java…", UiKit.PRIMARY);
        download.setToolTipText("本机没有合适的 Java 时，下载一个 Temurin JRE");
        download.addActionListener(e -> downloadJava());

        JButton refresh = UiKit.smallSecondaryButton("刷新");
        refresh.setToolTipText("重新扫描本机的 Java");
        refresh.addActionListener(e -> {
            JavaUtil.invalidateCache();
            reloadJavaCombo();
            saveAndNotify("已重新扫描 Java");
        });

        card.add(UiKit.settingRow("Java 路径", javaCombo, browse, download, refresh));

        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        javaHintLabel.setFont(UiKit.TINY_FONT);
        javaHintLabel.setForeground(UiKit.MUTED);
        javaHintLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(javaHintLabel);

        reloadJavaCombo();
        return card;
    }

    /** 重建 Java 下拉框内容 */
    private void reloadJavaCombo() {
        loadingControls = true;
        try {
            javaCombo.removeAllItems();
            javaCombo.addItem(new JavaEntry("", 0, "自动选择（推荐）"));

            String saved = config.getJavaPath();
            boolean matched = saved.isBlank();
            try {
                for (JavaUtil.JavaInfo info : JavaUtil.findJavaInstallationsCached()) {
                    JavaEntry entry = new JavaEntry(info.path, info.version, info.type);
                    javaCombo.addItem(entry);
                    if (!saved.isBlank() && info.path.equalsIgnoreCase(saved)) {
                        javaCombo.setSelectedItem(entry);
                        matched = true;
                    }
                }
            } catch (RuntimeException ignored) {
                // 扫描失败不影响手动指定
            }

            if (!matched) {
                // 配置里的路径不在扫描结果里，作为自定义项列出来
                JavaEntry custom = new JavaEntry(saved, 0, "自定义");
                javaCombo.insertItemAt(custom, 1);
                javaCombo.setSelectedItem(custom);
            } else if (saved.isBlank()) {
                javaCombo.setSelectedIndex(0);
            }
        } finally {
            loadingControls = false;
        }
        updateJavaHint();
    }

    /** 刷新 Java 提示文字 */
    private void updateJavaHint() {
        JavaEntry entry = (JavaEntry) javaCombo.getSelectedItem();
        if (entry == null || entry.path.isBlank()) {
            javaHintLabel.setText("自动选择：启动时按所选版本的要求挑一个合适的 Java");
            return;
        }
        javaHintLabel.setText(entry.version > 0
                ? "当前：Java " + entry.version + "（" + entry.type + "）　" + entry.path
                : "当前：" + entry.path + "（版本未知，启动时由引擎校验）");
    }

    /** 手动挑 java 可执行文件 */
    private void browseJavaPath() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择 java 可执行文件");
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        String path = chooser.getSelectedFile().getAbsolutePath();
        if (!JavaUtil.isUsableJava(path)) {
            JOptionPane.showMessageDialog(this,
                    "请选择 java（或 java.exe）可执行文件",
                    "不是有效的 Java", JOptionPane.WARNING_MESSAGE);
            return;
        }
        Async.supplyThen(() -> JavaUtil.findJavaInstallations().stream()
                        .filter(info -> info.path.equalsIgnoreCase(path))
                        .findFirst().orElse(null),
                info -> {
                    JavaEntry entry = info == null
                            ? new JavaEntry(path, 0, "自定义")
                            : new JavaEntry(info.path, info.version, info.type);
                    config.setJavaPath(path);
                    reloadJavaCombo();
                    saveAndNotify("已选择 " + entry);
                },
                error -> saveAndNotify("检测 Java 失败: " + error.getMessage()));
    }

    /** 下载一个 Temurin JRE 并自动选中 */
    private void downloadJava() {
        int required = 21;
        try {
            LauncherConfig cfg = LauncherConfig.get();
            if (cfg.getLastVersion() != null && !cfg.getLastVersion().isBlank()) {
                required = new cn.lycreeper.version.VersionResolver(cfg.resolveGameDir())
                        .resolve(cfg.getLastVersion()).requiredJavaMajor();
            }
        } catch (Exception ignored) {
            // 读不到版本 JSON 就用通用值
        }

        final int major = required;
        new JavaDownloadDialog(SwingUtilities.getWindowAncestor(this), major, (path, version) -> {
            config.setJavaPath(path);
            reloadJavaCombo();
            saveAndNotify("已下载并选择 Java " + version);
        }).setVisible(true);
    }

    /** 内存设置卡片：最小 / 最大内存 + 常用预设 */
    private JPanel createMemoryCard() {
        JPanel card = UiKit.card("内存设置");

        minMemoryField = new JTextField(String.valueOf(config.getMinMemoryMb()), 5);
        maxMemoryField = new JTextField(String.valueOf(config.getMaxMemoryMb()), 5);
        for (JTextField field : new JTextField[]{minMemoryField, maxMemoryField}) {
            UiKit.styleTextField(field);
            field.setHorizontalAlignment(JTextField.RIGHT);
            field.setPreferredSize(new Dimension(72, UiKit.CONTROL_HEIGHT));
            field.addFocusListener(new java.awt.event.FocusAdapter() {
                @Override
                public void focusLost(java.awt.event.FocusEvent e) {
                    saveMemory();
                }
            });
        }

        JLabel mb1 = new JLabel("MB");
        mb1.setFont(UiKit.SMALL_FONT);
        mb1.setForeground(UiKit.MUTED);
        JLabel mb2 = new JLabel("MB");
        mb2.setFont(UiKit.SMALL_FONT);
        mb2.setForeground(UiKit.MUTED);

        JLabel dash = new JLabel("—");
        dash.setFont(UiKit.LABEL_FONT);
        dash.setForeground(UiKit.MUTED);

        card.add(UiKit.settingRow("内存", minMemoryField, mb1, dash, maxMemoryField, mb2));

        card.add(Box.createVerticalStrut(UiKit.GAP_MD));

        JPanel presetRow = rowPanel();
        JLabel presetLabel = new JLabel("预设");
        presetLabel.setFont(UiKit.LABEL_FONT);
        presetLabel.setForeground(UiKit.TEXT_SECONDARY);
        presetLabel.setPreferredSize(new Dimension(96, UiKit.CONTROL_HEIGHT));
        presetRow.add(presetLabel);

        for (int[] preset : new int[][]{{1024, 2048}, {2048, 4096}, {4096, 8192}, {8192, 16384}}) {
            String label = (preset[1] / 1024) + " GB";
            JButton button = UiKit.chipButton(label);
            button.setToolTipText("最大内存设为 " + preset[1] + " MB");
            int max = preset[1];
            int min = preset[0];
            button.addActionListener(e -> {
                maxMemoryField.setText(String.valueOf(max));
                // 最小内存不超过最大的一半，避免一启动就占满
                minMemoryField.setText(String.valueOf(Math.min(min, max / 2)));
                saveMemory();
                saveAndNotify("内存已设为 " + Math.min(min, max / 2) + " ~ " + max + " MB");
            });
            presetRow.add(button);
        }

        card.add(presetRow);
        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(hintLabel("最小内存建议 1~2 GB，最大内存不要超过物理内存的一半"));

        return card;
    }

    /** 把两个内存输入框写回配置（非法输入回填实际生效值） */
    private void saveMemory() {
        config.setMinMemoryMb(parseMemory(minMemoryField, config.getMinMemoryMb()));
        config.setMaxMemoryMb(parseMemory(maxMemoryField, config.getMaxMemoryMb()));
        minMemoryField.setText(String.valueOf(config.getMinMemoryMb()));
        maxMemoryField.setText(String.valueOf(config.getMaxMemoryMb()));
        if (persist()) {
            VersionEvents.fireSettingsChanged();
        }
    }

    private static int parseMemory(JTextField field, int fallback) {
        if (field == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(field.getText().trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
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
     * 选中后立刻 applyAccent 重算配色，并对整个窗口做一次深度重绘，
     * 让已经存在的组件也换上新颜色，不需要重启。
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

    /**
     * 深浅主题卡片。
     *
     * 关掉是浅色（默认），勾上切到深色。切换只调中性色，
     * 用户选的主题色保持不变，已打开的面板就地换色。
     */
    private JPanel createThemeModeCard() {
        JPanel card = UiKit.card("明暗主题");

        darkModeBox.setToolTipText("切换浅色 / 深色界面，完成后立即生效");
        darkModeBox.setSelected(UiKit.isDarkMode());

        // 两块小样：左浅右深，当前模式那块描主题色边
        JPanel previewRow = rowPanel();
        previewRow.add(buildSample(false));
        previewRow.add(Box.createHorizontalStrut(UiKit.GAP_SM));
        previewRow.add(buildSample(true));

        darkModeBox.addActionListener(e -> {
            boolean dark = darkModeBox.isSelected();
            config.setDarkMode(dark);
            UiKit.applyDarkMode(dark);
            persist();
            // 小样用的是固定配色，要手工刷一遍，别被主题映射改掉
            refreshModeSamples();
            UiKit.refreshThemeIn(this);
        });

        card.add(UiKit.styleCheckBox(darkModeBox));
        card.add(Box.createVerticalStrut(UiKit.GAP_SM));
        card.add(previewRow);
        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(hintLabel("深色模式只调整界面中性色，主题色保持不变；切换立即生效，无需重启"));

        refreshModeSamples();
        return card;
    }

    /** 浅色小样与深色小样固定的三档配色，不随全局模式变化 */
    private static final Color SAMPLE_LIGHT_FILL = new Color(0xF9FAFB);
    private static final Color SAMPLE_DARK_FILL = new Color(0x1A212D);

    /** 造一块主题小样：标题 + 正文 + 次要说明 */
    private UiKit.RoundedPanel buildSample(boolean dark) {
        UiKit.RoundedPanel sample = new UiKit.RoundedPanel(
                dark ? SAMPLE_DARK_FILL : SAMPLE_LIGHT_FILL, 9,
                new Color(0x2D3748), 1);
        sample.setLayout(new BoxLayout(sample, BoxLayout.Y_AXIS));
        sample.setBorder(new EmptyBorder(9, 12, 9, 12));
        sample.setPreferredSize(new Dimension(150, 68));

        JLabel title = new JLabel(dark ? "深色" : "浅色");
        title.setFont(UiKit.BOLD_FONT);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel body = new JLabel("正文文字");
        body.setFont(UiKit.SMALL_FONT);
        body.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel minor = new JLabel("次要说明");
        minor.setFont(UiKit.TINY_FONT);
        minor.setAlignmentX(Component.LEFT_ALIGNMENT);

        sample.add(title);
        sample.add(Box.createVerticalStrut(3));
        sample.add(body);
        sample.add(Box.createVerticalStrut(1));
        sample.add(minor);

        if (dark) {
            darkSample = sample;
            darkSampleLabels = new JLabel[]{title, body, minor};
        } else {
            lightSample = sample;
            lightSampleLabels = new JLabel[]{title, body, minor};
        }
        return sample;
    }

    /**
     * 刷新两块小样的配色。
     *
     * <p>小样本身是「浅色长什么样、深色长什么样」的示意，
     * 所以颜色写死，不跟全局深浅模式走；只有描边会因为「当前选中哪块」而变。</p>
     */
    private void refreshModeSamples() {
        if (lightSample == null || darkSample == null) {
            return;
        }
        applySampleColors(lightSampleLabels, false);
        applySampleColors(darkSampleLabels, true);

        boolean dark = darkModeBox != null && darkModeBox.isSelected();
        lightSample.setAccent(SAMPLE_LIGHT_FILL);
        darkSample.setAccent(SAMPLE_DARK_FILL);
        lightSample.setStroke(dark ? new Color(0x2D3748) : UiKit.PRIMARY);
        darkSample.setStroke(dark ? UiKit.PRIMARY : new Color(0x2D3748));
    }

    /** 给小样的三个标签上色 */
    private void applySampleColors(JLabel[] labels, boolean dark) {
        if (labels == null || labels.length < 3) {
            return;
        }
        labels[0].setForeground(dark ? new Color(0xF1F5F9) : new Color(0x111827));
        labels[1].setForeground(dark ? new Color(0xA3AEC0) : new Color(0x6B7280));
        labels[2].setForeground(dark ? new Color(0x7C8AA0) : new Color(0x9CA3AF));
    }

    /** 预览块上的文字颜色按底色亮度决定用白字还是深色字。 */
    private void updatePreviewContrast(Color background) {        if (accentPreviewTitle == null || accentPreviewSubtitle == null) {
            return;
        }
        Color foreground = UiKit.contrastForeground(background);
        boolean dark = foreground.equals(UiKit.TEXT);
        accentPreviewTitle.setForeground(foreground);
        accentPreviewSubtitle.setForeground(dark
                ? UiKit.mix(UiKit.TEXT, background, 0.25f)
                : new Color(255, 255, 255, 205));
    }

    /** 换主题色，顺便刷新预览块 */
    private void applyAccentLive(Color color) {
        UiKit.applyAccent(color);
        if (accentPreview != null) {
            accentPreview.setAccent(color);
            updatePreviewContrast(color);
        }
        UiKit.refreshThemeIn(this);
    }

    // ==================== 背景 / 音乐 / 自定义主页 ====================

    /** 背景图 + 遮罩浓度 + 窗口不透明度 */
    private JPanel createBackgroundCard() {
        JPanel card = UiKit.card("背景图与透明度");

        UiKit.styleComboBox(backgroundCombo);
        backgroundCombo.setPreferredSize(new Dimension(240, UiKit.CONTROL_HEIGHT));
        backgroundCombo.setToolTipText("Kernel 文件夹里的图片，支持 PNG / JPG / BMP / GIF");
        backgroundCombo.addActionListener(e -> {
            if (loadingControls) {
                return;
            }
            config.setBackgroundImage(selectedFileName(backgroundCombo));
            BackgroundPainter.invalidate();
            persist();
            VersionEvents.firePersonalizationChanged();
        });

        card.add(UiKit.settingRow("背景图", backgroundCombo,
                kernelFolderButton(), refreshKernelButton()));

        backgroundModeCombo.setFont(UiKit.LABEL_FONT);
        backgroundModeCombo.setPreferredSize(new Dimension(140, UiKit.CONTROL_HEIGHT));
        backgroundModeCombo.addActionListener(e -> {
            config.setBackgroundMode(modeValue(backgroundModeCombo.getSelectedIndex()));
            persist();
            VersionEvents.firePersonalizationChanged();
        });
        card.add(Box.createVerticalStrut(UiKit.GAP_SM));
        card.add(UiKit.settingRow("铺法", backgroundModeCombo));

        UiKit.styleSlider(dimSlider);
        dimSlider.setPreferredSize(new Dimension(320, 44));
        dimSlider.addChangeListener(e -> {
            dimValueLabel.setText(dimSlider.getValue() + "%");
            if (!dimSlider.getValueIsAdjusting()) {
                config.setBackgroundDim(dimSlider.getValue());
                persist();
                VersionEvents.firePersonalizationChanged();
            }
        });
        dimValueLabel.setFont(UiKit.BOLD_FONT);
        dimValueLabel.setForeground(UiKit.PRIMARY_DARK);
        card.add(Box.createVerticalStrut(UiKit.GAP_SM));
        card.add(UiKit.settingRow("遮罩浓度", dimSlider, dimValueLabel));

        UiKit.styleSlider(opacitySlider);
        opacitySlider.setPreferredSize(new Dimension(320, 44));
        opacitySlider.addChangeListener(e -> {
            opacityValueLabel.setText(opacitySlider.getValue() + "%");
            if (!opacitySlider.getValueIsAdjusting()) {
                config.setWindowOpacity(opacitySlider.getValue() / 100.0);
                persist();
                VersionEvents.firePersonalizationChanged();
            }
        });
        opacityValueLabel.setFont(UiKit.BOLD_FONT);
        opacityValueLabel.setForeground(UiKit.PRIMARY_DARK);
        card.add(Box.createVerticalStrut(UiKit.GAP_SM));
        card.add(UiKit.settingRow("窗口不透明度", opacitySlider, opacityValueLabel));

        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(hintLabel("图片放 Kernel 文件夹，放进去点「刷新」就能选到"));
        card.add(hintLabel("遮罩浓度越大字越清楚；窗口不透明度低于 100% 时整窗会透出桌面"));
        return card;
    }

    /** 背景音乐 */
    private JPanel createMusicCard() {
        JPanel card = UiKit.card("背景音乐");

        UiKit.styleComboBox(musicCombo);
        musicCombo.setPreferredSize(new Dimension(240, UiKit.CONTROL_HEIGHT));
        musicCombo.setToolTipText("Kernel 文件夹里的音频，支持 WAV / AU / AIFF / MP3");
        musicCombo.addActionListener(e -> {
            if (loadingControls) {
                return;
            }
            config.setBackgroundMusic(selectedFileName(musicCombo));
            persist();
            VersionEvents.firePersonalizationChanged();
            // 播放是事件里异步做的，等它跑完再刷新状态文字
            SwingUtilities.invokeLater(this::updateMusicState);
        });

        JButton stop = UiKit.smallSecondaryButton("停止");
        stop.addActionListener(e -> {
            BackgroundMusicPlayer.stop();
            updateMusicState();
        });

        card.add(UiKit.settingRow("音频", musicCombo,
                kernelFolderButton(), refreshKernelButton(), stop));

        UiKit.styleSlider(volumeSlider);
        volumeSlider.setPreferredSize(new Dimension(320, 44));
        volumeSlider.addChangeListener(e -> {
            volumeValueLabel.setText(volumeSlider.getValue() + "%");
            if (!volumeSlider.getValueIsAdjusting()) {
                config.setMusicVolume(volumeSlider.getValue());
                BackgroundMusicPlayer.setVolume(volumeSlider.getValue());
                persist();
            }
        });
        volumeValueLabel.setFont(UiKit.BOLD_FONT);
        volumeValueLabel.setForeground(UiKit.PRIMARY_DARK);
        card.add(Box.createVerticalStrut(UiKit.GAP_SM));
        card.add(UiKit.settingRow("音量", volumeSlider, volumeValueLabel));

        musicLoopBox.addActionListener(e -> {
            config.setMusicLoop(musicLoopBox.isSelected());
            persist();
            VersionEvents.firePersonalizationChanged();
        });
        musicAutoplayBox.addActionListener(e -> {
            config.setMusicAutoplay(musicAutoplayBox.isSelected());
            persist();
        });

        card.add(Box.createVerticalStrut(UiKit.GAP_SM));
        card.add(UiKit.styleCheckBox(musicLoopBox));
        card.add(UiKit.styleCheckBox(musicAutoplayBox));

        musicStateLabel.setFont(UiKit.TINY_FONT);
        musicStateLabel.setForeground(UiKit.MUTED);
        musicStateLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(musicStateLabel);

        card.add(hintLabel("支持的格式：" + BackgroundMusicPlayer.supportedSummary()));
        return card;
    }

    /** 自定义主页 */
    private JPanel createCustomHomeCard() {
        JPanel card = UiKit.card("自定义主页");

        customHomeBox.addActionListener(e -> {
            config.setCustomHomeEnabled(customHomeBox.isSelected());
            persist();
            VersionEvents.firePersonalizationChanged();
        });
        card.add(UiKit.styleCheckBox(customHomeBox));

        UiKit.styleComboBox(homeCombo);
        homeCombo.setPreferredSize(new Dimension(240, UiKit.CONTROL_HEIGHT));
        homeCombo.setToolTipText("Kernel 文件夹里的布局，支持 XAML / XML");
        homeCombo.addActionListener(e -> {
            if (loadingControls) {
                return;
            }
            String name = selectedFileName(homeCombo);
            config.setCustomHomeXaml(name);
            if (!name.isEmpty()) {
                config.setCustomHomeEnabled(true);
                customHomeBox.setSelected(true);
            }
            persist();
            VersionEvents.firePersonalizationChanged();
        });

        card.add(Box.createVerticalStrut(UiKit.GAP_SM));
        card.add(UiKit.settingRow("布局文件", homeCombo,
                kernelFolderButton(), refreshKernelButton()));

        JButton sample = UiKit.smallSecondaryButton("生成示例布局");
        sample.addActionListener(e -> writeSampleHome());
        JButton reload = UiKit.smallSecondaryButton("重新加载");
        reload.addActionListener(e -> VersionEvents.firePersonalizationChanged());

        JPanel row = rowPanel();
        row.add(sample);
        row.add(reload);
        card.add(Box.createVerticalStrut(UiKit.GAP_SM));
        card.add(row);

        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(hintLabel("布局：panel / row / card / center / space / divider"));
        card.add(hintLabel("文字：text / heading / subtitle / code / quote / html / pill / kbd"));
        card.add(hintLabel("媒体：image / imageUrl / avatar / icon"));
        card.add(hintLabel("交互：button / link / action / input / checkbox / combo / progress / log"));
        card.add(hintLabel("数据：clock / memory / version"));
        card.add(hintLabel("例：<button text=\"打开 Modrinth\" href=\"https://modrinth.com\"/>"));
        return card;
    }

    /** 打开 Kernel 文件夹 */
    private JButton kernelFolderButton() {
        JButton button = UiKit.smallSecondaryButton("打开文件夹");
        button.setToolTipText(KernelAssets.dir().toString());
        button.addActionListener(e -> openDirectory(KernelAssets.dir()));
        return button;
    }

    /** 重新扫一遍 Kernel 里新增的文件 */
    private JButton refreshKernelButton() {
        JButton button = UiKit.smallSecondaryButton("刷新");
        button.setToolTipText("重新扫描 Kernel 文件夹");
        button.addActionListener(e -> refreshKernelLists());
        return button;
    }

    /** 把 Kernel 里的图片 / 音频 / 布局重新列进下拉框 */
    private void refreshKernelLists() {
        loadingControls = true;
        try {
            fillCombo(backgroundCombo, KernelAssets.images(), config.getBackgroundImage());
            fillCombo(musicCombo, KernelAssets.musicFiles(), config.getBackgroundMusic());
            fillCombo(homeCombo, KernelAssets.layouts(), config.getCustomHomeXaml());
        } finally {
            loadingControls = false;
        }
        updateMusicState();
    }

    private void fillCombo(JComboBox<String> combo, java.util.List<Path> files, String selected) {
        String keep = selected == null || selected.isBlank() ? NONE_ITEM : Path.of(selected).getFileName().toString();
        combo.removeAllItems();
        combo.addItem(NONE_ITEM);
        for (Path file : files) {
            combo.addItem(file.getFileName().toString());
        }
        selectInCombo(combo, keep);
    }

    private void selectInCombo(JComboBox<String> combo, String name) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (combo.getItemAt(i).equals(name)) {
                combo.setSelectedIndex(i);
                return;
            }
        }
        combo.setSelectedIndex(0);
    }

    /** 下拉框选中的文件名，选了「（不使用）」返回空串 */
    private static String selectedFileName(JComboBox<String> combo) {
        Object value = combo.getSelectedItem();
        if (value == null || NONE_ITEM.equals(value)) {
            return "";
        }
        return value.toString();
    }

    /** 把示例布局写进 Kernel 并选中 */
    private void writeSampleHome() {
        try {
            Path file = KernelAssets.dir().resolve("home.xaml");
            java.nio.file.Files.writeString(file, KernelAssets.sampleHomeText(),
                    java.nio.charset.StandardCharsets.UTF_8);
            config.setCustomHomeXaml("home.xaml");
            config.setCustomHomeEnabled(true);
            customHomeBox.setSelected(true);
            refreshKernelLists();
            selectInCombo(homeCombo, "home.xaml");
            persist();
            VersionEvents.firePersonalizationChanged();
            JOptionPane.showMessageDialog(this,
                    "示例已写入 Kernel/home.xaml，右栏已经换成自定义主页",
                    "自定义主页", JOptionPane.INFORMATION_MESSAGE);
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "写入失败: " + e.getMessage(),
                    "写入失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void updateMusicState() {
        boolean playing = BackgroundMusicPlayer.isPlaying();
        String selected = selectedFileName(musicCombo);
        if (playing) {
            musicStateLabel.setText("正在播放：" + selected);
            musicStateLabel.setForeground(UiKit.SUCCESS_DARK);
            return;
        }
        if (selected.isEmpty()) {
            musicStateLabel.setText("未选择音频");
            musicStateLabel.setForeground(UiKit.MUTED);
            return;
        }
        String error = BackgroundMusicPlayer.lastError();
        if (error.isBlank()) {
            musicStateLabel.setText("未播放");
            musicStateLabel.setForeground(UiKit.MUTED);
        } else {
            musicStateLabel.setText("播放失败：" + error);
            musicStateLabel.setForeground(UiKit.DANGER);
        }
    }

    private static String modeValue(int index) {
        return switch (index) {
            case 1 -> "FIT";
            case 2 -> "TILE";
            case 3 -> "CENTER";
            default -> "FILL";
        };
    }

    private static int modeIndex(String mode) {
        return switch (mode == null ? "FILL" : mode.toUpperCase(java.util.Locale.ROOT)) {
            case "FIT" -> 1;
            case "TILE" -> 2;
            case "CENTER" -> 3;
            default -> 0;
        };
    }

    private JPanel createScaleCard() {
        JPanel card = UiKit.card("界面缩放");

        uiScaleSlider.setMajorTickSpacing(10);
        uiScaleSlider.setMinorTickSpacing(5);
        uiScaleSlider.setPaintTicks(true);
        uiScaleSlider.setPaintLabels(false);
        // 宽度交给 GridBag，滑块自己会吃掉整行
        uiScaleSlider.setPreferredSize(new Dimension(420, 46));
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

        // 背景 / 音乐 / 自定义主页
        refreshKernelLists();
        backgroundModeCombo.setSelectedIndex(modeIndex(config.getBackgroundMode()));
        dimSlider.setValue(config.getBackgroundDim());
        dimValueLabel.setText(config.getBackgroundDim() + "%");
        opacitySlider.setValue((int) Math.round(config.getWindowOpacity() * 100));
        opacityValueLabel.setText(Math.round(config.getWindowOpacity() * 100) + "%");

        volumeSlider.setValue(config.getMusicVolume());
        volumeValueLabel.setText(config.getMusicVolume() + "%");
        musicLoopBox.setSelected(config.isMusicLoop());
        musicAutoplayBox.setSelected(config.isMusicAutoplay());

        customHomeBox.setSelected(config.isCustomHomeEnabled());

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

        // 逐字保存会一直写盘，等失焦再存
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

    /** 跟着视口宽度伸展，别出横向滚动条 */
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
