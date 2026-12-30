package cn.lycreeper.ui.panels;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagLayout;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JLayeredPane;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JScrollBar;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.MatteBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import cn.lycreeper.core.Async;
import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.ui.VersionEvents;
import cn.lycreeper.ui.dialogs.InstallGameDialog;
import cn.lycreeper.ui.dialogs.OptiFineDialog;
import cn.lycreeper.ui.dialogs.ModDownloadDialog;
import cn.lycreeper.util.MinekuaiService;
import cn.lycreeper.util.ModpackService;
import cn.lycreeper.util.ModpackService.ModpackInfo;
import cn.lycreeper.util.ModpackService.ModpackVersion;
import cn.lycreeper.util.ModrinthService;
import cn.lycreeper.util.ModrinthService.ModSearchResult;
import cn.lycreeper.version.LoaderType;
import cn.lycreeper.version.VersionManager;
import cn.lycreeper.version.VersionManifest;

public class DownloadPanel extends JPanel {

    // ========== 颜色主题（PCL 调色板，见 UiKit） ==========
    //
    // 只缓存中性色，主题色直接读 UiKit 字段
    private static final Font LABEL_FONT = UiKit.LABEL_FONT;
    private static final Font BOLD_FONT = UiKit.BOLD_FONT;
    private static final Font TITLE_FONT = UiKit.TITLE_FONT;

    // ========== UI 组件 ==========
    private JTabbedPane tabbedPane;

    // Minecraft 版本标签页组件
    private JPanel versionContentPanel;
    private JPanel globalLoadingOverlay;
    private JLabel loadingText;
    private JTextField versionSearchField;
    private JCheckBox onlyInstalledBox;

    // 可折叠区域
    private JPanel releasePanel;
    private JPanel snapshotPanel;
    private JPanel otherPanel;
    private JToggleButton releaseToggle;
    private JToggleButton snapshotToggle;
    private JToggleButton otherToggle;
    private JList<String> releaseVersionList;
    private JList<String> snapshotVersionList;
    private JList<String> otherVersionList;
    /** 三个折叠区列表的滚动容器，用于让容器高度跟随行数。 */
    private JScrollPane releaseListScroll;
    private JScrollPane snapshotListScroll;
    private JScrollPane otherListScroll;
    private DefaultListModel<String> releaseListModel;
    private DefaultListModel<String> snapshotListModel;
    private DefaultListModel<String> otherListModel;

    // 模组标签页组件
    private JTextField modNameField;
    private JButton searchButton;
    /** 模组下载到哪个版本：null 项表示游戏根目录 */
    private JComboBox<TargetOption> modTargetVersionCombo;
    private JLabel modTargetHintLabel;
    private JList<ModSearchResult> modList;
    private DefaultListModel<ModSearchResult> modListModel;
    private JPanel modLoadingOverlay;
    private JPanel emptyStateOverlay;

    // 整合包标签页组件
    private JTextField modpackSearchField;
    private JButton modpackSearchButton;
    private JButton modpackRefreshButton;
    private JPanel modpackResultsPanel;
    private JProgressBar modpackProgressBar;
    private JLabel modpackStatusLabel;
    private JButton modpackCancelButton;
    private JScrollPane modpackScrollPane;

    // 资源与光影标签页组件
    private JComboBox<String> resourceTypeCombo; // 资源包/光影筛选
    private JTextField resourceSearchField;
    private JButton resourceSearchButton;
    /** 资源下载到哪个版本：null 项表示游戏根目录 */
    private JComboBox<TargetOption> resourceTargetVersionCombo;
    private JLabel resourceTargetHintLabel;
    private JList<ModrinthService.ModSearchResult> resourceList;
    private DefaultListModel<ModrinthService.ModSearchResult> resourceListModel;
    private JScrollPane resourceScrollPane;
    private JLabel resourceStatusLabel;
    private JProgressBar resourceProgressBar;
    private JButton resourceCancelButton;

    // 服务
    private ModrinthService modrinthService;
    /** 麦块开放 API：只用来补中文标题与简介 */
    private final MinekuaiService minekuaiService = new MinekuaiService();
    private ModpackService modpackService;
    private String modpackServiceDir;
    private boolean isLoadingVersions = false;
    private boolean isSearchingMods = false;
    private boolean isDownloadingModpack = false;
    private String currentModpackSlug;

    // 游戏目录（跟随配置；设置里改过目录后通过事件刷新）
    private Path gameDir;
    private VersionManager versionManager;
    private final Set<String> installedIds = new HashSet<>();

    /** 版本清单缓存，VersionManifest 里缓存 10 分钟 */
    private List<VersionManifest.ManifestVersion> allVersions;
    /**
     * 版本 id → 徽标类型 的查表。
     *
     * <p>版本列表渲染器每个单元格都要查类型；原来每次线性扫 allVersions
     * （700+ 条），滚动时每帧要扫几万次，直接拖慢绘制。</p>
     */
    private final java.util.Map<String, UiKit.VersionBadge> versionBadgeIndex =
            new java.util.HashMap<>();

    // 下载日志（常驻页面底部，四个标签页共用）
    private JTextArea downloadLogArea;
    private JScrollPane downloadLogScroll;
    private JPanel downloadLogCard;
    private JButton downloadLogToggle;
    private JLabel downloadLogCountLabel;
    private boolean downloadLogCollapsed;
    private int downloadLogEntries;
    /** 日志最多留这么多行 */
    private static final int LOG_MAX_LINES = 400;

    /** 上次记过的进度台阶 */
    private int lastModLogPercent = -1;
    /** 上次记录过的资源下载进度台阶。 */
    private int lastResourceLogPercent = -1;

    public DownloadPanel() {
        setLayout(new BorderLayout());
        setBackground(UiKit.BG);

        applyGameDir();
        modrinthService = new ModrinthService();

        initUI();
        loadMinecraftVersions();
        refreshInstalledVersions();

        // 别的面板装了新版本 / 改了设置之后保持同步
        VersionEvents.onVersionsChanged(this::refreshInstalledVersions);
        VersionEvents.onSettingsChanged(this::onSettingsChanged);
    }

    /** 根据配置定位游戏目录。 */
    private void applyGameDir() {
        gameDir = LauncherConfig.get().resolveGameDir();
        versionManager = new VersionManager(gameDir);
    }

    private void onSettingsChanged() {
        applyGameDir();
        refreshInstalledVersions();
    }

    // ========== 下载目标版本 ==========

    /**
     * 往「下载到」下拉框里填已安装版本。
     *
     * <p>第一项是「游戏根目录」，用于未开启版本隔离的情况；其余为各已安装版本。
     * 刷新时尽量保留用户原来的选择。</p>
     */
    private void refreshTargetVersionCombos(List<VersionManager.InstalledVersion> versions) {
        fillTargetCombo(modTargetVersionCombo, versions);
        fillTargetCombo(resourceTargetVersionCombo, versions);
        // 下拉框内容变了，提示里的路径也要跟着更新
        updateModTargetHint();
        updateResourceTargetHint();
    }

    private void fillTargetCombo(JComboBox<TargetOption> combo,
                                 List<VersionManager.InstalledVersion> versions) {
        if (combo == null) {
            return;
        }
        TargetOption previous = combo.getSelectedItem() instanceof TargetOption option
                ? option : null;

        DefaultComboBoxModel<TargetOption> model = new DefaultComboBoxModel<>();
        model.addElement(TargetOption.rootEntry());
        for (VersionManager.InstalledVersion version : versions) {
            model.addElement(TargetOption.of(version));
        }
        combo.setModel(model);

        // 优先恢复上次选择，其次选配置里的当前版本，最后退回根目录
        String wanted = previous == null ? LauncherConfig.get().getLastVersion() : previous.id();
        for (int i = 0; i < combo.getItemCount(); i++) {
            TargetOption item = combo.getItemAt(i);
            if (item != null && !item.rootDir() && item.id().equals(wanted)) {
                combo.setSelectedIndex(i);
                return;
            }
        }
        combo.setSelectedIndex(0);
    }

    /** 下拉框里的一项：根目录或某个已安装版本 */
    private record TargetOption(String id, String label, boolean rootDir) {

        static TargetOption rootEntry() {
            return new TargetOption("", "游戏根目录", true);
        }

        static TargetOption of(VersionManager.InstalledVersion version) {
            return new TargetOption(version.id,
                    version.displayName() + "　(" + version.id + ")", false);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * 目标版本对应的实际目录。
     *
     * <p>选了具体版本就落到 {@code versions/<版本名>}，与是否开启版本隔离无关——
     * 用户明确指定了版本，就按版本目录算。选择根目录则用游戏根目录。</p>
     */
    private Path targetRoot(TargetOption target) {
        if (target == null || target.rootDir() || target.id().isBlank()) {
            return gameDir;
        }
        return LauncherPaths.isolatedGameDir(gameDir, target.id());
    }

    /** 选了具体版本但没开版本隔离时，提醒一次游戏可能读不到 */
    private void warnIfIsolationOff(TargetOption target) {
        if (target == null || target.rootDir() || target.id().isBlank()) {
            return;
        }
        if (!LauncherConfig.get().isVersionIsolation()) {
            addLog("提示：未开启版本隔离，游戏读取的是根目录；"
                    + "如需让这个版本用上该文件，请在设置中开启版本隔离");
        }
    }

    /** 给下拉框套一个能显示版本名的渲染器 */
    private void styleTargetCombo(JComboBox<TargetOption> combo) {
        UiKit.styleComboBox(combo);
        combo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value,
                                                          int index, boolean isSelected,
                                                          boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                setBorder(new EmptyBorder(4, 8, 4, 8));
                setFont(UiKit.LABEL_FONT);
                setBackground(isSelected ? UiKit.PRIMARY_PALE : UiKit.CARD_BG);
                setForeground(UiKit.TEXT);
                if (value instanceof TargetOption option) {
                    setText(option.label());
                }
                return this;
            }
        });
    }

    /** 懒创建整合包服务；游戏目录变化后自动换成新目录。 */
    private ModpackService modpackService() {
        String dir = gameDir.toString();
        if (modpackService == null || !dir.equals(modpackServiceDir)) {
            modpackService = new ModpackService(dir);
            modpackServiceDir = dir;
        }
        return modpackService;
    }

    /** 扫描已安装版本，用于在版本列表里标记“已安装”。 */
    private void refreshInstalledVersions() {
        Async.supplyThen(versionManager::list, versions -> {
            Set<String> ids = new HashSet<>();
            for (VersionManager.InstalledVersion version : versions) {
                ids.add(version.id);
            }
            installedIds.clear();
            installedIds.addAll(ids);
            // 下载目标版本下拉框跟着刷新
            refreshTargetVersionCombos(versions);
            if (releaseVersionList == null) {
                return;
            }
            if (onlyInstalledBox != null && onlyInstalledBox.isSelected()) {
                populateVersionLists();
            } else {
                releaseVersionList.repaint();
                snapshotVersionList.repaint();
                otherVersionList.repaint();
            }
        }, error -> addLog("读取已安装版本失败: " + error.getMessage()));
    }

    private void initUI() {
        tabbedPane = createStyledTabbedPane();

        // 左侧导航不放图标，保持和其它页面的导航条一致
        tabbedPane.addTab("Minecraft", createMinecraftTab());
        tabbedPane.addTab("模组", createModTab());
        tabbedPane.addTab("整合包", createModpackTab());
        tabbedPane.addTab("资源与光影", createResourceTab());

        updateTabStyles();
        add(tabbedPane, BorderLayout.CENTER);

        // 下载日志固定在底部：切到哪个标签页都能看到进度与错误，
        // 不必再去「启动」页的日志区里翻。
        add(createDownloadLogCard(), BorderLayout.SOUTH);
    }

    // ========== 下载日志 ==========

    /**
     * 页面底部的下载日志卡片：标题行（可折叠）+ 只读日志区 + 复制/清空。
     *
     * 日志区高度固定，折叠后只留标题行，把空间还给列表页。
     */
    private JPanel createDownloadLogCard() {
        UiKit.RoundedPanel card = new UiKit.RoundedPanel(UiKit.CARD_BG, 12,
                UiKit.BORDER, 1);
        card.setLayout(new BorderLayout(0, UiKit.GAP_SM));
        card.setBorder(new EmptyBorder(10, 14, 10, 14));

        // ---- 标题行 ----
        JPanel header = new JPanel(new BorderLayout(UiKit.GAP_SM, 0));
        header.setOpaque(false);

        JPanel titleBox = new JPanel();
        titleBox.setOpaque(false);
        titleBox.setLayout(new BoxLayout(titleBox, BoxLayout.X_AXIS));

        JLabel title = new JLabel("下载日志");
        title.setFont(UiKit.TITLE_FONT);
        title.setForeground(UiKit.TEXT);
        title.setAlignmentY(Component.CENTER_ALIGNMENT);

        downloadLogCountLabel = UiKit.pill("0 条", UiKit.TEXT_SECONDARY, UiKit.PRIMARY_PALE);
        downloadLogCountLabel.setFont(UiKit.TINY_FONT);
        downloadLogCountLabel.setAlignmentY(Component.CENTER_ALIGNMENT);

        titleBox.add(title);
        titleBox.add(Box.createHorizontalStrut(UiKit.GAP_SM));
        titleBox.add(downloadLogCountLabel);
        titleBox.add(Box.createHorizontalGlue());

        downloadLogToggle = UiKit.smallSecondaryButton("折叠");
        downloadLogToggle.setToolTipText("收起 / 展开下载日志");
        downloadLogToggle.addActionListener(e -> toggleDownloadLog());

        JButton copyButton = UiKit.smallSecondaryButton("复制");
        copyButton.setToolTipText("把全部下载日志复制到剪贴板");
        copyButton.addActionListener(e -> copyDownloadLog());

        JButton clearButton = UiKit.smallSecondaryButton("清空");
        clearButton.setToolTipText("清空下载日志");
        clearButton.addActionListener(e -> clearDownloadLog());

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, UiKit.GAP_SM, 0));
        actions.setOpaque(false);
        actions.add(downloadLogToggle);
        actions.add(copyButton);
        actions.add(clearButton);

        header.add(titleBox, BorderLayout.CENTER);
        header.add(actions, BorderLayout.EAST);
        card.add(header, BorderLayout.NORTH);

        // ---- 日志区 ----
        downloadLogArea = UiKit.logArea();
        downloadLogArea.setFont(UiKit.monoFont(Font.PLAIN, 12));
        downloadLogArea.setText("");

        downloadLogScroll = new JScrollPane(downloadLogArea);
        UiKit.styleScrollPane(downloadLogScroll);
        downloadLogScroll.getViewport().setBackground(UiKit.PRIMARY_PALE);
        downloadLogScroll.setBorder(new EmptyBorder(0, 0, 0, 0));
        downloadLogScroll.setPreferredSize(new Dimension(0, 148));
        card.add(downloadLogScroll, BorderLayout.CENTER);

        downloadLogCard = card;
        return card;
    }

    private void toggleDownloadLog() {
        downloadLogCollapsed = !downloadLogCollapsed;
        downloadLogScroll.setVisible(!downloadLogCollapsed);
        downloadLogToggle.setText(downloadLogCollapsed ? "展开" : "折叠");
        downloadLogCard.revalidate();
        downloadLogCard.repaint();
    }

    private void copyDownloadLog() {
        String text = downloadLogArea.getText();
        if (text.isBlank()) {
            addLog("下载日志为空，无需复制");
            return;
        }
        try {
            java.awt.datatransfer.StringSelection selection =
                    new java.awt.datatransfer.StringSelection(text);
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, selection);
            addLog("下载日志已复制到剪贴板（" + downloadLogEntries + " 条）");
        } catch (RuntimeException e) {
            // 无剪贴板的环境（headless / 受限会话）不应该让界面报错
            addLog("复制失败: " + e.getMessage());
        }
    }

    private void clearDownloadLog() {
        downloadLogEntries = 0;
        downloadLogArea.setText("");
        updateDownloadLogCount();
        downloadLogArea.setCaretPosition(0);
    }

    private void updateDownloadLogCount() {
        if (downloadLogCountLabel == null) {
            return;
        }
        downloadLogCountLabel.setText(downloadLogEntries + " 条");
    }

    // ========== PCL 风格左侧导航标签页 ==========
    private JTabbedPane createStyledTabbedPane() {
        // 与设置页共用同一套左侧导航样式，两处尺寸不会再各自漂移。
        JTabbedPane tabs = UiKit.leftNavTabs();
        tabs.addChangeListener(e -> updateTabStyles());
        return tabs;
    }

    private void updateTabStyles() {
        UiKit.refreshTabForegrounds(tabbedPane);
    }

    // ========== 卡片面板 ==========
    private JPanel createCardPanel(String title) {
        JPanel card = UiKit.card(title);
        card.setAlignmentX(LEFT_ALIGNMENT);
        return card;
    }

    private JButton createStyledButton(String text, Color bg, Color fg) {
        return UiKit.button(text, bg, fg);
    }

    private JButton createSmallButton(String text, Color color) {
        return UiKit.smallButton(text, color);
    }

    // ========== Minecraft 版本标签页 ==========
    private JPanel createMinecraftTab() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(UiKit.BG);
        panel.setBorder(BorderFactory.createEmptyBorder(UiKit.PAGE_PADDING,
                UiKit.PAGE_PADDING, UiKit.PAGE_PADDING, UiKit.PAGE_PADDING));

        JScrollPane scrollPane = new JScrollPane();
        UiKit.styleScrollPane(scrollPane);
        scrollPane.getViewport().setBackground(UiKit.BG);
        scrollPane.getVerticalScrollBar().setUnitIncrement(18);

        JPanel container = new JPanel(new BorderLayout());
        container.setBackground(UiKit.BG);

        globalLoadingOverlay = createLoadingOverlay("加载版本列表中...");
        container.add(globalLoadingOverlay, BorderLayout.CENTER);

        versionContentPanel = new JPanel();
        versionContentPanel.setLayout(new BoxLayout(versionContentPanel, BoxLayout.Y_AXIS));
        versionContentPanel.setBackground(UiKit.BG);
        versionContentPanel.setBorder(new EmptyBorder(0, 0, 0, 0));
        versionContentPanel.setVisible(false);

        releasePanel = createCollapsibleCard("正式版", true);
        releaseToggle = (JToggleButton) ((JPanel) releasePanel.getComponent(0)).getComponent(0);
        releaseListModel = new DefaultListModel<>();
        releaseVersionList = createVersionList(releaseListModel);
        releaseListScroll = createListScrollPane(releaseVersionList);
        ((JPanel) releasePanel.getComponent(1)).add(releaseListScroll);

        snapshotPanel = createCollapsibleCard("预览版", true);
        snapshotToggle = (JToggleButton) ((JPanel) snapshotPanel.getComponent(0)).getComponent(0);
        snapshotListModel = new DefaultListModel<>();
        snapshotVersionList = createVersionList(snapshotListModel);
        snapshotListScroll = createListScrollPane(snapshotVersionList);
        ((JPanel) snapshotPanel.getComponent(1)).add(snapshotListScroll);

        otherPanel = createCollapsibleCard("其他版本", true);
        otherToggle = (JToggleButton) ((JPanel) otherPanel.getComponent(0)).getComponent(0);
        otherListModel = new DefaultListModel<>();
        otherVersionList = createVersionList(otherListModel);
        otherListScroll = createListScrollPane(otherVersionList);
        ((JPanel) otherPanel.getComponent(1)).add(otherListScroll);

        versionContentPanel.add(releasePanel);
        versionContentPanel.add(Box.createVerticalStrut(UiKit.GAP_MD));
        versionContentPanel.add(snapshotPanel);
        versionContentPanel.add(Box.createVerticalStrut(UiKit.GAP_MD));
        versionContentPanel.add(otherPanel);

        container.add(versionContentPanel, BorderLayout.CENTER);
        scrollPane.setViewportView(container);

        JPanel north = new JPanel();
        north.setOpaque(false);
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.setAlignmentX(LEFT_ALIGNMENT);
        JPanel pageHeader = UiKit.pageHeader("版本下载",
                "安装原版 Minecraft，或为已安装版本添加模组加载器");
        pageHeader.setAlignmentX(LEFT_ALIGNMENT);
        JPanel filterBar = createVersionFilterBar();
        filterBar.setAlignmentX(LEFT_ALIGNMENT);
        north.add(pageHeader);
        north.add(filterBar);
        north.add(Box.createVerticalStrut(UiKit.GAP_SM));

        panel.add(north, BorderLayout.NORTH);
        panel.add(scrollPane, BorderLayout.CENTER);

        return panel;
    }

    /** 版本列表容器，高度跟着行数走 */
    private JScrollPane createListScrollPane(JList<?> list) {
        JScrollPane scrollPane = new JScrollPane(list);
        UiKit.styleScrollPane(scrollPane);
        scrollPane.getViewport().setBackground(UiKit.CARD_BG);
        scrollPane.setBorder(new EmptyBorder(0, 0, 0, 0));
        scrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        return scrollPane;
    }

    /** 列表最多显示的行数；超过后列表内部才出现滚动条。 */
    private static final int LIST_MAX_ROWS = 8;

    /** 让容器高度跟着行数走，整页只留一条滚动条 */
    private void syncListHeight(JScrollPane scrollPane, JList<?> list) {
        int rows = Math.min(Math.max(list.getModel().getSize(), 1), LIST_MAX_ROWS);
        int rowHeight = list.getFixedCellHeight() > 0
                ? list.getFixedCellHeight() : UiKit.ROW_HEIGHT;
        int height = rows * rowHeight + 2;
        scrollPane.setPreferredSize(new Dimension(100, height));
        scrollPane.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
        scrollPane.revalidate();
        scrollPane.repaint();
    }

    /** 版本列表上方的搜索 / 过滤栏。 */
    private JPanel createVersionFilterBar() {
        UiKit.RoundedPanel bar = new UiKit.RoundedPanel(UiKit.CARD_BG, 10, UiKit.BORDER, 1);
        bar.setLayout(new BorderLayout(10, 0));
        bar.setBorder(new EmptyBorder(9, 14, 9, 12));

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        left.setOpaque(false);
        JLabel searchLabel = new JLabel("搜索版本");
        searchLabel.setFont(UiKit.SMALL_FONT);
        searchLabel.setForeground(UiKit.TEXT_SECONDARY);

        versionSearchField = new JTextField(16);
        UiKit.styleTextField(versionSearchField);
        versionSearchField.setPreferredSize(new Dimension(230, UiKit.CONTROL_HEIGHT));
        versionSearchField.setToolTipText("按版本号过滤，例如 1.20 / 26.2 / snapshot");
        versionSearchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                populateVersionLists();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                populateVersionLists();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                populateVersionLists();
            }
        });
        left.add(searchLabel);
        left.add(versionSearchField);
        bar.add(left, BorderLayout.WEST);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);

        onlyInstalledBox = new JCheckBox("只看已安装");
        onlyInstalledBox.setFont(UiKit.SMALL_FONT);
        onlyInstalledBox.setOpaque(false);
        onlyInstalledBox.setForeground(UiKit.TEXT_SECONDARY);
        onlyInstalledBox.setFocusPainted(false);
        onlyInstalledBox.setToolTipText("只显示当前游戏目录里已安装的版本");
        onlyInstalledBox.addActionListener(e -> populateVersionLists());

        JButton reloadButton = UiKit.smallSecondaryButton("刷新列表");
        reloadButton.setToolTipText("重新从 Mojang 拉取版本清单");
        reloadButton.addActionListener(e -> {
            if (isLoadingVersions) {
                return;
            }
            VersionManifest.invalidate();
            loadMinecraftVersions();
        });

        JButton optiFineButton = UiKit.smallButton("安装 OptiFine", UiKit.PRIMARY);
        optiFineButton.setToolTipText(
                "为原版或 Forge 版本安装高清修复；Fabric / Quilt / NeoForge 会自动判为不兼容");
        optiFineButton.addActionListener(e -> openOptiFineDialog());

        right.add(onlyInstalledBox);
        right.add(reloadButton);
        right.add(optiFineButton);
        bar.add(right, BorderLayout.EAST);

        return bar;
    }

    private JPanel createCollapsibleCard(String title, boolean defaultExpanded) {
        UiKit.RoundedPanel card = new UiKit.RoundedPanel(UiKit.CARD_BG, 12, UiKit.BORDER, 1);
        card.setLayout(new BorderLayout());
        card.setAlignmentX(LEFT_ALIGNMENT);

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.setBorder(new CompoundBorder(
                new MatteBorder(0, 0, 1, 0, UiKit.BORDER),
                new EmptyBorder(10, 16, 10, 14)
        ));

        JToggleButton toggleButton = new JToggleButton(title, defaultExpanded);
        toggleButton.setFont(TITLE_FONT);
        toggleButton.setForeground(UiKit.TEXT);
        toggleButton.setHorizontalAlignment(SwingConstants.LEFT);
        toggleButton.setBorderPainted(false);
        toggleButton.setContentAreaFilled(false);
        toggleButton.setFocusPainted(false);
        toggleButton.setCursor(new Cursor(Cursor.HAND_CURSOR));
        UiKit.installHoverHighlight(toggleButton, UiKit.PRIMARY_PALE, 8);

        JLabel arrowLabel = new JLabel(defaultExpanded ? "▼" : "▶");
        arrowLabel.setFont(UiKit.SMALL_FONT);
        arrowLabel.setForeground(UiKit.MUTED);

        toggleButton.addActionListener(e -> {
            boolean expanded = toggleButton.isSelected();
            arrowLabel.setText(expanded ? "▼" : "▶");
            JPanel content = (JPanel) card.getComponent(1);
            content.setVisible(expanded);
            card.revalidate();
        });

        header.add(toggleButton, BorderLayout.CENTER);
        header.add(arrowLabel, BorderLayout.EAST);

        JPanel content = new JPanel(new BorderLayout());
        content.setBackground(UiKit.CARD_BG);
        content.setVisible(defaultExpanded);
        content.setBorder(new EmptyBorder(4, 10, 10, 10));

        card.add(header, BorderLayout.NORTH);
        card.add(content, BorderLayout.CENTER);

        return card;
    }

    private JList<String> createVersionList(DefaultListModel<String> model) {
        JList<String> list = new JList<>(model);
        list.setFont(LABEL_FONT);
        list.setBackground(UiKit.CARD_BG);
        list.setBorder(new EmptyBorder(2, 2, 2, 2));
        list.setFixedCellHeight(UiKit.ROW_HEIGHT);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setForeground(UiKit.TEXT);
        list.setSelectionBackground(UiKit.PRIMARY_PALE);
        list.setSelectionForeground(UiKit.PRIMARY_DARK);
        list.setCellRenderer(new VersionListCellRenderer());

        list.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && list.getSelectedValue() != null) {
                onVersionSelected(list.getSelectedValue());
                if (list != releaseVersionList) releaseVersionList.clearSelection();
                if (list != snapshotVersionList) snapshotVersionList.clearSelection();
                if (list != otherVersionList) otherVersionList.clearSelection();
            }
        });

        return list;
    }

    /** 版本行：类型图标 + 版本号 + 已安装状态胶囊。 */
    private class VersionListCellRenderer extends JPanel implements ListCellRenderer<String> {
        private final JLabel iconLabel = new JLabel();
        private final JLabel nameLabel = new JLabel();
        private final JLabel badge = UiKit.pill("已安装", UiKit.SUCCESS_DARK,
                UiKit.PRIMARY_PALE);

        private VersionListCellRenderer() {
            super(new BorderLayout(8, 0));
            setOpaque(true);
            setBorder(new EmptyBorder(3, 8, 3, 10));
            nameLabel.setFont(LABEL_FONT);
            iconLabel.setPreferredSize(new Dimension(30, UiKit.ROW_HEIGHT - 6));
            iconLabel.setHorizontalAlignment(SwingConstants.CENTER);

            JPanel left = new JPanel(new BorderLayout(6, 0));
            left.setOpaque(false);
            left.add(iconLabel, BorderLayout.WEST);
            left.add(nameLabel, BorderLayout.CENTER);

            add(left, BorderLayout.CENTER);
            add(badge, BorderLayout.EAST);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends String> list, String value,
                                                      int index, boolean isSelected,
                                                      boolean cellHasFocus) {
            nameLabel.setText(value);
            setBackground(isSelected ? UiKit.PRIMARY_PALE : UiKit.CARD_BG);
            nameLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.TEXT);

            // 正式版 / 预览版 / Alpha / Beta 各用对应小图标
            UiKit.VersionBadge type = badgeOf(value);
            iconLabel.setIcon(UiKit.versionIcon(type, 26));
            iconLabel.setToolTipText(type == null ? null : type.label);

            badge.setVisible(installedIds.contains(value));
            return this;
        }
    }

    /** 查这个版本 ID 在清单里的类型；找不到就按正式版处理 */
    private UiKit.VersionBadge badgeOf(String versionId) {
        if (versionId != null && versionBadgeIndex != null) {
            UiKit.VersionBadge indexed = versionBadgeIndex.get(versionId);
            if (indexed != null) {
                return indexed;
            }
        }
        // 清单里没有（比如刚装的自定义版本），按命名猜一下
        String id = versionId == null ? "" : versionId.toLowerCase(Locale.ROOT);
        if (id.contains("alpha")) {
            return UiKit.VersionBadge.OLD_ALPHA;
        }
        if (id.contains("beta")) {
            return UiKit.VersionBadge.OLD_BETA;
        }
        return UiKit.VersionBadge.RELEASE;
    }

    private JPanel createLoadingOverlay(String text) {
        JPanel overlay = new JPanel(new GridBagLayout());
        overlay.setBackground(new Color(255, 255, 255, 180));

        JPanel centerPanel = new JPanel();
        centerPanel.setLayout(new BoxLayout(centerPanel, BoxLayout.Y_AXIS));
        centerPanel.setBackground(new Color(255, 255, 255, 180));

        JProgressBar spinner = new JProgressBar();
        spinner.setIndeterminate(true);
        spinner.setPreferredSize(new Dimension(50, 50));
        spinner.setAlignmentX(Component.CENTER_ALIGNMENT);

        loadingText = new JLabel(text);
        loadingText.setFont(LABEL_FONT);
        loadingText.setForeground(UiKit.TEXT_SECONDARY);
        loadingText.setAlignmentX(Component.CENTER_ALIGNMENT);

        centerPanel.add(spinner);
        centerPanel.add(Box.createVerticalStrut(10));
        centerPanel.add(loadingText);

        overlay.add(centerPanel);
        overlay.setVisible(true);

        return overlay;
    }

    private void loadMinecraftVersions() {
        if (isLoadingVersions) return;

        isLoadingVersions = true;
        globalLoadingOverlay.setVisible(true);
        versionContentPanel.setVisible(false);
        loadingText.setText("正在从 Mojang 获取版本列表...");
        addLog("开始获取 Minecraft 版本清单...");

        Async.supplyThen(VersionManifest::all, versions -> {
            allVersions = versions;
            versionBadgeIndex.clear();
            for (VersionManifest.ManifestVersion entry : versions) {
                versionBadgeIndex.put(entry.id(), UiKit.VersionBadge.ofManifestType(entry.type()));
            }
            populateVersionLists();
            globalLoadingOverlay.setVisible(false);
            versionContentPanel.setVisible(true);
            isLoadingVersions = false;
            addLog("版本清单加载完成: 共 " + versions.size() + " 个版本（正式版 "
                    + releaseListModel.size() + " / 预览版 " + snapshotListModel.size()
                    + " / 其他 " + otherListModel.size() + "）");
        }, error -> {
            isLoadingVersions = false;
            loadingText.setText("加载失败: " + error.getMessage());
            addLog("版本清单加载失败: " + error.getMessage());
            JOptionPane.showMessageDialog(DownloadPanel.this,
                    "无法加载 Minecraft 版本列表\n请检查网络连接\n\n" + error.getMessage(),
                    "加载失败", JOptionPane.ERROR_MESSAGE);
            globalLoadingOverlay.setVisible(false);
        });
    }

    private void populateVersionLists() {
        releaseListModel.clear();
        snapshotListModel.clear();
        otherListModel.clear();

        if (allVersions == null || allVersions.isEmpty()) return;

        String query = versionSearchField == null ? "" : versionSearchField.getText().trim().toLowerCase(Locale.ROOT);
        boolean onlyInstalled = onlyInstalledBox != null && onlyInstalledBox.isSelected();

        for (VersionManifest.ManifestVersion entry : allVersions) {
            if (!matchesVersionFilter(entry, query, onlyInstalled)) {
                continue;
            }
            if (entry.isRelease()) {
                releaseListModel.addElement(entry.id());
            } else if (entry.isSnapshot()) {
                if (!entry.id().contains("potato") && !entry.id().contains("or_b")) {
                    snapshotListModel.addElement(entry.id());
                } else {
                    otherListModel.addElement(entry.id());
                }
            } else {
                otherListModel.addElement(entry.id());
            }
        }

        updateSectionTitle(releaseToggle, "正式版", releaseListModel.size());
        updateSectionTitle(snapshotToggle, "预览版", snapshotListModel.size());
        updateSectionTitle(otherToggle, "其他版本", otherListModel.size());

        // 列表高度跟随行数，整页只保留一条滚动条。
        syncListHeight(releaseListScroll, releaseVersionList);
        syncListHeight(snapshotListScroll, snapshotVersionList);
        syncListHeight(otherListScroll, otherVersionList);
    }

    /** 版本搜索：按版本号包含匹配，可选"只看已安装"。 */
    private boolean matchesVersionFilter(VersionManifest.ManifestVersion entry, String query, boolean onlyInstalled) {
        if (onlyInstalled && !installedIds.contains(entry.id())) {
            return false;
        }
        return query.isEmpty() || entry.id().toLowerCase(Locale.ROOT).contains(query);
    }

    private void updateSectionTitle(JToggleButton toggle, String baseTitle, int count) {
        String title = count > 0 ? baseTitle + " (" + count + ")" : baseTitle;
        toggle.setText(title);
    }

    private void onVersionSelected(String version) {
        VersionManifest.ManifestVersion selectedEntry = null;
        for (VersionManifest.ManifestVersion entry : allVersions) {
            if (entry.id().equals(version)) {
                selectedEntry = entry;
                break;
            }
        }

        if (selectedEntry == null) return;

        releaseVersionList.clearSelection();
        snapshotVersionList.clearSelection();
        otherVersionList.clearSelection();

        openInstallDialog(selectedEntry);
    }

    /** 打开 OptiFine 安装对话框 */
    private void openOptiFineDialog() {
        Window window = SwingUtilities.getWindowAncestor(this);
        addLog("打开 OptiFine 安装对话框");
        OptiFineDialog dialog = new OptiFineDialog(window, gameDir);
        dialog.setVisible(true);
        addLog("OptiFine 安装对话框已关闭");
    }

    /** 打开安装对话框：选择原版或加载器（Fabric/Quilt/Forge/NeoForge）并安装。 */
    private void openInstallDialog(VersionManifest.ManifestVersion version) {
        addLog("打开安装对话框: Minecraft " + version.id()
                + "（" + (version.isRelease() ? "正式版" : "预览版") + "）");
        Window window = SwingUtilities.getWindowAncestor(this);
        InstallGameDialog dialog = new InstallGameDialog(window, gameDir, version);
        dialog.setVisible(true);
        // 装完之后版本列表会刷新，这里补一条结束日志
        addLog("安装对话框已关闭: " + version.id());
    }

    // ========== 模组标签页 ==========
    private JPanel createModTab() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(UiKit.BG);
        panel.setBorder(BorderFactory.createEmptyBorder(UiKit.PAGE_PADDING,
                UiKit.PAGE_PADDING, UiKit.PAGE_PADDING, UiKit.PAGE_PADDING));

        JPanel contentPanel = new ScrollablePanel();
        contentPanel.setLayout(new BoxLayout(contentPanel, BoxLayout.Y_AXIS));
        contentPanel.setBackground(UiKit.BG);
        contentPanel.setAlignmentX(LEFT_ALIGNMENT);

        contentPanel.add(UiKit.pageHeader("模组下载",
                "从 Modrinth 搜索并安装 Fabric / Forge / NeoForge 模组"));

        JPanel searchCard = createCardPanel("搜索 Mod");
        JPanel searchPanel = createSearchPanel();
        searchPanel.setAlignmentX(LEFT_ALIGNMENT);
        searchPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                searchPanel.getPreferredSize().height));
        searchCard.add(searchPanel);
        searchCard.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                searchCard.getPreferredSize().height));
        contentPanel.add(searchCard);
        contentPanel.add(Box.createVerticalStrut(12));

        JPanel resultCard = createCardPanel("搜索结果");
        JPanel listContainer = createModListPanel();
        listContainer.setAlignmentX(LEFT_ALIGNMENT);
        resultCard.add(listContainer);
        resultCard.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                resultCard.getPreferredSize().height));
        contentPanel.add(resultCard);

        JScrollPane pageScroll = new JScrollPane(contentPanel);
        UiKit.styleScrollPane(pageScroll);
        pageScroll.getViewport().setBackground(UiKit.BG);
        panel.add(pageScroll, BorderLayout.CENTER);

        return panel;
    }

    private JPanel createSearchPanel() {
        JPanel wrapper = new JPanel();
        wrapper.setOpaque(false);
        wrapper.setLayout(new BoxLayout(wrapper, BoxLayout.Y_AXIS));

        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        panel.setOpaque(false);

        JLabel nameLabel = new JLabel("Mod 名称");
        nameLabel.setFont(UiKit.SMALL_FONT);
        nameLabel.setForeground(UiKit.TEXT_SECONDARY);

        modNameField = new JTextField(20);
        UiKit.styleTextField(modNameField);
        modNameField.setPreferredSize(new Dimension(240, 32));
        modNameField.setToolTipText("输入 Mod 名称，回车即可搜索");
        modNameField.addActionListener(e -> searchMods());

        searchButton = UiKit.smallButton("搜索", UiKit.PRIMARY);
        searchButton.setPreferredSize(new Dimension(80, 32));
        searchButton.addActionListener(e -> searchMods());

        JLabel targetLabel = new JLabel("下载到");
        targetLabel.setFont(UiKit.SMALL_FONT);
        targetLabel.setForeground(UiKit.TEXT_SECONDARY);

        modTargetVersionCombo = new JComboBox<>();
        modTargetVersionCombo.setPreferredSize(new Dimension(210, UiKit.CONTROL_HEIGHT));
        styleTargetCombo(modTargetVersionCombo);
        modTargetVersionCombo.setToolTipText("选择这个 Mod 装到哪个版本");
        modTargetVersionCombo.addActionListener(e -> updateModTargetHint());

        panel.add(nameLabel);
        panel.add(modNameField);
        panel.add(searchButton);
        panel.add(Box.createHorizontalStrut(10));
        panel.add(targetLabel);
        panel.add(modTargetVersionCombo);

        wrapper.add(panel);

        modTargetHintLabel = new JLabel(" ");
        modTargetHintLabel.setFont(UiKit.TINY_FONT);
        modTargetHintLabel.setForeground(UiKit.MUTED);
        modTargetHintLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        modTargetHintLabel.setBorder(new EmptyBorder(4, 8, 0, 0));
        wrapper.add(modTargetHintLabel);

        return wrapper;
    }

    /** 刷新资源页的目标目录提示 */
    private void updateResourceTargetHint() {
        if (resourceTargetHintLabel == null) {
            return;
        }
        Object selected = resourceTargetVersionCombo == null
                ? null : resourceTargetVersionCombo.getSelectedItem();
        TargetOption target = selected instanceof TargetOption option ? option : null;
        String type = resourceTypeCombo == null || resourceTypeCombo.getSelectedItem() == null
                ? "资源包" : resourceTypeCombo.getSelectedItem().toString();
        String dirName = "资源包".equals(type) ? "resourcepacks" : "shaders";
        resourceTargetHintLabel.setText("安装目录：" + targetRoot(target).resolve(dirName));
    }

    /** 刷新模组页的目标目录提示 */
    private void updateModTargetHint() {
        if (modTargetHintLabel == null) {
            return;
        }
        Object selected = modTargetVersionCombo == null
                ? null : modTargetVersionCombo.getSelectedItem();
        TargetOption target = selected instanceof TargetOption option ? option : null;
        Path root = targetRoot(target);
        modTargetHintLabel.setText("安装目录：" + root.resolve("mods"));
    }

    private JPanel createModListPanel() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setOpaque(false);
        panel.setPreferredSize(new Dimension(400, 380));

        modListModel = new DefaultListModel<>();
        modList = new JList<>(modListModel);
        modList.setCellRenderer(new ModListCellRenderer());
        modList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        modList.setBackground(UiKit.CARD_BG);
        modList.setForeground(UiKit.TEXT);
        modList.setSelectionBackground(UiKit.PRIMARY_PALE);
        modList.setSelectionForeground(UiKit.PRIMARY_DARK);
        modList.setFont(LABEL_FONT);
        modList.setFixedCellHeight(62);
        modList.setBorder(new EmptyBorder(4, 4, 4, 4));
        modList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    ModSearchResult selected = modList.getSelectedValue();
                    if (selected != null) {
                        openModDownloadDialog(selected);
                    }
                }
            }
        });

        JScrollPane listScroll = new JScrollPane(modList);
        UiKit.styleScrollPane(listScroll);
        listScroll.getViewport().setBackground(UiKit.CARD_BG);

        modLoadingOverlay = createModLoadingOverlay();
        modLoadingOverlay.setVisible(false);

        emptyStateOverlay = createEmptyStateOverlay();
        emptyStateOverlay.setVisible(true);

        JLayeredPane layeredPane = new JLayeredPane() {
            @Override
            public void doLayout() {
                for (Component child : getComponents()) {
                    child.setBounds(0, 0, getWidth(), getHeight());
                }
            }
        };
        layeredPane.setPreferredSize(new Dimension(400, 380));

        layeredPane.add(listScroll, JLayeredPane.DEFAULT_LAYER);
        layeredPane.add(modLoadingOverlay, JLayeredPane.PALETTE_LAYER);
        layeredPane.add(emptyStateOverlay, JLayeredPane.PALETTE_LAYER);

        panel.add(layeredPane, BorderLayout.CENTER);

        return panel;
    }

    private JPanel createModLoadingOverlay() {
        JPanel overlay = new JPanel(new GridBagLayout());
        overlay.setBackground(new Color(255, 255, 255, 180));

        JPanel centerPanel = new JPanel();
        centerPanel.setLayout(new BoxLayout(centerPanel, BoxLayout.Y_AXIS));
        centerPanel.setOpaque(false);

        JProgressBar spinner = new JProgressBar();
        spinner.setIndeterminate(true);
        spinner.setStringPainted(false);
        spinner.setUI(new UiKit.FlatProgressBarUI());
        spinner.setPreferredSize(new Dimension(180, 8));
        spinner.setMaximumSize(new Dimension(180, 8));
        spinner.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel label = new JLabel("正在搜索 Mod...");
        label.setFont(UiKit.SMALL_FONT);
        label.setForeground(UiKit.MUTED);
        label.setAlignmentX(Component.CENTER_ALIGNMENT);

        centerPanel.add(spinner);
        centerPanel.add(Box.createVerticalStrut(12));
        centerPanel.add(label);

        overlay.add(centerPanel);

        return overlay;
    }

    private JPanel createEmptyStateOverlay() {
        JPanel overlay = new JPanel(new GridBagLayout());
        overlay.setBackground(UiKit.CARD_BG);

        JPanel centerPanel = new JPanel();
        centerPanel.setLayout(new BoxLayout(centerPanel, BoxLayout.Y_AXIS));
        centerPanel.setOpaque(false);

        JLabel iconLabel = new JLabel("?");
        iconLabel.setFont(UiKit.font(Font.BOLD, 42));
        iconLabel.setForeground(UiKit.PRIMARY_LIGHT);
        iconLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel titleLabel = new JLabel("暂无 Mod");
        titleLabel.setFont(TITLE_FONT);
        titleLabel.setForeground(UiKit.TEXT_SECONDARY);
        titleLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel hintLabel = new JLabel("请输入 Mod 名称并点击搜索");
        hintLabel.setFont(UiKit.SMALL_FONT);
        hintLabel.setForeground(UiKit.MUTED);
        hintLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        centerPanel.add(iconLabel);
        centerPanel.add(Box.createVerticalStrut(10));
        centerPanel.add(titleLabel);
        centerPanel.add(Box.createVerticalStrut(5));
        centerPanel.add(hintLabel);

        overlay.add(centerPanel);

        return overlay;
    }

    private void searchMods() {
        String query = modNameField.getText().trim();
        if (query.isEmpty()) {
            addLog("请输入要搜索的 Mod 名称");
            return;
        }

        if (isSearchingMods) {
            addLog("正在搜索中，请稍候...");
            return;
        }

        addLog("正在搜索 Mod: " + query);
        isSearchingMods = true;
        searchButton.setEnabled(false);
        modListModel.clear();
        modLoadingOverlay.setVisible(true);
        emptyStateOverlay.setVisible(false);

        searchModsSmart(query, 30)
                .thenAccept(results -> {
                    SwingUtilities.invokeLater(() -> {
                        isSearchingMods = false;
                        searchButton.setEnabled(true);
                        modLoadingOverlay.setVisible(false);

                        if (results == null || results.isEmpty()) {
                            emptyStateOverlay.setVisible(true);
                            addLog("未找到相关 Mod");
                        } else {
                            for (ModSearchResult mod : results) {
                                modListModel.addElement(mod);
                            }
                            addLog("找到 " + results.size() + " 个 Mod");
                        }
                    });
                })
                .exceptionally(ex -> {
                    SwingUtilities.invokeLater(() -> {
                        isSearchingMods = false;
                        searchButton.setEnabled(true);
                        modLoadingOverlay.setVisible(false);
                        emptyStateOverlay.setVisible(true);
                        addLog("搜索失败: " + ex.getMessage());
                    });
                    return null;
                });
    }

    /** 目标版本对应的基础游戏版本，例如 1.20.1；根目录或读不到时返回空串 */
    /**
     * 目标版本对应的 Minecraft 版本号。
     *
     * <p>先走 ：整合包常见导出格式，
     * 没有 inheritsFrom，MC 版本藏在 clientVersion / patches / jar 里，
     * 只看继承链会拿到「黄铜协奏曲-1.2.0」这种包名，推荐就全失效了。</p>
     */
    private String targetBaseVersion(TargetOption target) {
        if (target == null || target.rootDir() || target.id().isBlank()) {
            return "";
        }
        String id = target.id();
        try {
            String deep = versionManager.resolver().deepBaseVersion(id);
            if (deep != null && !deep.isBlank()) {
                return deep.trim();
            }
        } catch (RuntimeException e) {
            // 落回下面的清单信息
        }
        try {
            return versionManager.find(id)
                    .map(version -> version.baseVersion == null ? "" : version.baseVersion.trim())
                    .orElse("");
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** 目标版本的加载器名，例如 forge；原版返回空串 */
    /** 目标版本的加载器名；深度解析能识别 patches 里的加载器 */
    private String targetLoaderName(TargetOption target) {
        if (target == null || target.rootDir() || target.id().isBlank()) {
            return "";
        }
        String id = target.id();
        try {
            LoaderType deep = versionManager.resolver().deepLoaderType(id);
            if (deep != null && deep != LoaderType.VANILLA) {
                return deep.id();
            }
        } catch (RuntimeException e) {
            // 落回清单信息
        }
        try {
            return versionManager.find(id)
                    .filter(version -> version.loader != null
                            && version.loader != LoaderType.VANILLA)
                    .map(version -> version.loader.id())
                    .orElse("");
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** 目标版本的显示文字，例如「1.20.1 · Forge」 */
    private String targetLabelOf(TargetOption target) {
        if (target == null || target.rootDir()) {
            return "";
        }
        return target.label();
    }

    private void openModDownloadDialog(ModSearchResult mod) {
        Window window = SwingUtilities.getWindowAncestor(this);
        Object selected = modTargetVersionCombo == null
                ? null : modTargetVersionCombo.getSelectedItem();
        TargetOption target = selected instanceof TargetOption option ? option : null;
        Path targetGameDir = targetRoot(target);
        Path modsDir = targetGameDir.resolve("mods");
        try {
            java.nio.file.Files.createDirectories(modsDir);
        } catch (java.io.IOException e) {
            addLog("创建 mods 目录失败: " + e.getMessage());
        }
        addLog("Mod 安装目录: " + modsDir);
        warnIfIsolationOff(target);
        lastModLogPercent = -1;

        // 从所选安装目录反推游戏版本与加载器，供弹窗按它们推荐
        String targetGameVersion = targetBaseVersion(target);
        String targetLoader = targetLoaderName(target);
        String targetLabel = targetLabelOf(target);

        ModDownloadDialog dialog = new ModDownloadDialog(
                window,
                mod.getDisplayTitle(),
                mod.slug,
                mod.iconUrl,
                modsDir.toString(),
                targetGameVersion,
                targetLoader,
                targetLabel,
                mod.author
        );

        dialog.setDownloadCallback(new ModDownloadDialog.DownloadCallback() {
            @Override
            public void onDownloadStarted(String fileName) {
                addLog("开始下载: " + fileName);
            }

            @Override
            public void onDownloadProgress(int percent) {
                // 每 25% 记一条，免得日志被进度刷屏
                int milestone = percent / 25 * 25;
                if (milestone > lastModLogPercent && milestone > 0 && milestone < 100) {
                    lastModLogPercent = milestone;
                    addLog("下载进度: " + milestone + "%");
                }
            }

            @Override
            public void onDownloadComplete(String filePath) {
                addLog("下载完成: " + filePath);
            }

            @Override
            public void onDownloadFailed(String error) {
                addLog("下载失败: " + error);
            }
        });

        dialog.setVisible(true);
    }

    // ========== 整合包标签页 ==========
    private JPanel createModpackTab() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(UiKit.BG);
        panel.setBorder(BorderFactory.createEmptyBorder(UiKit.PAGE_PADDING,
                UiKit.PAGE_PADDING, UiKit.PAGE_PADDING, UiKit.PAGE_PADDING));

        JPanel contentPanel = new ScrollablePanel();
        contentPanel.setLayout(new BoxLayout(contentPanel, BoxLayout.Y_AXIS));
        contentPanel.setBackground(UiKit.BG);
        contentPanel.setAlignmentX(LEFT_ALIGNMENT);

        contentPanel.add(UiKit.pageHeader("整合包下载",
                "一键安装自带模组与配置的整合包，适合快速开服或入坑"));

        JPanel searchCard = createCardPanel("搜索整合包");
        JPanel searchPanel = createModpackSearchPanel();
        searchPanel.setAlignmentX(LEFT_ALIGNMENT);
        searchPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                searchPanel.getPreferredSize().height));
        searchCard.add(searchPanel);
        searchCard.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                searchCard.getPreferredSize().height));
        contentPanel.add(searchCard);
        contentPanel.add(Box.createVerticalStrut(12));

        JPanel resultCard = createCardPanel("整合包列表");
        modpackResultsPanel = new JPanel();
        modpackResultsPanel.setLayout(new BoxLayout(modpackResultsPanel, BoxLayout.Y_AXIS));
        modpackResultsPanel.setBackground(UiKit.BG);

        modpackScrollPane = new JScrollPane(modpackResultsPanel);
        UiKit.styleScrollPane(modpackScrollPane);
        modpackScrollPane.getViewport().setBackground(UiKit.BG);
        modpackScrollPane.setPreferredSize(new Dimension(0, 420));
        modpackScrollPane.setMaximumSize(new Dimension(Integer.MAX_VALUE, 420));
        modpackScrollPane.setAlignmentX(LEFT_ALIGNMENT);

        resultCard.add(modpackScrollPane);
        resultCard.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                resultCard.getPreferredSize().height));
        contentPanel.add(resultCard);
        contentPanel.add(Box.createVerticalStrut(12));

        JPanel progressCard = createCardPanel("下载进度");
        JPanel progressPanel = createModpackProgressPanel();
        progressPanel.setAlignmentX(LEFT_ALIGNMENT);
        progressPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                progressPanel.getPreferredSize().height));
        progressCard.add(progressPanel);
        progressCard.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                progressCard.getPreferredSize().height));
        contentPanel.add(progressCard);

        JScrollPane pageScroll = new JScrollPane(contentPanel);
        UiKit.styleScrollPane(pageScroll);
        pageScroll.getViewport().setBackground(UiKit.BG);
        panel.add(pageScroll, BorderLayout.CENTER);

        loadPopularModpacks();

        return panel;
    }

    private JPanel createModpackSearchPanel() {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        panel.setOpaque(false);

        JLabel nameLabel = new JLabel("整合包名称");
        nameLabel.setFont(UiKit.SMALL_FONT);
        nameLabel.setForeground(UiKit.TEXT_SECONDARY);

        modpackSearchField = new JTextField(20);
        UiKit.styleTextField(modpackSearchField);
        modpackSearchField.setPreferredSize(new Dimension(280, 32));
        modpackSearchField.setToolTipText("输入整合包名称，回车即可搜索");
        modpackSearchField.addActionListener(e -> searchModpacks());

        modpackSearchButton = UiKit.smallButton("搜索", UiKit.PRIMARY);
        modpackSearchButton.setPreferredSize(new Dimension(80, 32));
        modpackSearchButton.addActionListener(e -> searchModpacks());

        modpackRefreshButton = UiKit.smallSecondaryButton("热门推荐");
        modpackRefreshButton.setPreferredSize(new Dimension(96, 32));
        modpackRefreshButton.addActionListener(e -> loadPopularModpacks());

        panel.add(nameLabel);
        panel.add(modpackSearchField);
        panel.add(modpackSearchButton);
        panel.add(modpackRefreshButton);

        return panel;
    }

    private JPanel createModpackProgressPanel() {
        JPanel panel = new JPanel(new BorderLayout(10, 6));
        panel.setOpaque(false);

        modpackProgressBar = new JProgressBar(0, 100);
        modpackProgressBar.setStringPainted(true);
        modpackProgressBar.setVisible(false);
        modpackProgressBar.setUI(new UiKit.FlatProgressBarUI());
        modpackProgressBar.setForeground(UiKit.PRIMARY);
        modpackProgressBar.setBackground(UiKit.PRIMARY_PALE);
        modpackProgressBar.setFont(UiKit.SMALL_FONT);
        modpackProgressBar.setPreferredSize(new Dimension(10, 18));

        modpackStatusLabel = new JLabel("就绪");
        modpackStatusLabel.setFont(UiKit.SMALL_FONT);
        modpackStatusLabel.setForeground(UiKit.MUTED);

        modpackCancelButton = UiKit.smallSecondaryButton("取消");
        modpackCancelButton.setVisible(false);
        modpackCancelButton.addActionListener(e -> cancelModpackDownload());

        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        buttonPanel.setOpaque(false);
        buttonPanel.add(modpackCancelButton);

        panel.add(modpackProgressBar, BorderLayout.CENTER);
        panel.add(buttonPanel, BorderLayout.EAST);
        panel.add(modpackStatusLabel, BorderLayout.SOUTH);

        return panel;
    }

    private JPanel createModpackCard(ModpackInfo info) {
        UiKit.RoundedPanel card = new UiKit.RoundedPanel(UiKit.CARD_BG, 12, UiKit.BORDER, 1);
        card.setLayout(new BorderLayout(12, 6));
        card.setBorder(new EmptyBorder(12, 14, 12, 14));
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 150));
        card.setPreferredSize(new Dimension(0, 150));

        UiKit.RoundedPanel iconBox = new UiKit.RoundedPanel(UiKit.PRIMARY_PALE, 12);
        iconBox.setLayout(new BorderLayout());
        iconBox.setPreferredSize(new Dimension(64, 64));
        iconBox.setMaximumSize(new Dimension(64, 64));
        JLabel iconLabel = new JLabel(UiKit.imageIcon("/pack.png", 40, 8));
        iconLabel.setHorizontalAlignment(SwingConstants.CENTER);
        iconBox.add(iconLabel, BorderLayout.CENTER);
        iconLabel.setIcon(UiKit.cachedRemoteIcon(info.iconUrl, 40, 8, "/pack.png", card));

        JPanel iconWrapper = new JPanel(new GridBagLayout());
        iconWrapper.setOpaque(false);
        iconWrapper.add(iconBox);

        JPanel infoPanel = new JPanel();
        infoPanel.setOpaque(false);
        infoPanel.setLayout(new BoxLayout(infoPanel, BoxLayout.Y_AXIS));

        String displayTitle = info.getDisplayTitle();
        String altTitle = info.getAltTitle();
        JLabel titleLabel = new JLabel(altTitle.isEmpty()
                ? displayTitle : displayTitle + "  " + altTitle);
        titleLabel.setFont(BOLD_FONT);
        titleLabel.setForeground(UiKit.TEXT);
        titleLabel.setToolTipText(info.title);
        titleLabel.setAlignmentX(LEFT_ALIGNMENT);

        JLabel authorLabel = new JLabel("作者：" + (info.author != null ? info.author : "未知"));
        authorLabel.setFont(UiKit.SMALL_FONT);
        authorLabel.setForeground(UiKit.MUTED);
        authorLabel.setAlignmentX(LEFT_ALIGNMENT);

        JLabel descLabel = new JLabel("<html>" + info.getShortDescription() + "</html>");
        descLabel.setFont(UiKit.SMALL_FONT);
        descLabel.setForeground(UiKit.TEXT_SECONDARY);
        descLabel.setAlignmentX(LEFT_ALIGNMENT);

        infoPanel.add(titleLabel);
        infoPanel.add(Box.createVerticalStrut(4));
        infoPanel.add(authorLabel);
        infoPanel.add(Box.createVerticalStrut(4));
        infoPanel.add(descLabel);

        JPanel tagsPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        tagsPanel.setOpaque(false);

        if (!info.gameVersions.isEmpty()) {
            tagsPanel.add(createModpackTag(info.gameVersions.get(0), UiKit.PRIMARY_DARK));
        }
        if (!info.loaders.isEmpty()) {
            String loader = info.loaders.get(0);
            Color color = loader.equalsIgnoreCase("fabric")
                    ? UiKit.PRIMARY_DARK : UiKit.DARK;
            tagsPanel.add(createModpackTag(loader, color));
        }
        tagsPanel.add(createModpackTag("下载 " + info.getFormattedDownloads(), UiKit.SUCCESS_DARK));

        JPanel rightPanel = new JPanel(new BorderLayout());
        rightPanel.setOpaque(false);
        JButton installBtn = UiKit.smallButton("安装", UiKit.PRIMARY);
        installBtn.setPreferredSize(new Dimension(76, 32));
        installBtn.addActionListener(e -> installModpack(info));
        rightPanel.add(installBtn, BorderLayout.NORTH);

        card.add(iconWrapper, BorderLayout.WEST);
        card.add(infoPanel, BorderLayout.CENTER);
        card.add(rightPanel, BorderLayout.EAST);
        card.add(tagsPanel, BorderLayout.SOUTH);

        return card;
    }

    private JLabel createModpackTag(String text, Color color) {
        JLabel label = UiKit.pill(text, color, UiKit.mix(color, Color.WHITE, 0.88f));
        label.setFont(UiKit.TINY_FONT);
        return label;
    }

    private void loadPopularModpacks() {
        showModpackLoading();

        modpackService().getPopularModpacksAsync(50)
                .thenAccept(this::displayModpacks)
                .exceptionally(ex -> {
                    SwingUtilities.invokeLater(() -> {
                        showModpackError("加载失败: " + ex.getMessage());
                    });
                    return null;
                });
    }

    private void searchModpacks() {
        String query = modpackSearchField.getText().trim();
        if (query.isEmpty()) {
            loadPopularModpacks();
            return;
        }

        showModpackLoading();

        searchModpacksSmart(query, 50)
                .thenAccept(this::displayModpacks)
                .exceptionally(ex -> {
                    SwingUtilities.invokeLater(() -> {
                        showModpackError("搜索失败: " + ex.getMessage());
                    });
                    return null;
                });
    }

    /**
     * 智能搜索整合包：含中文时走麦块，否则用 Modrinth。
     *
     * <p>麦块命中后仍会去 Modrinth 补一次详情，因为安装流程需要
     * Modrinth 的版本与文件信息；只在 Modrinth 查不到时退回纯麦块结果。</p>
     */
    private CompletableFuture<List<ModpackInfo>> searchModpacksSmart(String query, int limit) {
        if (!MinekuaiService.containsChinese(query)) {
            return modpackService().searchModpacksAsync(query, limit, 0);
        }

        addLog("中文关键词，使用麦块开放 API 搜索整合包: " + query);
        return minekuaiService.searchAsync(MinekuaiService.Group.MODPACK, query, limit)
                .thenCompose(hits -> {
                    if (hits.isEmpty()) {
                        addLog("麦块未命中，回退到 Modrinth");
                        return modpackService().searchModpacksAsync(query, limit, 0);
                    }

                    List<ModpackInfo> results = new ArrayList<>();
                    for (MinekuaiService.SearchHit hit : hits) {
                        ModpackInfo info = new ModpackInfo();
                        info.slug = hit.slug;
                        info.id = hit.slug;
                        info.title = hit.title == null ? hit.slug : hit.title;
                        info.titleZh = hit.titleZh == null ? "" : hit.titleZh;
                        info.description = hit.description;
                        info.descriptionZh = hit.descriptionZh == null ? "" : hit.descriptionZh;
                        info.downloads = hit.downloads;
                        info.follows = hit.follows;
                        info.iconUrl = hit.iconUrl;
                        info.source = "麦块";
                        if (hit.categories != null) {
                            info.loaders = hit.loaders == null ? new ArrayList<>() : hit.loaders;
                        }
                        results.add(info);
                    }
                    addLog("麦块命中 " + results.size() + " 个整合包");
                    return CompletableFuture.completedFuture(results);
                });
    }

    private void showModpackLoading() {
        SwingUtilities.invokeLater(() -> {
            modpackResultsPanel.removeAll();
            JLabel loadingLabel = new JLabel("加载中...", SwingConstants.CENTER);
            loadingLabel.setFont(LABEL_FONT);
            loadingLabel.setForeground(Color.GRAY);
            loadingLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
            modpackResultsPanel.add(loadingLabel);
            modpackResultsPanel.revalidate();
            modpackResultsPanel.repaint();
        });
    }

    private void showModpackError(String message) {
        SwingUtilities.invokeLater(() -> {
            modpackResultsPanel.removeAll();
            JLabel errorLabel = new JLabel(message, SwingConstants.CENTER);
            errorLabel.setFont(LABEL_FONT);
            errorLabel.setForeground(UiKit.DANGER);
            errorLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
            modpackResultsPanel.add(errorLabel);
            modpackResultsPanel.revalidate();
            modpackResultsPanel.repaint();
        });
    }

    /** 给整合包补中文标题与简介 */
    private void fillModpackTranslations(List<ModpackInfo> modpacks) {
        if (modpacks == null || modpacks.isEmpty()) {
            return;
        }
        List<String> slugs = new ArrayList<>();
        for (ModpackInfo info : modpacks) {
            if (info.slug != null && !info.slug.isBlank()) {
                slugs.add(info.slug);
            }
        }
        if (slugs.isEmpty()) {
            return;
        }
        minekuaiService.translateAllAsync(MinekuaiService.Group.MODPACK, slugs)
                .thenAccept(translations -> {
                    SwingUtilities.invokeLater(() -> {
                        int applied = 0;
                        for (ModpackInfo info : modpacks) {
                            MinekuaiService.Translation translation = translations.get(info.slug);
                            if (translation == null) {
                                continue;
                            }
                            if (translation.hasTitle()) {
                                info.titleZh = translation.titleZh;
                                applied++;
                            }
                            if (translation.hasDescription()) {
                                info.descriptionZh = translation.descriptionZh;
                            }
                        }
                        if (applied > 0) {
                            addLog("已获取 " + applied + " 个整合包的中文翻译");
                            // 重建卡片以显示中文
                            displayModpacks(modpacks);
                        }
                    });
                })
                .exceptionally(ex -> {
                    addLog("获取整合包翻译失败: " + ex.getMessage());
                    return null;
                });
    }

    /** 当前这批整合包是否已经请求过翻译，避免翻译回来重建卡片时又触发一次 */
    private List<ModpackInfo> translatedModpacks = null;

    private void displayModpacks(List<ModpackInfo> modpacks) {
        SwingUtilities.invokeLater(() -> {
            modpackResultsPanel.removeAll();

            if (modpacks == null || modpacks.isEmpty()) {
                JLabel emptyLabel = new JLabel("没有找到整合包", SwingConstants.CENTER);
                emptyLabel.setFont(LABEL_FONT);
                emptyLabel.setForeground(Color.GRAY);
                emptyLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
                modpackResultsPanel.add(emptyLabel);
            } else {
                for (ModpackInfo info : modpacks) {
                    modpackResultsPanel.add(createModpackCard(info));
                    modpackResultsPanel.add(Box.createVerticalStrut(10));
                }
            }

            modpackResultsPanel.revalidate();
            modpackResultsPanel.repaint();

            // 首次渲染后去补中文，翻译回来会再调一次本方法
            if (modpacks != null && !modpacks.isEmpty() && modpacks != translatedModpacks) {
                translatedModpacks = modpacks;
                fillModpackTranslations(modpacks);
            }
        });
    }

    private void installModpack(ModpackInfo info) {
        if (isDownloadingModpack) {
            JOptionPane.showMessageDialog(this, "正在下载中，请稍后...", "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }

        JDialog loadingDialog = new JDialog(SwingUtilities.getWindowAncestor(this), "获取版本信息", Dialog.ModalityType.APPLICATION_MODAL);
        loadingDialog.setSize(300, 150);
        loadingDialog.setLocationRelativeTo(this);
        JLabel loadingLabel = new JLabel("正在获取版本列表...", SwingConstants.CENTER);
        loadingLabel.setFont(LABEL_FONT);
        loadingDialog.add(loadingLabel);

        modpackService().getVersionsAsync(info.slug)
                .thenAccept(versions -> {
                    SwingUtilities.invokeLater(() -> {
                        loadingDialog.dispose();
                        if (versions == null || versions.isEmpty()) {
                            JOptionPane.showMessageDialog(this,
                                    "未找到可用的版本",
                                    "错误", JOptionPane.ERROR_MESSAGE);
                            return;
                        }
                        showVersionSelectionDialog(info, versions);
                    });
                })
                .exceptionally(ex -> {
                    SwingUtilities.invokeLater(() -> {
                        loadingDialog.dispose();
                        JOptionPane.showMessageDialog(this,
                                "获取版本失败: " + ex.getMessage(),
                                "错误", JOptionPane.ERROR_MESSAGE);
                    });
                    return null;
                });
    }

    private void showVersionSelectionDialog(ModpackInfo info, List<ModpackVersion> versions) {
        JDialog versionDialog = new JDialog(SwingUtilities.getWindowAncestor(this), "选择版本 - " + info.title, Dialog.ModalityType.APPLICATION_MODAL);
        versionDialog.setSize(500, 400);
        versionDialog.setLocationRelativeTo(this);

        DefaultListModel<ModpackVersion> listModel = new DefaultListModel<>();
        for (ModpackVersion v : versions) {
            listModel.addElement(v);
        }

        JList<ModpackVersion> versionList = new JList<>(listModel);
        versionList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        versionList.setFont(LABEL_FONT);
        versionList.setBackground(UiKit.CARD_BG);
        versionList.setFixedCellHeight(34);
        versionList.setSelectionBackground(UiKit.PRIMARY_PALE);
        versionList.setSelectionForeground(UiKit.PRIMARY_DARK);
        versionList.setCellRenderer(new VersionRowRenderer<ModpackVersion>() {
            @Override
            String versionOf(ModpackVersion v) {
                return v.versionNumber;
            }

            @Override
            UiKit.VersionBadge badgeOf(ModpackVersion v) {
                return UiKit.badgeOfType(v.versionType);
            }

            @Override
            String metaOf(ModpackVersion v) {
                return loaderText(v.loaders) + "-" + gameText(v.gameVersions);
            }
        });

        JButton installBtn = createStyledButton("安装", UiKit.SUCCESS, Color.WHITE);
        installBtn.setEnabled(false);

        versionList.addListSelectionListener(e -> {
            installBtn.setEnabled(versionList.getSelectedValue() != null);
        });

        installBtn.addActionListener(e -> {
            ModpackVersion selectedVersion = versionList.getSelectedValue();
            if (selectedVersion != null) {
                versionDialog.dispose();
                startInstallation(info, selectedVersion.id);
            }
        });

        JButton cancelBtn = createStyledButton("取消", UiKit.TEXT_SECONDARY, Color.WHITE);
        cancelBtn.addActionListener(e -> versionDialog.dispose());

        JPanel buttonPanel = new JPanel(new FlowLayout());
        buttonPanel.add(installBtn);
        buttonPanel.add(cancelBtn);

        versionDialog.setLayout(new BorderLayout());
        versionDialog.add(new JScrollPane(versionList), BorderLayout.CENTER);
        versionDialog.add(buttonPanel, BorderLayout.SOUTH);
        versionDialog.setVisible(true);
    }

    private void startInstallation(ModpackInfo info, String versionId) {
        isDownloadingModpack = true;
        currentModpackSlug = info.slug;

        modpackProgressBar.setVisible(true);
        modpackProgressBar.setValue(0);
        modpackCancelButton.setVisible(true);
        modpackStatusLabel.setText("正在准备安装: " + info.title);

        modpackService().installModpackAsync(info.slug, versionId,
                        this::onModpackLog,
                        this::onModpackProgress)
                .thenRun(() -> {
                    SwingUtilities.invokeLater(() -> {
                        modpackStatusLabel.setText("安装完成: " + info.title);
                        modpackProgressBar.setVisible(false);
                        modpackCancelButton.setVisible(false);
                        isDownloadingModpack = false;

                        // 让启动页与版本列表立刻看到新装的版本
                        VersionEvents.fireVersionsChanged();

                        JOptionPane.showMessageDialog(DownloadPanel.this,
                                "整合包 \"" + info.title + "\" 安装完成！\n\n请在「启动」标签页中选择对应的版本启动游戏。",
                                "安装成功", JOptionPane.INFORMATION_MESSAGE);
                    });
                })
                .exceptionally(ex -> {
                    SwingUtilities.invokeLater(() -> {
                        modpackStatusLabel.setText("安装失败: " + ex.getMessage());
                        modpackProgressBar.setVisible(false);
                        modpackCancelButton.setVisible(false);
                        isDownloadingModpack = false;

                        JOptionPane.showMessageDialog(DownloadPanel.this,
                                "安装失败: " + ex.getMessage(),
                                "安装失败", JOptionPane.ERROR_MESSAGE);
                    });
                    return null;
                });
    }

    private void onModpackLog(String message) {
        SwingUtilities.invokeLater(() -> {
            modpackStatusLabel.setText(message);
            addLog("[整合包] " + message);
        });
    }

    private void onModpackProgress(int percent) {
        SwingUtilities.invokeLater(() -> {
            modpackProgressBar.setValue(percent);
            modpackProgressBar.setString(percent + "%");
        });
    }

    private void cancelModpackDownload() {
        isDownloadingModpack = false;
        modpackProgressBar.setVisible(false);
        modpackCancelButton.setVisible(false);
        modpackStatusLabel.setText("已取消下载");
        addLog("已取消整合包下载");
    }

    // ========== 资源与光影标签页 ==========
    private JPanel createResourceTab() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(UiKit.BG);
        panel.setBorder(BorderFactory.createEmptyBorder(UiKit.PAGE_PADDING,
                UiKit.PAGE_PADDING, UiKit.PAGE_PADDING, UiKit.PAGE_PADDING));

        JPanel contentPanel = new ScrollablePanel();
        contentPanel.setLayout(new BoxLayout(contentPanel, BoxLayout.Y_AXIS));
        contentPanel.setBackground(UiKit.BG);
        contentPanel.setAlignmentX(LEFT_ALIGNMENT);

        contentPanel.add(UiKit.pageHeader("资源与光影下载",
                "从 Modrinth 搜索并安装资源包与光影到对应游戏目录"));

        contentPanel.add(Box.createVerticalStrut(12));

        // 类型筛选 + 搜索栏
        JPanel topCard = UiKit.card("搜索资源");
        topCard.setAlignmentX(LEFT_ALIGNMENT);
        topCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, topCard.getPreferredSize().height));

        JPanel topRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        topRow.setOpaque(false);

        JLabel typeLabel = new JLabel("类型：");
        typeLabel.setFont(UiKit.SMALL_FONT);
        typeLabel.setForeground(UiKit.TEXT_SECONDARY);

        resourceTypeCombo = new JComboBox<>(new String[]{"资源包", "光影"});
        resourceTypeCombo.setFont(UiKit.LABEL_FONT);
        resourceTypeCombo.setPreferredSize(new Dimension(110, UiKit.CONTROL_HEIGHT));
        UiKit.styleComboBox(resourceTypeCombo);
        resourceTypeCombo.addActionListener(e -> updateResourceTargetHint());

        JLabel searchLabel = new JLabel("名称：");
        searchLabel.setFont(UiKit.SMALL_FONT);
        searchLabel.setForeground(UiKit.TEXT_SECONDARY);

        resourceSearchField = new JTextField(20);
        UiKit.styleTextField(resourceSearchField);
        resourceSearchField.setPreferredSize(new Dimension(220, UiKit.CONTROL_HEIGHT));
        resourceSearchField.setToolTipText("输入资源名称，回车即可搜索");
        resourceSearchField.addActionListener(e -> searchResources());

        resourceSearchButton = UiKit.smallButton("搜索", UiKit.PRIMARY);
        resourceSearchButton.setPreferredSize(new Dimension(70, UiKit.CONTROL_HEIGHT));
        resourceSearchButton.addActionListener(e -> searchResources());

        JLabel targetLabel = new JLabel("下载到");
        targetLabel.setFont(UiKit.SMALL_FONT);
        targetLabel.setForeground(UiKit.TEXT_SECONDARY);

        resourceTargetVersionCombo = new JComboBox<>();
        resourceTargetVersionCombo.setPreferredSize(new Dimension(210, UiKit.CONTROL_HEIGHT));
        styleTargetCombo(resourceTargetVersionCombo);
        resourceTargetVersionCombo.setToolTipText("选择资源包 / 光影装到哪个版本");
        resourceTargetVersionCombo.addActionListener(e -> updateResourceTargetHint());

        topRow.add(typeLabel);
        topRow.add(resourceTypeCombo);
        topRow.add(Box.createHorizontalStrut(10));
        topRow.add(searchLabel);
        topRow.add(resourceSearchField);
        topRow.add(resourceSearchButton);
        topRow.add(Box.createHorizontalStrut(10));
        topRow.add(targetLabel);
        topRow.add(resourceTargetVersionCombo);

        topCard.add(topRow);

        resourceTargetHintLabel = new JLabel(" ");
        resourceTargetHintLabel.setFont(UiKit.TINY_FONT);
        resourceTargetHintLabel.setForeground(UiKit.MUTED);
        resourceTargetHintLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        topCard.add(resourceTargetHintLabel);

        contentPanel.add(topCard);
        contentPanel.add(Box.createVerticalStrut(12));

        // 结果列表卡片
        JPanel resultCard = createCardPanel("搜索结果");
        resultCard.setAlignmentX(LEFT_ALIGNMENT);
        resultCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, resultCard.getPreferredSize().height));

        resourceListModel = new DefaultListModel<>();
        resourceList = new JList<>(resourceListModel);
        resourceList.setCellRenderer(new ResourceListCellRenderer());
        resourceList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        resourceList.setBackground(UiKit.CARD_BG);
        resourceList.setForeground(UiKit.TEXT);
        resourceList.setSelectionBackground(UiKit.PRIMARY_PALE);
        resourceList.setSelectionForeground(UiKit.PRIMARY_DARK);
        resourceList.setFont(LABEL_FONT);
        resourceList.setFixedCellHeight(62);
        resourceList.setBorder(new EmptyBorder(4, 4, 4, 4));
        resourceList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    downloadSelectedResource();
                }
            }
        });

        resourceScrollPane = new JScrollPane(resourceList);
        UiKit.styleScrollPane(resourceScrollPane);
        resourceScrollPane.getViewport().setBackground(UiKit.CARD_BG);
        resourceScrollPane.setPreferredSize(new Dimension(0, 300));
        resourceScrollPane.setMaximumSize(new Dimension(Integer.MAX_VALUE, 300));

        resultCard.add(resourceScrollPane);
        resultCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, resultCard.getPreferredSize().height));
        contentPanel.add(resultCard);
        contentPanel.add(Box.createVerticalStrut(12));

        // 下载控制卡片
        JPanel dlCard = UiKit.card("下载控制");
        dlCard.setAlignmentX(LEFT_ALIGNMENT);
        dlCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, dlCard.getPreferredSize().height));

        JPanel dlRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        dlRow.setOpaque(false);

        resourceStatusLabel = new JLabel("就绪");
        resourceStatusLabel.setFont(UiKit.SMALL_FONT);
        resourceStatusLabel.setForeground(UiKit.MUTED);

        resourceProgressBar = new JProgressBar(0, 100);
        resourceProgressBar.setStringPainted(true);
        resourceProgressBar.setVisible(false);
        resourceProgressBar.setUI(new UiKit.FlatProgressBarUI());
        resourceProgressBar.setForeground(UiKit.PRIMARY);
        resourceProgressBar.setBackground(UiKit.PRIMARY_PALE);
        resourceProgressBar.setFont(UiKit.SMALL_FONT);
        resourceProgressBar.setPreferredSize(new Dimension(200, 18));

        resourceCancelButton = UiKit.smallSecondaryButton("取消");
        resourceCancelButton.setVisible(false);
        resourceCancelButton.addActionListener(e -> cancelResourceDownload());

        dlRow.add(resourceStatusLabel);
        dlRow.add(Box.createHorizontalStrut(12));
        dlRow.add(resourceProgressBar);
        dlRow.add(Box.createHorizontalStrut(12));
        dlRow.add(resourceCancelButton);
        dlCard.add(dlRow);
        contentPanel.add(dlCard);
        contentPanel.add(Box.createVerticalGlue());

        JScrollPane pageScroll = new JScrollPane(contentPanel);
        UiKit.styleScrollPane(pageScroll);
        pageScroll.getViewport().setBackground(UiKit.BG);
        panel.add(pageScroll, BorderLayout.CENTER);

        return panel;
    }

    /** 资源行：名称 + 简介 + 下载量。 */
    private static class ResourceListCellRenderer extends JPanel implements ListCellRenderer<ModrinthService.ModSearchResult> {
        private final JLabel iconLabel = new JLabel();
        private final JLabel titleLabel = new JLabel();
        private final JLabel descLabel = new JLabel();
        private final JLabel downloadsLabel = new JLabel();

        private ResourceListCellRenderer() {
            super(new BorderLayout(12, 2));
            setOpaque(true);
            setBorder(new EmptyBorder(7, 14, 7, 14));

            // 左侧图标：与整合包卡片的圆角图标框保持同一视觉。
            UiKit.RoundedPanel iconBox = new UiKit.RoundedPanel(UiKit.PRIMARY_PALE, 12);
            iconBox.setLayout(new BorderLayout());
            iconBox.setPreferredSize(new Dimension(44, 44));
            iconBox.add(iconLabel, BorderLayout.CENTER);
            iconLabel.setHorizontalAlignment(SwingConstants.CENTER);
            iconLabel.setVerticalAlignment(SwingConstants.CENTER);

            titleLabel.setFont(BOLD_FONT);
            descLabel.setFont(UiKit.SMALL_FONT);
            downloadsLabel.setFont(UiKit.TINY_FONT);

            JPanel textPanel = new JPanel();
            textPanel.setOpaque(false);
            textPanel.setLayout(new BoxLayout(textPanel, BoxLayout.Y_AXIS));
            textPanel.add(titleLabel);
            textPanel.add(Box.createVerticalStrut(2));
            textPanel.add(descLabel);

            add(iconBox, BorderLayout.WEST);
            add(textPanel, BorderLayout.CENTER);
            add(downloadsLabel, BorderLayout.EAST);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends ModrinthService.ModSearchResult> list,
                                                      ModrinthService.ModSearchResult resource, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            iconLabel.setIcon(UiKit.cachedRemoteIcon(resource.iconUrl, 32, 8,
                    "/pack.png", list));

            // 有中文标题就显示中文，原名作为副标题
            String displayTitle = resource.getDisplayTitle();
            String altTitle = resource.getAltTitle();
            titleLabel.setText(altTitle.isEmpty() ? displayTitle : displayTitle + "  " + altTitle);
            titleLabel.setToolTipText(resource.title);

            descLabel.setText(resource.getShortDescription());
            descLabel.setToolTipText(resource.getDisplayDescription());
            downloadsLabel.setText("↓ " + resource.getFormattedDownloads());

            setBackground(isSelected ? UiKit.PRIMARY_PALE : UiKit.CARD_BG);
            titleLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.TEXT);
            descLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.TEXT_SECONDARY);
            downloadsLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.MUTED);
            return this;
        }
    }

    private void searchResources() {
        String query = resourceSearchField.getText().trim();
        if (query.isEmpty()) {
            addLog("请输入要搜索的资源名称");
            return;
        }

        if (isSearchingMods) {
            addLog("正在搜索中，请稍候...");
            return;
        }

        String type = resourceTypeCombo.getSelectedItem().toString();
        String projectType = "资源包".equals(type) ? "resourcepack" : "shader";

        addLog("正在搜索 " + type + ": " + query);
        isSearchingMods = true;
        resourceSearchButton.setEnabled(false);
        resourceListModel.clear();
        resourceStatusLabel.setText("正在搜索...");

        searchResourcesSmart(query, projectType, 30)
                .thenAccept(results -> {
                    SwingUtilities.invokeLater(() -> {
                        isSearchingMods = false;
                        resourceSearchButton.setEnabled(true);
                        resourceStatusLabel.setText("就绪");

                        if (results.isEmpty()) {
                            resourceStatusLabel.setText("未找到" + type);
                            addLog("未找到 " + type + ": " + query);
                        } else {
                            for (ModrinthService.ModSearchResult r : results) {
                                resourceListModel.addElement(r);
                            }
                            addLog("找到 " + results.size() + " 个 " + type);
                        }
                    });
                })
                .exceptionally(ex -> {
                    SwingUtilities.invokeLater(() -> {
                        isSearchingMods = false;
                        resourceSearchButton.setEnabled(true);
                        resourceStatusLabel.setText("搜索失败");
                        addLog("搜索失败: " + ex.getMessage());
                    });
                    return null;
                });
    }

    /**
     * 智能搜索 Mod。
     *
     * <p>Modrinth 对中文关键词几乎不可用（例如「机械动力」只能命中 4 条），
     * 所以查询词含中文时改走麦块开放 API，再把结果转成同一套数据结构；
     * 麦块不可用或没结果时回退到 Modrinth。</p>
     */
    private CompletableFuture<List<ModSearchResult>> searchModsSmart(String query, int limit) {
        if (!MinekuaiService.containsChinese(query)) {
            return modrinthService.searchModsAsync(query, limit, 0)
                    .thenApply(results -> {
                        fillTranslations(results, "mod");
                        return results;
                    });
        }

        addLog("中文关键词，使用麦块开放 API 搜索: " + query);
        return minekuaiService.searchAsync(MinekuaiService.Group.MOD, query, limit)
                .thenCompose(hits -> {
                    if (hits.isEmpty()) {
                        addLog("麦块未命中，回退到 Modrinth");
                        return modrinthService.searchModsAsync(query, limit, 0)
                                .thenApply(results -> {
                                    fillTranslations(results, "mod");
                                    return results;
                                });
                    }
                    return CompletableFuture.completedFuture(convertHits(hits, "mod"));
                });
    }

    /**
     * 智能搜索资源包 / 光影。
     *
     * <p>判定与 Mod 相同：含中文走麦块。资源包与光影在麦块是两组端点，
     * Modrinth 的 project_type 恰好能对应上。</p>
     */
    private CompletableFuture<List<ModrinthService.ModSearchResult>> searchResourcesSmart(
            String query, String projectType, int limit) {
        if (!MinekuaiService.containsChinese(query)) {
            return modrinthService.searchModsAsync(query, limit, 0, projectType)
                    .thenApply(results -> {
                        fillTranslations(results, projectType);
                        return results;
                    });
        }

        MinekuaiService.Group group = MinekuaiService.groupOf(projectType);
        addLog("中文关键词，使用麦块开放 API 搜索" + group.label + ": " + query);
        return minekuaiService.searchAsync(group, query, limit)
                .thenCompose(hits -> {
                    if (hits.isEmpty()) {
                        addLog("麦块未命中，回退到 Modrinth");
                        return modrinthService.searchModsAsync(query, limit, 0, projectType)
                                .thenApply(results -> {
                                    fillTranslations(results, projectType);
                                    return results;
                                });
                    }
                    return CompletableFuture.completedFuture(convertHits(hits, projectType));
                });
    }

    /** 把麦块的命中结果转成界面通用的搜索结果结构 */
    private List<ModSearchResult> convertHits(List<MinekuaiService.SearchHit> hits,
                                              String projectType) {
        List<ModSearchResult> results = new ArrayList<>();
        for (MinekuaiService.SearchHit hit : hits) {
            ModSearchResult result = new ModSearchResult();
            result.slug = hit.slug;
            result.title = hit.title == null ? hit.slug : hit.title;
            result.titleZh = hit.titleZh == null ? "" : hit.titleZh;
            result.description = hit.description;
            result.descriptionZh = hit.descriptionZh == null ? "" : hit.descriptionZh;
            result.downloads = hit.downloads;
            result.follows = hit.follows;
            result.iconUrl = hit.iconUrl;
            result.projectType = projectType;
            result.categories = hit.categories == null ? new ArrayList<>() : hit.categories;
            results.add(result);
        }
        return results;
    }

    /**
     * 用麦块开放 API 给搜索结果补中文标题与简介。
     *
     * <p>列表已经先渲染出来了，翻译到一条刷新一条，不阻塞搜索。</p>
     */
    private void fillTranslations(List<ModrinthService.ModSearchResult> results, String projectType) {
        if (results == null || results.isEmpty()) {
            return;
        }
        MinekuaiService.Group group = MinekuaiService.groupOf(projectType);
        List<String> slugs = new ArrayList<>();
        for (ModrinthService.ModSearchResult result : results) {
            if (result.slug != null && !result.slug.isBlank()) {
                slugs.add(result.slug);
            }
        }
        if (slugs.isEmpty()) {
            return;
        }

        minekuaiService.translateAllAsync(group, slugs).thenAccept(translations -> {
            SwingUtilities.invokeLater(() -> {
                int applied = 0;
                for (ModrinthService.ModSearchResult result : results) {
                    MinekuaiService.Translation translation = translations.get(result.slug);
                    if (translation == null) {
                        continue;
                    }
                    if (translation.hasTitle()) {
                        result.titleZh = translation.titleZh;
                        applied++;
                    }
                    if (translation.hasDescription()) {
                        result.descriptionZh = translation.descriptionZh;
                    }
                }
                if (applied > 0) {
                    addLog("已获取 " + applied + " 条中文翻译（麦块开放 API）");
                    // 让列表重绘一次，显示中文名
                    if (modList != null) {
                        modList.repaint();
                    }
                    if (resourceList != null) {
                        resourceList.repaint();
                    }
                }
            });
        }).exceptionally(ex -> {
            addLog("获取中文翻译失败: " + ex.getMessage());
            return null;
        });
    }

    private void cancelResourceDownload() {
        // 资源下载通常较小，不单独取消；重置UI状态
        resourceProgressBar.setVisible(false);
        resourceCancelButton.setVisible(false);
        resourceStatusLabel.setText("就绪");
        addLog("资源下载已停止");
    }

    /** 下载选中的资源（资源包/光影）到所选版本对应的文件夹。 */
    private void downloadSelectedResource() {
        ModrinthService.ModSearchResult selected = resourceList.getSelectedValue();
        if (selected == null) {
            addLog("请先选择一个资源");
            return;
        }

        String type = resourceTypeCombo.getSelectedItem().toString();
        String targetDirName = "资源包".equals(type) ? "resourcepacks" : "shaders";
        Object chosen = resourceTargetVersionCombo == null
                ? null : resourceTargetVersionCombo.getSelectedItem();
        TargetOption target = chosen instanceof TargetOption option ? option : null;
        Path targetDir = targetRoot(target).resolve(targetDirName);
        try {
            java.nio.file.Files.createDirectories(targetDir);
        } catch (java.io.IOException e) {
            addLog("创建 " + targetDirName + " 目录失败: " + e.getMessage());
            return;
        }
        addLog("资源安装目录: " + targetDir);
        warnIfIsolationOff(target);

        // 获取版本列表（包含版本号）
        addLog("正在获取 " + selected.title + " 版本信息...");
        modrinthService.getModVersionsAsync(selected.slug)
                .thenAccept(versions -> {
                    SwingUtilities.invokeLater(() -> {
                        if (versions == null || versions.isEmpty()) {
                            addLog("未找到 " + selected.title + " 的版本信息");
                            return;
                        }
                        showResourceVersionDialog(selected, versions, targetDirName, targetDir);
                    });
                })
                .exceptionally(ex -> {
                    SwingUtilities.invokeLater(() -> {
                        addLog("获取版本信息失败: " + ex.getMessage());
                    });
                    return null;
                });
    }

    /** 资源版本选择对话框。 */
    private void showResourceVersionDialog(ModrinthService.ModSearchResult resource,
                                           List<ModrinthService.ModVersion> versions,
                                           String targetDirName, Path targetDir) {
        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(this),
                "选择版本 - " + resource.title, Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setSize(500, 400);
        dialog.setLocationRelativeTo(this);

        DefaultListModel<ModrinthService.ModVersion> listModel = new DefaultListModel<>();
        for (ModrinthService.ModVersion v : versions) {
            listModel.addElement(v);
        }

        JList<ModrinthService.ModVersion> versionList = new JList<>(listModel);
        versionList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        versionList.setFont(LABEL_FONT);
        versionList.setBackground(UiKit.CARD_BG);
        versionList.setFixedCellHeight(34);
        versionList.setSelectionBackground(UiKit.PRIMARY_PALE);
        versionList.setSelectionForeground(UiKit.PRIMARY_DARK);
        versionList.setCellRenderer(new VersionRowRenderer<ModrinthService.ModVersion>() {
            @Override
            String versionOf(ModrinthService.ModVersion v) {
                return v.versionNumber;
            }

            @Override
            UiKit.VersionBadge badgeOf(ModrinthService.ModVersion v) {
                return UiKit.badgeOfType(v.versionType);
            }

            @Override
            String metaOf(ModrinthService.ModVersion v) {
                return loaderText(v.loaders) + "-" + gameText(v.gameVersions);
            }
        });

        JButton installBtn = createStyledButton("下载", UiKit.SUCCESS, Color.WHITE);
        installBtn.setEnabled(false);

        versionList.addListSelectionListener(e -> {
            installBtn.setEnabled(versionList.getSelectedValue() != null);
        });

        installBtn.addActionListener(e -> {
            ModrinthService.ModVersion selectedVersion = versionList.getSelectedValue();
            if (selectedVersion != null) {
                dialog.dispose();
                downloadResourceFile(resource, selectedVersion.id, targetDirName, targetDir);
            }
        });

        JButton cancelBtn = createStyledButton("取消", UiKit.TEXT_SECONDARY, Color.WHITE);
        cancelBtn.addActionListener(e -> dialog.dispose());

        JPanel buttonPanel = new JPanel(new FlowLayout());
        buttonPanel.add(installBtn);
        buttonPanel.add(cancelBtn);

        dialog.setLayout(new BorderLayout());
        dialog.add(new JScrollPane(versionList), BorderLayout.CENTER);
        dialog.add(buttonPanel, BorderLayout.SOUTH);
        dialog.setVisible(true);
    }

    /** 下载单个资源文件（资源包/光影 zip）。 */
    private void downloadResourceFile(ModrinthService.ModSearchResult resource,
                                      String versionId,
                                      String targetDirName, Path targetDir) {
        // 获取版本详情以找到下载 URL
        modrinthService.getModVersionsAsync(resource.slug)
                .thenAccept(versions -> {
                    ModrinthService.ModVersion selectedVersion = null;
                    for (ModrinthService.ModVersion v : versions) {
                        if (v.id.equals(versionId)) {
                            selectedVersion = v;
                            break;
                        }
                    }

                    if (selectedVersion == null) {
                        SwingUtilities.invokeLater(() -> {
                            addLog("未找到版本: " + versionId);
                        });
                        return;
                    }

                    ModrinthService.ModFile file = selectedVersion.getPrimaryFile();
                    if (file == null) {
                        SwingUtilities.invokeLater(() -> {
                            addLog("版本 " + versionId + " 没有可下载的文件");
                        });
                        return;
                    }

                    resourceProgressBar.setVisible(true);
                    resourceProgressBar.setValue(0);
                    resourceCancelButton.setVisible(true);
                    resourceStatusLabel.setText("正在下载 " + resource.title + " ...");
                    addLog("开始下载 " + resource.title + " → " + targetDirName + "/");
                    lastResourceLogPercent = -1;

                    modrinthService.downloadModVersionAsync(selectedVersion, targetDir,
                            progress -> SwingUtilities.invokeLater(() -> {
                                int percent = (int) progress.percentage;
                                resourceProgressBar.setValue(percent);
                                resourceProgressBar.setString(percent + "%");
                                resourceStatusLabel.setText(progress.fileName);
                                int milestone = percent / 25 * 25;
                                if (milestone > lastResourceLogPercent
                                        && milestone > 0 && milestone < 100) {
                                    lastResourceLogPercent = milestone;
                                    addLog("下载进度: " + milestone + "%");
                                }
                            })
                    ).thenAccept(savedPath -> {
                        SwingUtilities.invokeLater(() -> {
                            resourceProgressBar.setVisible(false);
                            resourceCancelButton.setVisible(false);
                            resourceStatusLabel.setText("下载完成");
                            addLog("已下载 " + resource.title + " 到 " + targetDirName + ": " + savedPath.getFileName());
                            JOptionPane.showMessageDialog(DownloadPanel.this,
                                    "资源下载完成！\n文件: " + savedPath.getFileName() + "\n位置: " + targetDir,
                                    "下载完成", JOptionPane.INFORMATION_MESSAGE);
                        });
                    }).exceptionally(ex -> {
                        SwingUtilities.invokeLater(() -> {
                            resourceProgressBar.setVisible(false);
                            resourceCancelButton.setVisible(false);
                            resourceStatusLabel.setText("下载失败");
                            addLog("下载失败: " + ex.getMessage());
                            JOptionPane.showMessageDialog(DownloadPanel.this,
                                    "下载失败: " + ex.getMessage(),
                                    "下载失败", JOptionPane.ERROR_MESSAGE);
                        });
                        return null;
                    });
                });
    }

    // ========== 辅助方法 ==========
    /** Mod 搜索结果行：图标 + 标题 + 简介 + 下载量。 */
    private static class ModListCellRenderer extends JPanel implements ListCellRenderer<ModSearchResult> {
        private final JLabel iconLabel = new JLabel();
        private final JLabel titleLabel = new JLabel();
        private final JLabel descLabel = new JLabel();
        private final JLabel downloadsLabel = new JLabel();

        private ModListCellRenderer() {
            super(new BorderLayout(12, 2));
            setOpaque(true);
            setBorder(new EmptyBorder(7, 14, 7, 14));

            // 左侧图标：与整合包卡片的圆角图标框保持同一视觉。
            UiKit.RoundedPanel iconBox = new UiKit.RoundedPanel(UiKit.PRIMARY_PALE, 12);
            iconBox.setLayout(new BorderLayout());
            iconBox.setPreferredSize(new Dimension(44, 44));
            iconBox.add(iconLabel, BorderLayout.CENTER);
            iconLabel.setHorizontalAlignment(SwingConstants.CENTER);
            iconLabel.setVerticalAlignment(SwingConstants.CENTER);

            titleLabel.setFont(BOLD_FONT);
            descLabel.setFont(UiKit.SMALL_FONT);
            downloadsLabel.setFont(UiKit.TINY_FONT);

            JPanel textPanel = new JPanel();
            textPanel.setOpaque(false);
            textPanel.setLayout(new BoxLayout(textPanel, BoxLayout.Y_AXIS));
            textPanel.add(titleLabel);
            textPanel.add(Box.createVerticalStrut(2));
            textPanel.add(descLabel);

            add(iconBox, BorderLayout.WEST);
            add(textPanel, BorderLayout.CENTER);
            add(downloadsLabel, BorderLayout.EAST);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends ModSearchResult> list,
                                                      ModSearchResult mod, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            iconLabel.setIcon(UiKit.cachedRemoteIcon(mod.iconUrl, 32, 8,
                    "/pack.png", list));

            // 有中文标题就显示中文，原名放到提示里
            String displayTitle = mod.getDisplayTitle();
            String altTitle = mod.getAltTitle();
            titleLabel.setText(altTitle.isEmpty() ? displayTitle : displayTitle + "  " + altTitle);
            titleLabel.setToolTipText(mod.title);

            descLabel.setText(mod.getShortDescription());
            descLabel.setToolTipText(mod.getDisplayDescription());
            downloadsLabel.setText("↓ " + mod.getFormattedDownloads());

            setBackground(isSelected ? UiKit.PRIMARY_PALE : UiKit.CARD_BG);
            titleLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.TEXT);
            descLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.TEXT_SECONDARY);
            downloadsLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.MUTED);
            return this;
        }
    }

    /**
     * 版本行的通用渲染器：左侧「类型图标 + 版本号」，右侧「加载器-游戏版本」。
     *
     * <p>整合包、光影、资源包三处版本选择共用，保证格式一致。</p>
     */
    private abstract static class VersionRowRenderer<T> extends JPanel
            implements ListCellRenderer<T> {

        private final JLabel iconLabel = new JLabel();
        private final JLabel versionLabel = new JLabel();
        private final JLabel metaLabel = new JLabel();

        VersionRowRenderer() {
            super(new BorderLayout(8, 0));
            setOpaque(true);
            setBorder(new EmptyBorder(4, 10, 4, 12));

            iconLabel.setPreferredSize(new Dimension(28, 26));
            iconLabel.setHorizontalAlignment(SwingConstants.CENTER);
            versionLabel.setFont(UiKit.LABEL_FONT);
            metaLabel.setFont(UiKit.SMALL_FONT);

            JPanel left = new JPanel(new BorderLayout(8, 0));
            left.setOpaque(false);
            left.add(iconLabel, BorderLayout.WEST);
            left.add(versionLabel, BorderLayout.CENTER);

            add(left, BorderLayout.CENTER);
            add(metaLabel, BorderLayout.EAST);
        }

        abstract String versionOf(T value);

        abstract UiKit.VersionBadge badgeOf(T value);

        abstract String metaOf(T value);

        @Override
        public Component getListCellRendererComponent(JList<? extends T> list, T value,
                                                      int index, boolean isSelected,
                                                      boolean cellHasFocus) {
            setBackground(isSelected ? UiKit.PRIMARY_PALE : UiKit.CARD_BG);
            versionLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.TEXT);
            metaLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.TEXT_SECONDARY);

            if (value == null) {
                iconLabel.setIcon(null);
                versionLabel.setText("");
                metaLabel.setText("");
                return this;
            }

            iconLabel.setIcon(UiKit.versionIcon(badgeOf(value), 24));
            versionLabel.setText(versionOf(value));
            metaLabel.setText(metaOf(value));
            return this;
        }
    }

    /** 加载器列表转显示文字 */
    private static String loaderText(List<String> loaders) {
        if (loaders == null || loaders.isEmpty()) {
            return "通用";
        }
        return loaders.stream()
                .map(DownloadPanel::loaderDisplayName)
                .distinct()
                .collect(java.util.stream.Collectors.joining(" / "));
    }

    /** 游戏版本列表转显示文字 */
    private static String gameText(List<String> games) {
        if (games == null || games.isEmpty()) {
            return "未知";
        }
        return String.join(", ", games);
    }

    /** 加载器显示名 */
    private static String loaderDisplayName(String loader) {
        if (loader == null) {
            return "通用";
        }
        return switch (loader.toLowerCase(Locale.ROOT)) {
            case "fabric" -> "Fabric";
            case "forge" -> "Forge";
            case "neoforge" -> "NeoForge";
            case "quilt" -> "Quilt";
            case "liteloader" -> "LiteLoader";
            case "rift" -> "Rift";
            case "datapack" -> "数据包";
            case "iris" -> "Iris";
            case "optifine" -> "OptiFine";
            default -> loader;
        };
    }

    /** 内容跟着视口宽度伸展 */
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

    /** 加一条下载日志，同时打到标准输出 */
    private void addLog(String message) {
        System.out.println("[DownloadPanel] " + message);
        String line = "[" + new java.text.SimpleDateFormat("HH:mm:ss")
                .format(new java.util.Date()) + "] " + message + "\n";
        SwingUtilities.invokeLater(() -> {
            if (downloadLogArea == null) {
                return;
            }
            JScrollBar bar = downloadLogScroll == null
                    ? null : downloadLogScroll.getVerticalScrollBar();
            boolean atBottom = bar == null
                    || bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum() - 24;

            downloadLogArea.append(line);
            downloadLogEntries++;
            updateDownloadLogCount();
            trimDownloadLog();

            if (atBottom) {
                downloadLogArea.setCaretPosition(downloadLogArea.getDocument().getLength());
            }
        });
    }

    /** 日志超过上限时删除最前面的若干行。 */
    private void trimDownloadLog() {
        if (downloadLogArea == null) {
            return;
        }
        javax.swing.text.Document document = downloadLogArea.getDocument();
        int excessLines = downloadLogArea.getLineCount() - LOG_MAX_LINES;
        if (excessLines <= 0) {
            return;
        }
        try {
            int cutOffset = downloadLogArea.getLineStartOffset(excessLines);
            document.remove(0, cutOffset);
        } catch (javax.swing.text.BadLocationException | RuntimeException ignored) {
            // 裁剪失败不影响后续日志追加
        }
    }
}