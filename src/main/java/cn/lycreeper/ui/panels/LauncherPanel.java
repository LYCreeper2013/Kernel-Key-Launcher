package cn.lycreeper.ui.panels;

import cn.lycreeper.core.Async;
import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.core.TaskMonitor;
import cn.lycreeper.launch.CrashReport;
import cn.lycreeper.launch.GameLauncher;
import cn.lycreeper.launch.LaunchOptions;
import cn.lycreeper.launch.MissingJavaException;
import cn.lycreeper.ui.CustomHomePanel;
import cn.lycreeper.ui.VersionEvents;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.ui.dialogs.CrashReportDialog;
import cn.lycreeper.ui.dialogs.JavaDownloadDialog;
import cn.lycreeper.ui.dialogs.ProfilesDialog;
import cn.lycreeper.ui.dialogs.ToolsDialog;
import cn.lycreeper.ui.dialogs.VersionManagerDialog;
import cn.lycreeper.util.LaunchProfile;
import cn.lycreeper.util.LaunchProfileManager;
import cn.lycreeper.util.HeadService;
import cn.lycreeper.util.JavaUtil;
import cn.lycreeper.util.MicrosoftAuthenticator;
import cn.lycreeper.version.LoaderType;
import cn.lycreeper.version.VersionManager;
import javax.swing.*;
import javax.swing.border.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

public class LauncherPanel extends JPanel {
    // UI 组件
    private JComboBox<VersionManager.InstalledVersion> gameVersionCombo;
    private JTextArea outputArea;
    private JScrollPane logScrollPane;
    private JButton launchButton;
    private JButton refreshButton;
    private JButton manageButton;
    private JComboBox<JavaEntry> javaPathCombo;
    private JTextField minMemoryText;
    private JTextField maxMemoryText;
    private JRadioButton offlineRadio;
    private JRadioButton microsoftRadio;
    private JTextField offlineNameText;
    private JProgressBar progressBar;
    private JLabel modLoaderStatusLabel;
    private JCheckBox gameOutputCheckbox;

    // 启动配置文件
    private JComboBox<LaunchProfile> profileCombo;
    private JButton profileManagerButton;

    /** 左右分栏和右栏，自定义主页要换掉右栏内容 */
    private JSplitPane splitPane;
    private JPanel rightPanel;

    /**
     * 页面跳转回调：参数是目标页面的 key（"launch" / "download" / …）。
     *
     * 面板本身不知道标题栏导航怎么实现，主窗口在构造后把它注入进来，
     * 这样「设置」这类跨页跳转就不必依赖对话框或窗口祖先查找。
     */
    private java.util.function.Consumer<String> pageNavigator;

    /** 由 MainWindow 注入，用于跳转到其它顶级页面。 */
    public void setPageNavigator(java.util.function.Consumer<String> pageNavigator) {
        this.pageNavigator = pageNavigator;
    }

    // 登录面板
    private JPanel loginCard;
    private JPanel offlinePanel;
    private JPanel microsoftPanel;

    // 微软登录相关
    private JLabel microsoftAvatarLabel;
    private JButton microsoftLoginBtn;
    private JButton microsoftCancelBtn;
    private JLabel microsoftStatusLabel;
    private JLabel microsoftUsernameLabel;
    private JLabel microsoftUUIDLabel;

    // 数据
    private final LauncherConfig config = LauncherConfig.get();
    private Path gameDir;
    private VersionManager versionManager;
    private MicrosoftAuthenticator authenticator;
    private MicrosoftAuthenticator.MicrosoftAccount microsoftAccount;
    private boolean isLaunching = false;
    /** 最近一次启动实际使用的游戏目录，崩溃报告需要到隔离目录里找。 */
    private Path lastLaunchDir;
    /** 刷新 Java 下拉框时别触发 action，免得把自动选择写回配置 */
    private boolean updatingJavaCombo = false;

    // 颜色主题（PCL 调色板，见 UiKit）
    //
    // 只放不随主题色变的中性色，主题色直接读 UiKit
    // 就固化了旧值，换了主题色后本页面依然显示老配色。
    private static final Color WARNING_COLOR = UiKit.WARNING;
    private static final Color BG_COLOR = UiKit.BG;
    private static final Color CARD_BG = UiKit.CARD_BG;
    private static final Color BORDER_COLOR = UiKit.BORDER;
    private static final Font LABEL_FONT = UiKit.LABEL_FONT;
    private static final Font BOLD_FONT = UiKit.BOLD_FONT;
    private static final Font TITLE_FONT = UiKit.TITLE_FONT;

    /** 统一间距和尺寸，别再写零散数字 */
    private static final int GAP_XS = UiKit.GAP_XS;
    private static final int GAP_SM = UiKit.GAP_SM;
    private static final int GAP_MD = UiKit.GAP_MD;
    private static final int GAP_LG = UiKit.GAP_LG;
    private static final int CONTROL_HEIGHT = UiKit.CONTROL_HEIGHT;
    private static final int PAGE_PADDING = UiKit.PAGE_PADDING;

    /** Java 下拉框里的一个条目（版本号在扫描时已探明，切换时无需再起子进程）。 */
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
                return "Java " + version + " (" + type + ") · " + path;
            }
            return path;
        }
    }

    public LauncherPanel() {
        applyGameDir();
        setLayout(new BorderLayout());
        setBackground(BG_COLOR);
        initUI();
        loadJavaVersions();
        loadGameVersions();

        // 其它面板安装了新版本 / 改了游戏目录之后自动刷新
        VersionEvents.onVersionsChanged(this::loadGameVersions);
        // 设置里改了自定义主页就重建右栏
        VersionEvents.onPersonalizationChanged(this::refreshCustomHome);
        VersionEvents.onSettingsChanged(this::onSettingsChanged);
    }

    /** 根据配置定位游戏目录（设置里改过游戏目录后需要重新调用）。 */
    private void applyGameDir() {
        gameDir = config.resolveGameDir();
        versionManager = new VersionManager(gameDir);
        try {
            LauncherPaths.createDirectories(gameDir);
        } catch (RuntimeException ignored) {
            // 目录创建失败时启动阶段会给出更明确的错误
        }
    }

    private void onSettingsChanged() {
        Path previous = gameDir;
        applyGameDir();
        if (!gameDir.equals(previous)) {
            addLog("游戏目录已切换为: " + gameDir);
        }
        addLog("版本隔离: " + (config.isVersionIsolation()
                ? "已开启（每个版本独立目录）"
                : "已关闭（所有版本共用游戏目录）"));
        loadJavaVersions();
        loadGameVersions();
    }

    private void initUI() {
        UiKit.installGlobalTheme();

        JPanel mainPanel = new JPanel(new BorderLayout(10, 10));
        mainPanel.setBackground(BG_COLOR);
        mainPanel.setBorder(BorderFactory.createEmptyBorder(PAGE_PADDING, PAGE_PADDING, PAGE_PADDING, PAGE_PADDING));

        JPanel topPanel = createTopPanel();
        JPanel leftPanel = createLeftPanel();
        rightPanel = createRightPanel();

        JScrollPane leftScroll = new JScrollPane(leftPanel,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        leftScroll.setBorder(new EmptyBorder(0, 0, 0, 0));
        leftScroll.setOpaque(false);
        leftScroll.getViewport().setOpaque(false);
        leftScroll.getVerticalScrollBar().setUnitIncrement(18);

        splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftScroll, rightPanel);
        splitPane.setDividerLocation(445);
        splitPane.setResizeWeight(0);
        UiKit.styleSplitPane(splitPane);

        mainPanel.add(topPanel, BorderLayout.NORTH);
        mainPanel.add(splitPane, BorderLayout.CENTER);

        add(mainPanel);

        installShortcuts();

        addLog("KKMCL Java 版启动器已启动");
        addLog("游戏目录: " + gameDir);
        addLog("版本隔离: " + (config.isVersionIsolation()
                ? "已开启（每个版本独立目录）"
                : "已关闭（所有版本共用游戏目录）"));

        // 尝试自动登录
        tryAutoLogin();
    }

    private void setDefaultFont() {
        UiKit.installGlobalTheme();
    }

    /** 顶部工具条：左边选版本，右边放操作 */
    private JPanel createTopPanel() {
        UiKit.RoundedPanel topPanel = new UiKit.RoundedPanel(CARD_BG, 12, BORDER_COLOR, 1);
        topPanel.setLayout(new BorderLayout(12, 0));
        topPanel.setBorder(new EmptyBorder(14, PAGE_PADDING, 14, PAGE_PADDING));

        // 启动配置文件管理按钮
        profileManagerButton = UiKit.smallSecondaryButton("配置管理");
        profileManagerButton.setToolTipText("新建、编辑或删除启动配置文件");
        profileManagerButton.addActionListener(e -> openProfileManager());

        refreshProfileCombo();

        JPanel leftRow = new JPanel();
        leftRow.setOpaque(false);
        leftRow.setLayout(new BoxLayout(leftRow, BoxLayout.X_AXIS));

        JLabel versionLabel = new JLabel("游戏版本");
        versionLabel.setFont(UiKit.SMALL_BOLD_FONT);
        versionLabel.setForeground(UiKit.TEXT_SECONDARY);
        versionLabel.setAlignmentY(Component.CENTER_ALIGNMENT);

        gameVersionCombo = new JComboBox<>();
        gameVersionCombo.setPreferredSize(new Dimension(250, CONTROL_HEIGHT));
        gameVersionCombo.setMaximumSize(new Dimension(250, CONTROL_HEIGHT));
        gameVersionCombo.setMinimumSize(new Dimension(170, CONTROL_HEIGHT));
        gameVersionCombo.setAlignmentY(Component.CENTER_ALIGNMENT);
        UiKit.styleComboBox(gameVersionCombo);
        gameVersionCombo.setToolTipText("已安装的版本；可在「下载」页安装新版本 (F5 刷新)");
        gameVersionCombo.addActionListener(e -> {
            VersionManager.InstalledVersion selected =
                    (VersionManager.InstalledVersion) gameVersionCombo.getSelectedItem();
            if (selected != null) {
                config.setLastVersion(selected.id);
            }
            updateModLoaderStatus();
        });

        // 模组加载器状态标签
        modLoaderStatusLabel = UiKit.pill("原版 Minecraft", UiKit.PRIMARY_DARK, UiKit.PRIMARY_PALE);
        modLoaderStatusLabel.setAlignmentY(Component.CENTER_ALIGNMENT);
        modLoaderStatusLabel.setToolTipText("当前版本使用的模组加载器");

        leftRow.add(versionLabel);
        leftRow.add(Box.createHorizontalStrut(GAP_SM));
        leftRow.add(gameVersionCombo);
        leftRow.add(Box.createHorizontalStrut(GAP_SM));
        leftRow.add(modLoaderStatusLabel);
        leftRow.add(Box.createHorizontalStrut(GAP_LG));

        // 启动配置文件选择器
        JLabel profileLabel = new JLabel("配置文件");
        profileLabel.setFont(UiKit.SMALL_BOLD_FONT);
        profileLabel.setForeground(UiKit.TEXT_SECONDARY);
        profileLabel.setAlignmentY(Component.CENTER_ALIGNMENT);

        profileCombo = new JComboBox<>();
        profileCombo.setPreferredSize(new Dimension(200, CONTROL_HEIGHT));
        profileCombo.setMaximumSize(new Dimension(200, CONTROL_HEIGHT));
        profileCombo.setMinimumSize(new Dimension(120, CONTROL_HEIGHT));
        profileCombo.setAlignmentY(Component.CENTER_ALIGNMENT);
        UiKit.styleComboBox(profileCombo);
        profileCombo.setToolTipText("选择启动配置文件；可在设置中保存/切换不同的启动参数");
        profileCombo.addActionListener(e -> {
            LaunchProfile selected = (LaunchProfile) profileCombo.getSelectedItem();
            if (selected != null) {
                config.setActiveProfileId(selected.id);
                try {
                    config.save();
                } catch (RuntimeException ignored) {
                }
                addLog("已切换启动配置: " + selected.name);
            }
        });

        leftRow.add(profileLabel);
        leftRow.add(Box.createHorizontalStrut(GAP_SM));
        leftRow.add(profileCombo);

        JPanel rightRow = new JPanel();
        rightRow.setOpaque(false);
        rightRow.setLayout(new BoxLayout(rightRow, BoxLayout.X_AXIS));

        refreshButton = UiKit.smallSecondaryButton("刷新");
        refreshButton.setToolTipText("重新扫描已安装的版本 (F5)");
        refreshButton.addActionListener(e -> loadGameVersions());

        manageButton = UiKit.smallSecondaryButton("版本管理");
        manageButton.setToolTipText("删除 / 校验修复 / 打开已安装的版本");
        manageButton.addActionListener(e -> openVersionManager());

        JButton toolsButton = UiKit.smallSecondaryButton("工具");
        toolsButton.setToolTipText("模组管理、存档备份、快速联机与常用目录 (Ctrl+M)");
        toolsButton.addActionListener(e -> openTools());

        rightRow.add(refreshButton);
        rightRow.add(Box.createHorizontalStrut(GAP_SM));
        rightRow.add(manageButton);
        rightRow.add(Box.createHorizontalStrut(GAP_SM));
        rightRow.add(toolsButton);
        rightRow.add(Box.createHorizontalStrut(GAP_SM));
        rightRow.add(profileManagerButton);

        topPanel.add(leftRow, BorderLayout.WEST);
        topPanel.add(rightRow, BorderLayout.EAST);
        return topPanel;
    }

    private JPanel createLeftPanel() {
        JPanel leftPanel = new ScrollablePanel();
        leftPanel.setLayout(new BoxLayout(leftPanel, BoxLayout.Y_AXIS));
        leftPanel.setBackground(BG_COLOR);
        leftPanel.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, PAGE_PADDING));

        // Java 设置卡片
        JPanel javaCard = createCardPanel("Java 设置");
        JPanel javaBox = new JPanel();
        javaBox.setOpaque(false);
        javaBox.setLayout(new BoxLayout(javaBox, BoxLayout.Y_AXIS));
        javaBox.setAlignmentX(LEFT_ALIGNMENT);

        JPanel javaRow = new JPanel(new BorderLayout(10, 0));
        javaRow.setOpaque(false);
        JLabel javaLabel = new JLabel("Java 路径");
        javaLabel.setFont(UiKit.SMALL_FONT);
        javaLabel.setForeground(UiKit.TEXT_SECONDARY);
        javaLabel.setPreferredSize(new Dimension(72, 20));

        javaPathCombo = new JComboBox<>();
        javaPathCombo.setPreferredSize(new Dimension(260, CONTROL_HEIGHT));
        javaPathCombo.setToolTipText("启动游戏使用的 Java；留空则由启动器自动挑选");
        UiKit.styleComboBox(javaPathCombo);
        javaPathCombo.addActionListener(e -> {
            if (updatingJavaCombo) {
                return;
            }
            JavaEntry entry = (JavaEntry) javaPathCombo.getSelectedItem();
            if (entry != null) {
                // 空路径 = 自动选择；也写回配置，切回自动后不会残留旧路径
                config.setJavaPath(entry.path());
            }
        });

        JPanel javaButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        javaButtons.setOpaque(false);
        JButton browseJavaBtn = UiKit.smallSecondaryButton("浏览…");
        browseJavaBtn.setToolTipText("手动选择 java 可执行文件");
        browseJavaBtn.addActionListener(e -> pickJavaPath());
        JButton downloadJavaBtn = UiKit.smallButton("下载 Java…", UiKit.PRIMARY);
        downloadJavaBtn.setToolTipText("本机没有合适的 Java？让启动器自动下载 Temurin JRE");
        downloadJavaBtn.addActionListener(e -> openJavaDownload(guessRequiredJava()));
        javaButtons.add(browseJavaBtn);
        javaButtons.add(downloadJavaBtn);

        javaRow.add(javaLabel, BorderLayout.WEST);
        javaRow.add(javaPathCombo, BorderLayout.CENTER);
        javaRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, CONTROL_HEIGHT));
        javaButtons.setMaximumSize(new Dimension(Integer.MAX_VALUE, CONTROL_HEIGHT));
        javaBox.add(javaRow);
        javaBox.add(Box.createVerticalStrut(GAP_SM));
        javaBox.add(javaButtons);
        javaCard.add(javaBox);
        javaCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, javaCard.getPreferredSize().height));

        // 内存设置卡片
        JPanel memoryCard = createCardPanel("内存设置");
        JPanel memoryBox = new JPanel();
        memoryBox.setOpaque(false);
        memoryBox.setLayout(new BoxLayout(memoryBox, BoxLayout.Y_AXIS));
        memoryBox.setAlignmentX(LEFT_ALIGNMENT);

        JPanel memoryRow = new JPanel();
        memoryRow.setOpaque(false);
        memoryRow.setLayout(new BoxLayout(memoryRow, BoxLayout.X_AXIS));

        JLabel minLabel = new JLabel("最小");
        minLabel.setFont(UiKit.SMALL_FONT);
        minLabel.setForeground(UiKit.TEXT_SECONDARY);
        minMemoryText = new JTextField(String.valueOf(config.getMinMemoryMb()), 5);
        UiKit.styleTextField(minMemoryText);
        minMemoryText.setHorizontalAlignment(JTextField.RIGHT);
        minMemoryText.setPreferredSize(new Dimension(66, CONTROL_HEIGHT));
        minMemoryText.setMaximumSize(new Dimension(66, CONTROL_HEIGHT));
        JLabel mbLabel1 = new JLabel("MB");
        mbLabel1.setFont(UiKit.SMALL_FONT);
        mbLabel1.setForeground(UiKit.MUTED);

        JLabel maxLabel = new JLabel("最大");
        maxLabel.setFont(UiKit.SMALL_FONT);
        maxLabel.setForeground(UiKit.TEXT_SECONDARY);
        maxMemoryText = new JTextField(String.valueOf(config.getMaxMemoryMb()), 5);
        UiKit.styleTextField(maxMemoryText);
        maxMemoryText.setHorizontalAlignment(JTextField.RIGHT);
        maxMemoryText.setPreferredSize(new Dimension(66, CONTROL_HEIGHT));
        maxMemoryText.setMaximumSize(new Dimension(66, CONTROL_HEIGHT));
        JLabel mbLabel2 = new JLabel("MB");
        mbLabel2.setFont(UiKit.SMALL_FONT);
        mbLabel2.setForeground(UiKit.MUTED);

        FocusAdapter memorySaver = new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                saveMemoryToConfig();
            }
        };
        minMemoryText.addFocusListener(memorySaver);
        maxMemoryText.addFocusListener(memorySaver);

        memoryRow.add(minLabel);
        memoryRow.add(Box.createHorizontalStrut(8));
        memoryRow.add(minMemoryText);
        memoryRow.add(Box.createHorizontalStrut(5));
        memoryRow.add(mbLabel1);
        memoryRow.add(Box.createHorizontalStrut(18));
        memoryRow.add(maxLabel);
        memoryRow.add(Box.createHorizontalStrut(8));
        memoryRow.add(maxMemoryText);
        memoryRow.add(Box.createHorizontalStrut(5));
        memoryRow.add(mbLabel2);
        memoryRow.add(Box.createHorizontalGlue());

        // 内存预设按钮
        JPanel presetRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        presetRow.setOpaque(false);
        JLabel presetLabel = new JLabel("预设");
        presetLabel.setFont(UiKit.SMALL_FONT);
        presetLabel.setForeground(UiKit.MUTED);
        JButton presetBtn1 = UiKit.chipButton("2 GB");
        JButton presetBtn2 = UiKit.chipButton("4 GB");
        JButton presetBtn3 = UiKit.chipButton("8 GB");

        presetBtn1.addActionListener(e -> {
            maxMemoryText.setText("2048");
            saveMemoryToConfig();
        });
        presetBtn2.addActionListener(e -> {
            maxMemoryText.setText("4096");
            saveMemoryToConfig();
        });
        presetBtn3.addActionListener(e -> {
            maxMemoryText.setText("8192");
            saveMemoryToConfig();
        });

        presetRow.add(presetLabel);
        presetRow.add(presetBtn1);
        presetRow.add(presetBtn2);
        presetRow.add(presetBtn3);

        memoryRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, CONTROL_HEIGHT));
        presetRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, CONTROL_HEIGHT));
        memoryBox.add(memoryRow);
        memoryBox.add(Box.createVerticalStrut(GAP_SM));
        memoryBox.add(presetRow);
        memoryCard.add(memoryBox);
        memoryCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, memoryCard.getPreferredSize().height));

        // 登录设置卡片
        loginCard = createCardPanel("登录设置");
        JPanel loginPanel = createLoginPanel();
        loginCard.add(loginPanel);
        loginCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, loginCard.getPreferredSize().height));

        // 进度条
        progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        progressBar.setFont(UiKit.SMALL_FONT);
        progressBar.setPreferredSize(new Dimension(10, 18));
        progressBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 18));
        progressBar.setAlignmentX(LEFT_ALIGNMENT);
        progressBar.setVisible(false);

        // 启动按钮
        launchButton = createLaunchButton();

        JPanel launchArea = new JPanel();
        launchArea.setOpaque(false);
        launchArea.setLayout(new BoxLayout(launchArea, BoxLayout.Y_AXIS));
        launchArea.setBorder(new EmptyBorder(0, 0, GAP_XS, 0));
        launchArea.setAlignmentX(LEFT_ALIGNMENT);
        launchArea.add(progressBar);
        launchArea.add(Box.createVerticalStrut(GAP_SM));
        launchArea.add(launchButton);
        launchArea.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                launchArea.getPreferredSize().height));

        leftPanel.add(javaCard);
        leftPanel.add(Box.createVerticalStrut(GAP_LG));
        leftPanel.add(memoryCard);
        leftPanel.add(Box.createVerticalStrut(GAP_LG));
        leftPanel.add(loginCard);
        leftPanel.add(Box.createVerticalStrut(GAP_LG));
        leftPanel.add(launchArea);
        leftPanel.add(Box.createVerticalGlue());

        return leftPanel;
    }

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

    private JButton createLaunchButton() {
        JButton button = UiKit.primaryButton("启动游戏");
        // 16px 比正文大一点，够醒目又不笨重
        button.setFont(UiKit.font(Font.BOLD, 16));
        button.setAlignmentX(LEFT_ALIGNMENT);
        button.setPreferredSize(new Dimension(200, 44));
        button.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        button.addActionListener(e -> launchGame());
        button.setToolTipText("启动游戏 (Ctrl+Enter)");
        return button;
    }

    private JPanel createLoginPanel() {
        JPanel loginPanel = new JPanel();
        loginPanel.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
        loginPanel.setBackground(CARD_BG);
        loginPanel.setLayout(new BoxLayout(loginPanel, BoxLayout.Y_AXIS));

        // 登录方式选择
        JPanel radioPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 15, 5));
        radioPanel.setBackground(CARD_BG);

        offlineRadio = new JRadioButton("离线登录", true);
        microsoftRadio = new JRadioButton("正版登录");
        offlineRadio.setFont(LABEL_FONT);
        microsoftRadio.setFont(LABEL_FONT);
        offlineRadio.setBackground(CARD_BG);
        microsoftRadio.setBackground(CARD_BG);

        ButtonGroup loginGroup = new ButtonGroup();
        loginGroup.add(offlineRadio);
        loginGroup.add(microsoftRadio);
        offlineRadio.addActionListener(e -> switchLoginPanel());
        microsoftRadio.addActionListener(e -> switchLoginPanel());

        radioPanel.add(offlineRadio);
        radioPanel.add(microsoftRadio);
        radioPanel.add(Box.createHorizontalGlue());

        // 离线登录面板
        offlinePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4));
        offlinePanel.setBackground(CARD_BG);
        JLabel nameLabel = new JLabel("玩家名");
        nameLabel.setFont(UiKit.SMALL_FONT);
        nameLabel.setForeground(UiKit.TEXT_SECONDARY);
        String savedName = config.getOfflineUsername();
        offlineNameText = new JTextField(savedName.isBlank() ? "Player" : savedName, 15);
        UiKit.styleTextField(offlineNameText);
        offlineNameText.setPreferredSize(new Dimension(190, CONTROL_HEIGHT));
        offlineNameText.setToolTipText("离线模式玩家名（下次启动时自动记住）");
        offlineNameText.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                config.setOfflineUsername(offlineNameText.getText().trim());
            }
        });
        offlinePanel.add(nameLabel);
        offlinePanel.add(offlineNameText);

        // 微软登录面板
        microsoftPanel = createMicrosoftPanel();
        microsoftPanel.setVisible(false);

        loginPanel.add(radioPanel);
        loginPanel.add(offlinePanel);
        loginPanel.add(microsoftPanel);
        loginPanel.setAlignmentX(LEFT_ALIGNMENT);

        return loginPanel;
    }

    private void tryAutoLogin() {
        new Thread(() -> {
            if (MicrosoftAuthenticator.loadAccount() != null) {
                MicrosoftAuthenticator autoAuth = new MicrosoftAuthenticator(new MicrosoftAuthenticator.LoginCallback() {
                    @Override
                    public void onLog(String message) {
                        addLog("[自动登录] " + message);
                    }

                    @Override
                    public void onWaitingForCode(String userCode, String verificationUri) {
                        // 自动登录不需要设备代码
                    }

                    @Override
                    public void onSuccess(MicrosoftAuthenticator.MicrosoftAccount account) {
                        SwingUtilities.invokeLater(() -> {
                            applyMicrosoftAccount(account, "自动登录成功");
                            addLog("[成功] 自动登录成功: " + account.username);

                            // 自动切换到正版登录模式
                            microsoftRadio.setSelected(true);
                            switchLoginPanel();
                        });
                    }

                    @Override
                    public void onError(String error) {
                        SwingUtilities.invokeLater(() -> {
                            addLog("[失败] 自动登录失败: " + error);
                            microsoftStatusLabel.setText("自动登录失败，请手动登录");
                            // 切换到离线模式
                            offlineRadio.setSelected(true);
                            switchLoginPanel();
                        });
                    }
                });

                autoAuth.tryAutoLogin();
            }
        }, "kkmcl-auto-login").start();
    }

    /** 把登录成功后的账号状态同步到界面与配置。 */
    private void applyMicrosoftAccount(MicrosoftAuthenticator.MicrosoftAccount account, String statusText) {
        microsoftAccount = account;
        config.setLastAccountUuid(account.uuid == null ? "" : account.uuid);

        microsoftLoginBtn.setVisible(false);
        microsoftCancelBtn.setVisible(false);
        microsoftStatusLabel.setText(statusText);
        microsoftUsernameLabel.setText("玩家: " + account.username);
        microsoftUUIDLabel.setText("UUID: " + (account.uuid == null ? "" :
                account.uuid.substring(0, Math.min(8, account.uuid.length())) + "..."));

        // 先用本地图标占位，头像到了再换
        showFallbackAvatar();

        HeadService.getHeadFrontAsync(account.uuid, 64, true)
                .thenAccept(head -> SwingUtilities.invokeLater(() -> {
                    if (head != null) {
                        microsoftAvatarLabel.setIcon(new ImageIcon(head));
                        microsoftAvatarLabel.setText("");
                    } else {
                        showFallbackAvatar();
                    }
                }))
                .exceptionally(ex -> {
                    SwingUtilities.invokeLater(this::showFallbackAvatar);
                    return null;
                });
    }

    // 没有头像就显示 Minecraft 图标
    private void showFallbackAvatar() {
        microsoftAvatarLabel.setIcon(UiKit.imageIcon("/pack.png", 42, 10));
        microsoftAvatarLabel.setText("");
    }

    /**
     * 刷新账号（重新登录）
     */
    private void refreshMicrosoftAccount() {
        // 清除保存的账号
        MicrosoftAuthenticator.deleteAccount();
        microsoftAccount = null;
        config.setLastAccountUuid("");

        // 重置 UI
        microsoftLoginBtn.setVisible(true);
        microsoftCancelBtn.setVisible(false);
        microsoftStatusLabel.setText("已退出，点击登录重新验证");
        microsoftUsernameLabel.setText("未登录");
        microsoftUUIDLabel.setText("");
        microsoftAvatarLabel.setIcon(null);
        microsoftAvatarLabel.setText("");

        addLog("已退出正版账号");

        // 如果有自动登录尝试，重新登录
        if (microsoftRadio.isSelected()) {
            doMicrosoftLogin();
        }
    }

    private JPanel createMicrosoftPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBackground(CARD_BG);
        panel.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));

        // 头像显示
        JPanel avatarPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 5));
        avatarPanel.setBackground(CARD_BG);

        microsoftAvatarLabel = new JLabel();
        microsoftAvatarLabel.setPreferredSize(new Dimension(68, 68));
        microsoftAvatarLabel.setHorizontalAlignment(SwingConstants.CENTER);
        microsoftAvatarLabel.setBorder(new CompoundBorder(
                new UiKit.RoundedBorder(UiKit.PRIMARY_SOFT, 12, 1),
                new EmptyBorder(2, 2, 2, 2)));
        microsoftAvatarLabel.setBackground(UiKit.PRIMARY_PALE);
        microsoftAvatarLabel.setOpaque(true);
        avatarPanel.add(microsoftAvatarLabel);

        // 用户信息区域
        JPanel infoWrapper = new JPanel();
        infoWrapper.setLayout(new BoxLayout(infoWrapper, BoxLayout.Y_AXIS));
        infoWrapper.setBackground(CARD_BG);

        microsoftUsernameLabel = new JLabel("未登录");
        microsoftUsernameLabel.setFont(BOLD_FONT);
        microsoftUsernameLabel.setForeground(UiKit.TEXT);

        microsoftUUIDLabel = new JLabel("");
        microsoftUUIDLabel.setFont(UiKit.TINY_FONT);
        microsoftUUIDLabel.setForeground(UiKit.MUTED);

        infoWrapper.add(microsoftUsernameLabel);
        infoWrapper.add(microsoftUUIDLabel);
        avatarPanel.add(infoWrapper);

        panel.add(avatarPanel);

        // 按钮面板
        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 5));
        buttonPanel.setBackground(CARD_BG);

        microsoftLoginBtn = UiKit.smallButton("登录", UiKit.PRIMARY);
        microsoftCancelBtn = UiKit.smallSecondaryButton("取消");
        microsoftCancelBtn.setVisible(false);

        // 添加刷新/退出按钮
        JButton refreshBtn = UiKit.smallSecondaryButton("刷新/退出");
        refreshBtn.addActionListener(e -> {
            int option = JOptionPane.showConfirmDialog(
                    this,
                    "是否要退出当前账号并重新登录？",
                    "刷新",
                    JOptionPane.YES_NO_OPTION
            );
            if (option == JOptionPane.YES_OPTION) {
                refreshMicrosoftAccount();
            }
        });

        microsoftLoginBtn.addActionListener(e -> doMicrosoftLogin());
        microsoftCancelBtn.addActionListener(e -> cancelMicrosoftLogin());

        buttonPanel.add(microsoftLoginBtn);
        buttonPanel.add(microsoftCancelBtn);
        buttonPanel.add(refreshBtn);
        panel.add(buttonPanel);

        // 状态标签
        microsoftStatusLabel = new JLabel("点击登录按钮开始正版验证");
        microsoftStatusLabel.setFont(UiKit.SMALL_FONT);
        microsoftStatusLabel.setForeground(UiKit.MUTED);
        microsoftStatusLabel.setBorder(BorderFactory.createEmptyBorder(0, 10, 5, 0));
        microsoftStatusLabel.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(microsoftStatusLabel);

        return panel;
    }

    private JPanel createRightPanel() {
        UiKit.RoundedPanel rightPanel = new UiKit.RoundedPanel(CARD_BG, 12, BORDER_COLOR, 1);
        rightPanel.setLayout(new BorderLayout());

        // 日志标题
        JPanel titlePanel = new JPanel(new BorderLayout(8, 0));
        titlePanel.setOpaque(false);
        titlePanel.setBorder(new CompoundBorder(
                new MatteBorder(0, 0, 1, 0, BORDER_COLOR),
                new EmptyBorder(14, PAGE_PADDING, 14, PAGE_PADDING)
        ));

        JPanel logTitleGroup = UiKit.sectionHeader(
                config.isCustomHomeEnabled() ? "自定义主页" : "启动日志");
        titlePanel.add(logTitleGroup, BorderLayout.WEST);

        // 日志工具按钮
        JPanel toolsPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        toolsPanel.setOpaque(false);

        gameOutputCheckbox = new JCheckBox("游戏日志");
        gameOutputCheckbox.setFont(UiKit.SMALL_FONT);
        gameOutputCheckbox.setOpaque(false);
        gameOutputCheckbox.setForeground(UiKit.TEXT_SECONDARY);
        gameOutputCheckbox.setFocusPainted(false);
        gameOutputCheckbox.setSelected(config.isShowGameLog());
        gameOutputCheckbox.setToolTipText("把游戏进程的输出同步显示到日志区");
        gameOutputCheckbox.addActionListener(e -> config.setShowGameLog(gameOutputCheckbox.isSelected()));

        JButton copyBtn = UiKit.smallSecondaryButton("复制");
        copyBtn.addActionListener(e -> copyLog());

        JButton exportBtn = UiKit.smallSecondaryButton("导出");
        exportBtn.addActionListener(e -> exportLog());

        JButton clearBtn = UiKit.smallSecondaryButton("清空");
        clearBtn.addActionListener(e -> {
            outputArea.setText("");
            addLog("日志已清空");
        });

        toolsPanel.add(gameOutputCheckbox);
        toolsPanel.add(copyBtn);
        toolsPanel.add(exportBtn);
        toolsPanel.add(clearBtn);
        titlePanel.add(toolsPanel, BorderLayout.EAST);

        rightPanel.add(titlePanel, BorderLayout.NORTH);

        // 日志组件总是先建好：自定义主页里的 <log/> 要复用它
        outputArea = UiKit.logArea();
        logScrollPane = new JScrollPane(outputArea);
        UiKit.styleScrollPane(logScrollPane);
        logScrollPane.getViewport().setBackground(UiKit.PRIMARY_PALE);
        logScrollPane.setPreferredSize(new Dimension(500, 400));

        rightPanel.add(buildRightCenter(), BorderLayout.CENTER);

        return rightPanel;
    }

    /** 右栏中间那块：默认是日志，开了自定义主页就换成布局面板。 */
    private JComponent buildRightCenter() {
        if (!config.isCustomHomeEnabled() || config.getCustomHomeXaml().isBlank()) {
            JPanel logWrapper = new JPanel(new BorderLayout());
            logWrapper.setOpaque(false);
            logWrapper.setBorder(new EmptyBorder(14, PAGE_PADDING, 14, PAGE_PADDING));
            logWrapper.add(logScrollPane, BorderLayout.CENTER);
            return logWrapper;
        }

        JPanel home;
        try {
            java.nio.file.Path layout = cn.lycreeper.util.KernelAssets.resolve(
                    config.getCustomHomeXaml());
            home = CustomHomePanel.build(layout, logScrollPane, this::addLog,
                    pageKey -> {
                        if (pageNavigator != null) {
                            pageNavigator.accept(pageKey);
                        }
                    });
        } catch (RuntimeException e) {
            addLog("自定义主页路径不对: " + e.getMessage());
            home = new JPanel(new BorderLayout());
            home.setOpaque(false);
            JLabel tip = new JLabel("自定义主页路径不对，请到设置里重新选");
            tip.setForeground(UiKit.DANGER);
            home.add(tip, BorderLayout.NORTH);
        }
        JScrollPane scroll = new JScrollPane(home);
        UiKit.styleScrollPane(scroll);
        scroll.setBorder(new EmptyBorder(14, PAGE_PADDING, 14, PAGE_PADDING));
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        return scroll;
    }

    /** 设置里改了自定义主页之后重建右栏，日志内容保留。 */
    private void refreshCustomHome() {
        if (splitPane == null) {
            return;
        }
        String oldLog = outputArea == null ? "" : outputArea.getText();
        JPanel fresh = createRightPanel();
        if (!oldLog.isEmpty() && outputArea != null) {
            outputArea.setText(oldLog);
            outputArea.setCaretPosition(outputArea.getDocument().getLength());
        }
        splitPane.setRightComponent(fresh);
        splitPane.revalidate();
        splitPane.repaint();
    }

    /** 复制日志到剪贴板。 */
    private void copyLog() {
        String text = outputArea.getText();
        if (text.isEmpty()) {
            return;
        }
        java.awt.datatransfer.StringSelection selection = new java.awt.datatransfer.StringSelection(text);
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, selection);
        addLog("日志已复制到剪贴板");
    }

    /** 导出日志到文件。 */
    private void exportLog() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("导出启动日志");
        chooser.setSelectedFile(new File("kkmcl-log-" +
                new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date()) + ".txt"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            Files.writeString(chooser.getSelectedFile().toPath(), outputArea.getText(), StandardCharsets.UTF_8);
            addLog("日志已导出: " + chooser.getSelectedFile());
        } catch (IOException e) {
            addLog("导出日志失败: " + e.getMessage());
        }
    }

    /** 打开版本管理对话框。 */
    private void openVersionManager() {
        Window owner = SwingUtilities.getWindowAncestor(this);
        new VersionManagerDialog(owner, gameDir).setVisible(true);
    }

    /** 跳到设置页 */
    private void openSettings() {
        if (pageNavigator != null) {
            pageNavigator.accept("settings");
        }
    }

    /** 打开启动配置文件管理对话框。 */
    private void openProfileManager() {
        Window owner = SwingUtilities.getWindowAncestor(this);
        new ProfilesDialog(owner, config).setVisible(true);
        refreshProfileCombo();
    }

    /** 刷新顶部工具栏中的配置文件下拉框。 */
    private void refreshProfileCombo() {
        if (profileCombo == null) {
            return;
        }
        LaunchProfile selected = (LaunchProfile) profileCombo.getSelectedItem();
        String selectedId = selected == null ? null : selected.id;

        profileCombo.removeAllItems();
        LaunchProfileManager manager = LaunchProfileManager.get();
        for (LaunchProfile p : manager.all()) {
            profileCombo.addItem(p);
        }

        // 恢复上次选的配置，没有就选第一个
        boolean restored = false;
        if (selectedId != null && !selectedId.isBlank()) {
            for (int i = 0; i < profileCombo.getItemCount(); i++) {
                LaunchProfile p = profileCombo.getItemAt(i);
                if (p.id.equals(selectedId)) {
                    profileCombo.setSelectedIndex(i);
                    restored = true;
                    break;
                }
            }
        }
        if (!restored && profileCombo.getItemCount() > 0) {
            profileCombo.setSelectedIndex(0);
        }

        // 若配置中记录了活跃配置，优先选中它
        String activeId = config.getActiveProfileId();
        if (activeId != null && !activeId.isBlank()) {
            for (int i = 0; i < profileCombo.getItemCount(); i++) {
                LaunchProfile p = profileCombo.getItemAt(i);
                if (p.id.equals(activeId)) {
                    profileCombo.setSelectedIndex(i);
                    break;
                }
            }
        }
    }

    /** 打开工具箱（模组 / 存档备份 / 快速联机 / 常用目录）。 */
    private void openTools() {
        Window owner = SwingUtilities.getWindowAncestor(this);
        VersionManager.InstalledVersion selected =
                (VersionManager.InstalledVersion) gameVersionCombo.getSelectedItem();
        Path toolsDir = selected == null ? gameDir : config.resolveLaunchGameDir(selected.id);
        new ToolsDialog(owner, toolsDir).setVisible(true);
    }

    /** 常用操作的键盘快捷键：F5 刷新、Ctrl+Enter 启动、Ctrl+, 设置、Ctrl+M 工具。 */
    private void installShortcuts() {
        // 无显示环境（单元测试/无人值守环境）没有菜单快捷键掩码，
        // 无显示环境没有快捷键掩码，会抛 HeadlessException
        if (java.awt.GraphicsEnvironment.isHeadless()) {
            return;
        }
        int menuMask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        bindShortcut(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), "kkmcl-refresh", this::loadGameVersions);
        bindShortcut(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, menuMask), "kkmcl-launch", this::launchGame);
        bindShortcut(KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, menuMask), "kkmcl-settings", this::openSettings);
        bindShortcut(KeyStroke.getKeyStroke(KeyEvent.VK_M, menuMask), "kkmcl-tools", this::openTools);
    }

    private void bindShortcut(KeyStroke keyStroke, String actionKey, Runnable action) {
        getInputMap(WHEN_IN_FOCUSED_WINDOW).put(keyStroke, actionKey);
        getActionMap().put(actionKey, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    /** 手动挑选 Java 可执行文件。 */
    private void pickJavaPath() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择 java 可执行文件");
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File selected = chooser.getSelectedFile();
        String path = selected.getAbsolutePath();
        if (!JavaUtil.isUsableJava(path)) {
            JOptionPane.showMessageDialog(this, "请选择 java（或 java.exe）可执行文件",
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
                    insertJavaEntry(entry);
                    config.setJavaPath(path);
                    addLog("已选择 Java: " + entry);
                }, error -> addLog("检测 Java 失败: " + error.getMessage()));
    }

    /** 打开自动下载 Java 对话框；安装成功后自动选中。 */
    private void openJavaDownload(int requiredMajor) {
        Window owner = SwingUtilities.getWindowAncestor(this);
        new JavaDownloadDialog(owner, requiredMajor, (path, major) -> {
            insertJavaEntry(new JavaEntry(path, major, "Temurin JRE"));
            config.setJavaPath(path);
            try {
                config.save();
            } catch (RuntimeException e) {
                addLog("保存 Java 设置失败: " + e.getMessage());
            }
            addLog("[成功] 已下载并选择 Java " + major + ": " + path);
        }).setVisible(true);
    }

    /** 当前选中版本需要的 Java 大版本，用于预选下载项。 */
    private int guessRequiredJava() {
        VersionManager.InstalledVersion version =
                (VersionManager.InstalledVersion) gameVersionCombo.getSelectedItem();
        if (version != null) {
            try {
                return new cn.lycreeper.version.VersionResolver(gameDir)
                        .resolve(version.id).requiredJavaMajor();
            } catch (IOException | RuntimeException ignored) {
                // 版本 JSON 读不到就用通用值
            }
        }
        return 21;
    }

    private void insertJavaEntry(JavaEntry entry) {
        for (int i = 0; i < javaPathCombo.getItemCount(); i++) {
            if (javaPathCombo.getItemAt(i).path().equalsIgnoreCase(entry.path())) {
                javaPathCombo.setSelectedIndex(i);
                return;
            }
        }
        // 保持"自动选择"始终在第一项，手动/下载的 Java 插到它下面
        int index = javaPathCombo.getItemCount() > 0 && javaPathCombo.getItemAt(0).automatic() ? 1 : 0;
        javaPathCombo.insertItemAt(entry, Math.min(index, javaPathCombo.getItemCount()));
        javaPathCombo.setSelectedIndex(Math.min(index, javaPathCombo.getItemCount() - 1));
    }

    private void switchLoginPanel() {
        if (offlineRadio.isSelected()) {
            offlinePanel.setVisible(true);
            microsoftPanel.setVisible(false);
            addLog("切换到离线登录模式");
        } else {
            offlinePanel.setVisible(false);
            microsoftPanel.setVisible(true);
            addLog("切换到正版登录模式");
            if (microsoftAccount == null) {
                microsoftStatusLabel.setText("点击登录按钮开始正版验证");
                microsoftUsernameLabel.setText("未登录");
                microsoftUUIDLabel.setText("");
                microsoftAvatarLabel.setIcon(null);
                microsoftAvatarLabel.setText("");
            }
        }
        // 登录卡片创建时按离线面板高度锁定了最大高度；
        // 切回正版面板要重算，否则头像区域会被裁
        loginCard.revalidate();
        loginCard.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                loginCard.getPreferredSize().height));
        revalidate();
        repaint();
    }

    private void doMicrosoftLogin() {
        microsoftLoginBtn.setVisible(false);
        microsoftCancelBtn.setVisible(true);
        microsoftStatusLabel.setText("正在获取验证码...");

        MicrosoftAuthenticator.LoginCallback callback = new MicrosoftAuthenticator.LoginCallback() {
            @Override
            public void onLog(String message) {
                addLog("[正版] " + message);
            }

            @Override
            public void onWaitingForCode(String userCode, String verificationUri) {
                SwingUtilities.invokeLater(() -> {
                    microsoftStatusLabel.setText("<html>请访问:<br>" + verificationUri + "<br>输入代码: " + userCode + "</html>");
                    try {
                        if (Desktop.isDesktopSupported()) {
                            Desktop.getDesktop().browse(new URI(verificationUri));
                        }
                    } catch (Exception ex) {
                        addLog("无法打开浏览器，请手动访问");
                    }
                });
            }

            @Override
            public void onSuccess(MicrosoftAuthenticator.MicrosoftAccount account) {
                SwingUtilities.invokeLater(() -> {
                    applyMicrosoftAccount(account, "登录成功");
                    addLog("正版登录成功: " + account.username);
                    addLog("UUID: " + account.uuid);
                });
            }

            @Override
            public void onError(String error) {
                SwingUtilities.invokeLater(() -> {
                    microsoftLoginBtn.setVisible(true);
                    microsoftCancelBtn.setVisible(false);
                    microsoftStatusLabel.setText("登录失败: " + error);
                    microsoftUsernameLabel.setText("登录失败");
                    addLog("正版登录失败: " + error);
                });
            }
        };

        authenticator = new MicrosoftAuthenticator(callback);
        authenticator.startLogin();
    }

    private void cancelMicrosoftLogin() {
        if (authenticator != null) {
            authenticator.cancel();
        }
        microsoftLoginBtn.setVisible(true);
        microsoftCancelBtn.setVisible(false);
        microsoftStatusLabel.setText("已取消登录");
        microsoftUsernameLabel.setText("已取消");
        addLog("已取消正版登录");
    }

    private void addLog(String message) {
        SwingUtilities.invokeLater(() -> {
            if (outputArea == null) {
                return;
            }
            // 用户向上翻阅日志时不要强行把视图拽回底部
            JScrollBar bar = logScrollPane == null ? null : logScrollPane.getVerticalScrollBar();
            boolean atBottom = bar == null
                    || bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum() - 24;
            String timestamp = new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date());
            outputArea.append("[" + timestamp + "] " + message + "\n");
            if (atBottom) {
                outputArea.setCaretPosition(outputArea.getDocument().getLength());
            }
        });
    }

    private void loadJavaVersions() {
        addLog("正在搜索 Java...");
        Async.supplyThen(JavaUtil::findJavaInstallations, javaList -> {
            String saved = config.getJavaPath();
            boolean restored = false;

            updatingJavaCombo = true;
            try {
                javaPathCombo.removeAllItems();
                // 第一项固定是"自动选择"：由启动引擎按版本要求挑选最合适的 Java
                javaPathCombo.addItem(new JavaEntry("", 0, "自动选择"));
                for (JavaUtil.JavaInfo info : javaList) {
                    javaPathCombo.addItem(new JavaEntry(info.path, info.version, info.type));
                }

                if (!saved.isBlank()) {
                    for (int i = 1; i < javaPathCombo.getItemCount(); i++) {
                        if (javaPathCombo.getItemAt(i).path().equalsIgnoreCase(saved)) {
                            javaPathCombo.setSelectedIndex(i);
                            restored = true;
                            break;
                        }
                    }
                    // 配置里的路径不在扫描结果里也保留（用户手动指定过）
                    if (!restored && JavaUtil.isUsableJava(saved)) {
                        javaPathCombo.insertItemAt(new JavaEntry(saved, 0, "自定义"), 1);
                        javaPathCombo.setSelectedIndex(1);
                        restored = true;
                    }
                }
                if (!restored) {
                    javaPathCombo.setSelectedIndex(0);
                }
            } finally {
                updatingJavaCombo = false;
            }

            addLog("找到 " + javaList.size() + " 个 Java 运行时"
                    + (restored ? "" : "，当前使用自动选择"));
            if (javaList.isEmpty()) {
                addLog("[警告] 未找到任何 Java，可点击「下载 Java…」自动安装");
            } else if (javaList.stream().noneMatch(j -> j.version >= 17)) {
                addLog("[警告] 未找到 Java 17+，部分新版本游戏与 Mod 无法启动；可点击「下载 Java…」");
            }
        }, error -> addLog("搜索 Java 失败: " + error.getMessage()));
    }

    private void loadGameVersions() {
        addLog("正在扫描已安装的版本...");
        Async.supplyThen(versionManager::list, versions -> {
            VersionManager.InstalledVersion previous =
                    (VersionManager.InstalledVersion) gameVersionCombo.getSelectedItem();
            String targetId = previous != null ? previous.id : config.getLastVersion();

            gameVersionCombo.removeAllItems();
            for (VersionManager.InstalledVersion version : versions) {
                gameVersionCombo.addItem(version);
            }

            if (versions.isEmpty()) {
                gameVersionCombo.setEnabled(false);
                modLoaderStatusLabel.setText("尚未安装任何版本，请到「下载」页安装");
                modLoaderStatusLabel.setForeground(WARNING_COLOR);
                addLog("未找到任何游戏版本");
                return;
            }

            gameVersionCombo.setEnabled(true);
            int index = 0;
            if (targetId != null && !targetId.isBlank()) {
                for (int i = 0; i < versions.size(); i++) {
                    if (versions.get(i).id.equals(targetId)) {
                        index = i;
                        break;
                    }
                }
            }
            gameVersionCombo.setSelectedIndex(index);
            addLog("加载完成，共 " + versions.size() + " 个版本");
            updateModLoaderStatus();
        }, error -> addLog("读取版本列表失败: " + error.getMessage()));
    }

    private void updateModLoaderStatus() {
        VersionManager.InstalledVersion selected =
                (VersionManager.InstalledVersion) gameVersionCombo.getSelectedItem();
        if (selected == null) {
            modLoaderStatusLabel.setText("尚未安装任何版本");
            modLoaderStatusLabel.setForeground(UiKit.WARNING);
            return;
        }

        modLoaderStatusLabel.setText(selected.detail());
        modLoaderStatusLabel.setForeground(switch (selected.loader) {
            case FABRIC -> UiKit.PRIMARY_DARK;
            case QUILT -> UiKit.TEXT_SECONDARY;
            case FORGE -> UiKit.TEXT_SECONDARY;
            case NEOFORGE -> UiKit.TEXT_SECONDARY;
            case VANILLA -> UiKit.PRIMARY_DARK;
        });
    }

    private boolean validateVersionCompatibility(VersionManager.InstalledVersion version, JavaEntry javaEntry) {
        int javaVersion = javaEntry == null ? 0 : javaEntry.version();
        if (javaVersion <= 0) {
            // 自定义路径没探测出版本号，交给启动引擎按版本要求校验
            return true;
        }
        int required = switch (version.loader) {
            case FORGE, NEOFORGE -> 17;
            case FABRIC, QUILT -> 17;
            case VANILLA -> 8;
        };
        if (javaVersion >= required) {
            return true;
        }
        addLog("[警告] " + version.displayName() + " 通常需要 Java " + required
                + "+，当前选择的是 Java " + javaVersion);
        int result = JOptionPane.showConfirmDialog(this,
                version.displayName() + " 通常需要 Java " + required + "+ 才能运行。\n" +
                        "当前 Java 版本较低（Java " + javaVersion + "），是否继续启动？",
                "版本兼容性警告",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE);
        return result == JOptionPane.YES_OPTION;
    }

    /** 把两个内存输入框写回配置（非法输入回填实际生效值）。 */
    private void saveMemoryToConfig() {
        config.setMinMemoryMb(parseMemory(minMemoryText, config.getMinMemoryMb()));
        config.setMaxMemoryMb(parseMemory(maxMemoryText, config.getMaxMemoryMb()));
        minMemoryText.setText(String.valueOf(config.getMinMemoryMb()));
        maxMemoryText.setText(String.valueOf(config.getMaxMemoryMb()));
    }

    private static int parseMemory(JTextField field, int fallback) {
        try {
            return Integer.parseInt(field.getText().trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** 启动前把界面上的设置统一落盘，下次打开时恢复。 */
    private void persistSettings() {
        saveMemoryToConfig();
        config.setOfflineUsername(offlineNameText.getText().trim());
        JavaEntry javaEntry = (JavaEntry) javaPathCombo.getSelectedItem();
        if (javaEntry != null) {
            // 空路径也要存，不然切回自动还留着旧 Java
            config.setJavaPath(javaEntry.path());
        }
        VersionManager.InstalledVersion selected =
                (VersionManager.InstalledVersion) gameVersionCombo.getSelectedItem();
        if (selected != null) {
            config.setLastVersion(selected.id);
        }
        try {
            config.save();
        } catch (RuntimeException e) {
            addLog("保存设置失败: " + e.getMessage());
        }
    }

    private void launchGame() {
        if (isLaunching) {
            addLog("游戏正在启动中，请勿重复点击");
            return;
        }

        VersionManager.InstalledVersion version =
                (VersionManager.InstalledVersion) gameVersionCombo.getSelectedItem();
        if (version == null) {
            addLog("请先在「下载」页安装一个游戏版本");
            JOptionPane.showMessageDialog(this,
                    "尚未安装任何游戏版本。\n请先到「下载」页安装一个版本。",
                    "启动失败", JOptionPane.ERROR_MESSAGE);
            return;
        }

        JavaEntry javaEntry = (JavaEntry) javaPathCombo.getSelectedItem();
        if (javaEntry == null) {
            javaEntry = new JavaEntry("", 0, "自动选择");
        }
        if (!javaEntry.automatic() && !JavaUtil.isUsableJava(javaEntry.path())) {
            addLog("配置的 Java 已失效: " + javaEntry.path());
            int choice = JOptionPane.showConfirmDialog(this,
                    "配置的 Java 路径已失效：\n" + javaEntry.path()
                            + "\n\n是否自动下载一个可用的 Java？",
                    "Java 不可用", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (choice == JOptionPane.YES_OPTION) {
                openJavaDownload(guessRequiredJava());
            }
            return;
        }

        if (!validateVersionCompatibility(version, javaEntry)) {
            addLog("用户取消启动");
            return;
        }

        persistSettings();

        // 应用选中的启动配置文件（若有）：覆盖全局默认设置，
        // 但不覆盖版本、玩家名、快速联机等已在此处确定的值。
        String activeId = config.getActiveProfileId();
        if (activeId != null && !activeId.isBlank()) {
            LaunchProfile active = LaunchProfileManager.get().find(activeId);
            if (active != null) {
                config.applyProfile(active);
                addLog("已应用启动配置: " + active.name);
            } else {
                // 活跃配置不存在，清空引用
                config.setActiveProfileId("");
                try {
                    config.save();
                } catch (RuntimeException ignored) {
                }
            }
        }

        int minMemory = config.getMinMemoryMb();
        int maxMemory = config.getMaxMemoryMb();
        LoaderType loader = version.loader;
        if (loader.isInstallerBased() && minMemory < 1024) {
            minMemory = Math.max(minMemory, 1024);
        } else if (loader.isModded() && minMemory < 768) {
            minMemory = Math.max(minMemory, 768);
        }

        final String username;
        final String uuid;
        final String accessToken;
        final String userType;

        if (microsoftRadio.isSelected() && microsoftAccount != null) {
            username = microsoftAccount.username;
            uuid = microsoftAccount.uuid;
            accessToken = microsoftAccount.accessToken;
            userType = "msa";
            addLog("正版用户: " + username);
        } else {
            String name = offlineNameText.getText().trim();
            username = name.isEmpty() ? "Player" : name;
            uuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + username).getBytes(StandardCharsets.UTF_8)).toString();
            accessToken = "offline-token";
            userType = "legacy";
            addLog("离线用户: " + username);
        }

        addLog("========== 开始启动游戏 ==========");
        addLog("版本: " + version.displayName());
        addLog("加载器: " + loader.displayName());
        addLog("Java: " + (javaEntry.automatic() ? "自动选择" : javaEntry.path()));
        addLog("内存: " + minMemory + "MB - " + maxMemory + "MB");
        Path launchDir = config.resolveLaunchGameDir(version.id);
        lastLaunchDir = launchDir;
        addLog("游戏目录: " + launchDir
                + (config.isVersionIsolation() ? "（版本隔离）" : ""));
        String quickPlay = config.quickPlayAddress();
        if (!quickPlay.isEmpty()) {
            addLog("快速联机: 启动后进入 " + quickPlay);
        }

        isLaunching = true;
        launchButton.setEnabled(false);
        launchButton.setText("启动中...");
        progressBar.setVisible(true);
        progressBar.setValue(0);

        // 启动交给 launch 引擎：LaunchOptions 收参数，TaskMonitor 报进度
        LaunchOptions options = LaunchOptions.fromConfig(config);
        options.versionId = version.id;
        options.gameDirectory = launchDir;
        options.javaPath = javaEntry.path();
        options.minMemoryMb = minMemory;
        options.maxMemoryMb = maxMemory;
        options.repairBeforeLaunch = true;
        options.withAccount(username, uuid, accessToken, userType);

        try {
            options.validate();
        } catch (IllegalArgumentException e) {
            addLog("[失败] " + e.getMessage());
            resetLaunchUi();
            return;
        }

        GameLauncher engine = new GameLauncher(gameDir);
        TaskMonitor monitor = new TaskMonitor.Cancellable(
                message -> SwingUtilities.invokeLater(() -> addLog(message)),
                fraction -> SwingUtilities.invokeLater(() -> {
                    if (fraction < 0) {
                        progressBar.setIndeterminate(true);
                        progressBar.setVisible(true);
                    } else {
                        progressBar.setIndeterminate(false);
                        progressBar.setValue((int) Math.round(Math.min(1.0, fraction) * 100));
                    }
                }));

        final long launchStartedAt = System.currentTimeMillis();
        new Thread(() -> {
            try {
                engine.launch(options, monitor, new GameLauncher.ProcessListener() {
                    @Override
                    public void onGameStarted(Process process) {
                        SwingUtilities.invokeLater(() -> {
                            addLog("========================================");
                            addLog("[成功] 游戏已启动，进程ID: " + process.pid());
                            addLog("你可以关闭启动器，游戏将继续运行");
                            addLog("========================================");
                            progressBar.setVisible(false);
                            isLaunching = false;
                            launchButton.setEnabled(true);
                            launchButton.setText("启动游戏");

                            if (config.isCloseAfterLaunch()) {
                                addLog("已按设置关闭启动器（游戏继续运行）");
                                Window window = SwingUtilities.getWindowAncestor(LauncherPanel.this);
                                if (window != null) {
                                    window.dispose();
                                }
                                System.exit(0);
                            }
                        });
                    }

                    @Override
                    public void onGameOutput(String line) {
                        if (gameOutputCheckbox != null && gameOutputCheckbox.isSelected()) {
                            addLog("[游戏] " + line);
                        } else {
                            System.out.println(line);
                        }
                    }

                    @Override
                    public void onGameExited(int exitCode) {
                        SwingUtilities.invokeLater(() -> {
                            addLog("游戏已退出，退出码: " + exitCode);
                            resetLaunchUi();
                            if (exitCode != 0) {
                                addLog("[警告] 游戏异常退出");
                                if (exitCode == 1) {
                                    addLog("[提示] 检查 Java 版本是否兼容，或尝试增加最大内存");
                                }
                                scanCrashReport(launchStartedAt);
                            }
                        });
                    }
                });
            } catch (MissingJavaException javaError) {
                SwingUtilities.invokeLater(() -> {
                    addLog("[失败] " + javaError.getMessage());
                    resetLaunchUi();
                    int choice = JOptionPane.showConfirmDialog(LauncherPanel.this,
                            javaError.getMessage() + "\n\n是否现在自动下载 Java "
                                    + javaError.requiredMajor() + "？（约 40~60 MB，只需一次）",
                            "缺少 Java 运行时",
                            JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
                    if (choice == JOptionPane.YES_OPTION) {
                        openJavaDownload(javaError.requiredMajor());
                    }
                });
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    addLog("[失败] 启动失败: " + e.getMessage());
                    resetLaunchUi();
                });
            }
        }, "kkmcl-launch").start();
    }

    private void resetLaunchUi() {
        launchButton.setEnabled(true);
        launchButton.setText("启动游戏");
        progressBar.setVisible(false);
        progressBar.setIndeterminate(false);
        isLaunching = false;
    }

    /** 异常退出后后台查找本次启动产生的崩溃报告，找到就弹窗展示。 */
    private void scanCrashReport(long sinceMillis) {
        final Path dir = lastLaunchDir != null ? lastLaunchDir : gameDir;
        Async.supplyThen(() -> CrashReport.findLatest(dir, sinceMillis), report -> {
            if (report.isEmpty()) {
                return;
            }
            CrashReport.Report value = report.get();
            addLog("[文件] 检测到" + value.kind() + ": " + value.file());
            Window owner = SwingUtilities.getWindowAncestor(this);
            new CrashReportDialog(owner, value).setVisible(true);
        }, error -> addLog("读取崩溃报告失败: " + error.getMessage()));
    }

    /** 放进 JScrollPane 也跟着视口宽度走 */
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
