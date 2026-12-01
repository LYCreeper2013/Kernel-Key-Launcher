package cn.lycreeper.ui.dialogs;

import cn.lycreeper.ui.UiKit;
import cn.lycreeper.util.ModrinthService;
import cn.lycreeper.util.ModrinthService.*;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * Mod 下载对话框。
 *
 * <p>界面自上而下五块：Mod 图标、Mod 名称、Mod 作者、
 * 「推荐版本」列表（按安装位置筛出）、「所有版本」列表。</p>
 *
 * <p>两个列表的每一行格式统一为
 * {@code [类型图标] 版本号 …… 加载器-游戏版本}。</p>
 */
public class ModDownloadDialog extends JDialog {

    // ==================== Mod 信息 ====================

    private final String modName;
    private final String modSlug;
    private final String iconUrl;
    private final String savePath;
    /** 作者，下载页已知时传进来；为空时从详情接口补 */
    private final String modAuthor;

    // ==================== UI 组件 ====================

    private JLabel modIconLabel;
    private JLabel modNameLabel;
    private JLabel modAuthorLabel;

    /** 推荐版本列表 */
    private JList<ModVersion> recommendedList;
    private DefaultListModel<ModVersion> recommendedModel;
    private JLabel recommendedTitle;

    /** 所有版本列表 */
    private JList<ModVersion> versionList;
    private DefaultListModel<ModVersion> versionListModel;
    private JLabel allVersionsTitle;

    private JButton downloadButton;
    private JProgressBar progressBar;
    private JLabel statusLabel;
    private JLabel selectedLabel;
    private JCheckBox downloadDependenciesCheckbox;

    // ==================== 状态 ====================

    /** 目标版本，由下载页按安装目录推算 */
    private final String targetGameVersion;
    private final String targetLoader;
    private final String targetLabel;

    /** 完全匹配目标版本的条目数量 */
    private int recommendedCount;

    private ModrinthService modrinthService;
    private List<ModVersion> allVersions;
    private ModVersion selectedVersion;
    private boolean isDownloading = false;

    private DownloadCallback callback;

    public interface DownloadCallback {
        void onDownloadStarted(String fileName);

        void onDownloadProgress(int percent);

        void onDownloadComplete(String filePath);

        void onDownloadFailed(String error);
    }

    public ModDownloadDialog(Window owner, String modName, String modSlug, String iconUrl,
                             String savePath) {
        this(owner, modName, modSlug, iconUrl, savePath, null, null, null, null);
    }

    /**
     * @param targetGameVersion 目标游戏版本，例如 1.20.1；null 表示不筛选
     * @param targetLoader      目标加载器，例如 forge；null 表示不限
     * @param targetLabel       目标版本的显示文字
     * @param author            Mod 作者
     */
    public ModDownloadDialog(Window owner, String modName, String modSlug, String iconUrl,
                             String savePath, String targetGameVersion, String targetLoader,
                             String targetLabel, String author) {
        super(owner, "Mod 下载 - " + modName, ModalityType.APPLICATION_MODAL);
        this.modName = modName;
        this.modSlug = modSlug;
        this.iconUrl = iconUrl;
        this.savePath = savePath;
        this.modAuthor = author == null ? "" : author.trim();
        this.targetGameVersion = targetGameVersion == null ? "" : targetGameVersion.trim();
        this.targetLoader = targetLoader == null ? "" : targetLoader.trim().toLowerCase(Locale.ROOT);
        this.targetLabel = targetLabel == null ? "" : targetLabel.trim();

        modrinthService = new ModrinthService();

        initUI();
        loadVersions();

        setSize(880, 720);
        setMinimumSize(new Dimension(720, 560));
        setLocationRelativeTo(owner);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
    }

    public void setDownloadCallback(DownloadCallback callback) {
        this.callback = callback;
    }

    // ==================== 界面搭建 ====================

    private void initUI() {
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(UiKit.BG);

        root.add(createHeaderPanel(), BorderLayout.NORTH);
        root.add(createListsPanel(), BorderLayout.CENTER);
        root.add(createBottomPanel(), BorderLayout.SOUTH);

        setContentPane(root);
    }

    /** 顶部：图标 + 名称 + 作者 */
    private JPanel createHeaderPanel() {
        JPanel header = new JPanel(new BorderLayout(16, 0));
        header.setBackground(UiKit.CARD_BG);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UiKit.BORDER),
                new EmptyBorder(16, 18, 16, 18)));

        // 图标
        modIconLabel = new JLabel();
        modIconLabel.setPreferredSize(new Dimension(64, 64));
        modIconLabel.setHorizontalAlignment(SwingConstants.CENTER);
        modIconLabel.setVerticalAlignment(SwingConstants.CENTER);
        modIconLabel.setBorder(new EmptyBorder(0, 0, 0, 0));
        modIconLabel.setIcon(UiKit.imageIcon("/pack.png", 64, 10));

        JPanel iconBox = new JPanel(new BorderLayout());
        iconBox.setOpaque(false);
        iconBox.setPreferredSize(new Dimension(64, 64));
        iconBox.add(modIconLabel, BorderLayout.CENTER);

        // 名称与作者
        JPanel info = new JPanel();
        info.setOpaque(false);
        info.setLayout(new BoxLayout(info, BoxLayout.Y_AXIS));

        modNameLabel = new JLabel(modName);
        modNameLabel.setFont(UiKit.font(Font.BOLD, 19));
        modNameLabel.setForeground(UiKit.TEXT);
        modNameLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        modAuthorLabel = new JLabel(modAuthor.isEmpty() ? "作者：加载中…" : "作者：" + modAuthor);
        modAuthorLabel.setFont(UiKit.SMALL_FONT);
        modAuthorLabel.setForeground(UiKit.TEXT_SECONDARY);
        modAuthorLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        info.add(Box.createVerticalGlue());
        info.add(modNameLabel);
        info.add(Box.createVerticalStrut(5));
        info.add(modAuthorLabel);
        info.add(Box.createVerticalGlue());

        header.add(iconBox, BorderLayout.WEST);
        header.add(info, BorderLayout.CENTER);

        loadIcon();
        return header;
    }

    /** 中部：推荐列表 + 所有版本列表，按 1 : 2 分配高度 */
    private JPanel createListsPanel() {
        JPanel content = new JPanel(new GridBagLayout());
        content.setBackground(UiKit.BG);
        content.setBorder(new EmptyBorder(12, 18, 8, 18));

        // ---- 推荐版本 ----
        recommendedModel = new DefaultListModel<>();
        recommendedList = createVersionList(recommendedModel);
        recommendedTitle = sectionTitle("推荐版本", 0);

        JPanel recommendedPanel = new JPanel(new BorderLayout(0, 6));
        recommendedPanel.setBackground(UiKit.BG);
        recommendedPanel.add(recommendedTitle, BorderLayout.NORTH);
        recommendedPanel.add(wrapScroll(recommendedList), BorderLayout.CENTER);

        // ---- 所有版本 ----
        versionListModel = new DefaultListModel<>();
        versionList = createVersionList(versionListModel);
        allVersionsTitle = sectionTitle("所有版本", 0);

        JPanel allPanel = new JPanel(new BorderLayout(0, 6));
        allPanel.setBackground(UiKit.BG);
        allPanel.add(allVersionsTitle, BorderLayout.NORTH);
        allPanel.add(wrapScroll(versionList), BorderLayout.CENTER);

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.fill = GridBagConstraints.BOTH;
        gbc.weightx = 1.0;

        gbc.gridy = 0;
        gbc.weighty = 1.0;
        gbc.insets = new Insets(0, 0, 10, 0);
        content.add(recommendedPanel, gbc);

        gbc.gridy = 1;
        gbc.weighty = 2.0;
        gbc.insets = new Insets(0, 0, 0, 0);
        content.add(allPanel, gbc);

        return content;
    }

    /** 两种列表共用同一套配置：单选、行高固定、渲染器一致 */
    private JList<ModVersion> createVersionList(DefaultListModel<ModVersion> model) {
        JList<ModVersion> list = new JList<>(model);
        list.setCellRenderer(new VersionListCellRenderer());
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setBackground(UiKit.CARD_BG);
        list.setFixedCellHeight(30);
        list.setSelectionBackground(UiKit.PRIMARY_PALE);
        list.setSelectionForeground(UiKit.PRIMARY_DARK);
        list.addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) {
                return;
            }
            ModVersion value = list.getSelectedValue();
            if (value != null) {
                // 两个列表互斥，选中一个就清掉另一个
                if (list != recommendedList && recommendedList != null) {
                    recommendedList.clearSelection();
                }
                if (list != versionList && versionList != null) {
                    versionList.clearSelection();
                }
                onVersionSelected(value);
            }
        });
        return list;
    }

    private JScrollPane wrapScroll(JList<ModVersion> list) {
        JScrollPane scroll = new JScrollPane(list);
        UiKit.styleScrollPane(scroll);
        scroll.getViewport().setBackground(UiKit.CARD_BG);
        scroll.setMinimumSize(new Dimension(0, 80));
        return scroll;
    }

    /** 区块标题：标题 + 数量 + 说明 */
    private JLabel sectionTitle(String title, int count) {
        String text = count > 0 ? title + "（" + count + "）" : title;
        JLabel label = new JLabel(text);
        label.setFont(UiKit.BOLD_FONT);
        label.setForeground(UiKit.TEXT);
        return label;
    }

    /** 底部：选项 + 下载按钮 + 状态栏 */
    private JPanel createBottomPanel() {
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);

        // 操作行
        JPanel actionRow = new JPanel(new BorderLayout(12, 0));
        actionRow.setOpaque(false);
        actionRow.setBorder(new EmptyBorder(4, 18, 10, 18));

        selectedLabel = new JLabel("未选择版本");
        selectedLabel.setFont(UiKit.SMALL_FONT);
        selectedLabel.setForeground(UiKit.TEXT_SECONDARY);

        downloadDependenciesCheckbox = new JCheckBox("同时下载前置 Mod", true);
        downloadDependenciesCheckbox.setFont(UiKit.SMALL_FONT);
        downloadDependenciesCheckbox.setForeground(UiKit.TEXT_SECONDARY);
        downloadDependenciesCheckbox.setOpaque(false);
        downloadDependenciesCheckbox.setFocusPainted(false);

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        left.setOpaque(false);
        left.add(selectedLabel);
        left.add(downloadDependenciesCheckbox);

        downloadButton = UiKit.button("下载选中版本", UiKit.PRIMARY, Color.WHITE);
        downloadButton.setPreferredSize(new Dimension(150, 34));
        downloadButton.setEnabled(false);
        downloadButton.addActionListener(e -> downloadMod());

        actionRow.add(left, BorderLayout.CENTER);
        actionRow.add(downloadButton, BorderLayout.EAST);

        // 状态栏
        JPanel status = new JPanel(new BorderLayout());
        status.setBackground(UiKit.SURFACE_SOFT);
        status.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, UiKit.BORDER),
                new EmptyBorder(7, 18, 7, 18)));

        statusLabel = new JLabel("准备就绪");
        statusLabel.setFont(UiKit.SMALL_FONT);
        statusLabel.setForeground(UiKit.TEXT_SECONDARY);

        progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        progressBar.setPreferredSize(new Dimension(180, 18));
        progressBar.setVisible(false);
        progressBar.setUI(new UiKit.FlatProgressBarUI());

        status.add(statusLabel, BorderLayout.WEST);
        status.add(progressBar, BorderLayout.EAST);

        bottom.add(actionRow, BorderLayout.CENTER);
        bottom.add(status, BorderLayout.SOUTH);
        return bottom;
    }

    // ==================== 数据加载 ====================

    private void loadIcon() {
        modIconLabel.setIcon(UiKit.cachedRemoteIcon(iconUrl, 64, 10, "/pack.png", modIconLabel));
        modIconLabel.setText("");
    }

    private void loadVersions() {
        statusLabel.setText("正在加载版本列表…");
        downloadButton.setEnabled(false);

        modrinthService.getModVersionsAsync(modSlug)
                .thenAccept(versions -> SwingUtilities.invokeLater(() -> {
                    allVersions = versions == null ? new ArrayList<>() : versions;
                    applyFilter();
                    if (!allVersions.isEmpty()) {
                        versionList.setSelectedIndex(0);
                        downloadButton.setEnabled(true);
                    }
                }))
                .exceptionally(ex -> {
                    SwingUtilities.invokeLater(() -> {
                        statusLabel.setText("加载版本列表失败");
                        JOptionPane.showMessageDialog(this,
                                "加载版本列表失败: " + ex.getMessage(),
                                "错误", JOptionPane.ERROR_MESSAGE);
                    });
                    return null;
                });
    }

    /**
     * 重新填充两个列表。
     *
     * <p>「所有版本」按接口原顺序列出（发布时间降序），
     * 「推荐版本」只放与目标版本完全匹配的那些。</p>
     */
    private void applyFilter() {
        if (allVersions == null) {
            return;
        }

        recommendedModel.clear();
        versionListModel.clear();
        recommendedCount = 0;

        for (ModVersion version : allVersions) {
            versionListModel.addElement(version);
            if (matchLevel(version) >= 2) {
                recommendedModel.addElement(version);
                recommendedCount++;
            }
        }

        allVersionsTitle.setText(countedTitle("所有版本", allVersions.size()));
        recommendedTitle.setText(targetGameVersion.isEmpty()
                ? "推荐版本（未指定安装位置，无法推荐）"
                : countedTitle("推荐版本 · " + targetScopeText(), recommendedCount));

        statusLabel.setText(statusText());
        downloadButton.setEnabled(!allVersions.isEmpty());
    }

    /** 生成「标题（n）」 */
    private static String countedTitle(String title, int count) {
        return title + "（" + count + "）";
    }

    /** 推荐依据的简短说明 */
    private String targetScopeText() {
        if (targetGameVersion.isEmpty()) {
            return "";
        }
        String loader = targetLoader.isEmpty() ? "" : " · " + loaderLabel(targetLoader);
        return targetGameVersion + loader;
    }

    /**
     * 匹配等级：2 = 游戏版本与加载器都对上，1 = 只对上游戏版本，0 = 不匹配。
     *
     * <p>没有目标版本时一律视为 1，此时「推荐版本」为空。</p>
     */
    private int matchLevel(ModVersion version) {
        if (targetGameVersion.isEmpty()) {
            return 1;
        }
        boolean gameOk = version.gameVersions != null
                && version.gameVersions.contains(targetGameVersion);
        boolean loaderOk = targetLoader.isEmpty()
                || (version.loaders != null && version.loaders.contains(targetLoader));

        if (gameOk && loaderOk) {
            return 2;
        }
        return gameOk ? 1 : 0;
    }

    private String statusText() {
        int total = versionListModel.getSize();
        if (targetGameVersion.isEmpty()) {
            return "共 " + total + " 个版本";
        }
        if (recommendedCount > 0) {
            return "共 " + total + " 个版本，其中 " + recommendedCount
                    + " 个适配 " + targetScopeText();
        }
        return "共 " + total + " 个版本；没有适配 " + targetScopeText() + " 的版本";
    }

    // ==================== 选中与下载 ====================

    private void onVersionSelected(ModVersion version) {
        selectedVersion = version;
        if (version == null) {
            return;
        }

        String loaders = version.loaders == null || version.loaders.isEmpty()
                ? "通用"
                : version.loaders.stream().map(ModDownloadDialog::loaderLabel)
                .collect(Collectors.joining(" / "));
        String games = version.gameVersions == null || version.gameVersions.isEmpty()
                ? "未知"
                : String.join(", ", version.gameVersions);

        selectedLabel.setText("已选：" + version.versionNumber
                + "　" + loaders + " · " + games);

        downloadButton.setEnabled(true);
        downloadButton.setText("下载 " + version.versionNumber);
    }

    private void downloadMod() {
        if (selectedVersion == null) {
            JOptionPane.showMessageDialog(this, "请先在列表中选择一个版本",
                    "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (selectedVersion.files == null || selectedVersion.files.isEmpty()) {
            JOptionPane.showMessageDialog(this, "该版本没有可下载的文件",
                    "错误", JOptionPane.ERROR_MESSAGE);
            return;
        }

        ModFile primaryFile = selectedVersion.files.stream()
                .filter(f -> f.primary)
                .findFirst()
                .orElse(selectedVersion.files.get(0));

        Path targetPath = Paths.get(savePath, primaryFile.filename);
        boolean alreadyInstalled = java.nio.file.Files.isRegularFile(targetPath);
        if (!alreadyInstalled) {
            alreadyInstalled = ModrinthService.looksInstalled(
                    Paths.get(savePath), modSlug, modName);
        }

        String warning = alreadyInstalled
                ? "\n\n注意：目录中已有该模组，继续下载会替换现有文件。"
                : "";

        int confirm = JOptionPane.showConfirmDialog(this,
                String.format("即将下载：\n\n版本：%s\n文件：%s\n大小：%.2f MB\n\n"
                                + "支持的游戏版本：%s\n支持的加载器：%s%s\n\n是否继续？",
                        selectedVersion.versionNumber,
                        primaryFile.filename,
                        primaryFile.size / 1024.0 / 1024.0,
                        String.join(", ", selectedVersion.gameVersions),
                        String.join(", ", selectedVersion.loaders),
                        warning),
                "确认下载", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);

        if (confirm != JOptionPane.YES_OPTION) {
            return;
        }

        if (alreadyInstalled) {
            addLog("目录中已存在 " + modName + "，本次会替换原有文件");
        }

        isDownloading = true;
        downloadButton.setEnabled(false);
        progressBar.setVisible(true);
        progressBar.setValue(0);
        statusLabel.setText("正在下载：" + primaryFile.filename);
        if (callback != null) {
            callback.onDownloadStarted(primaryFile.filename);
        }

        new File(savePath).mkdirs();

        modrinthService.downloadModAsync(primaryFile.url, targetPath, progress ->
                SwingUtilities.invokeLater(() -> {
                    int percent = (int) progress.percentage;
                    progressBar.setValue(percent);
                    statusLabel.setText(String.format("下载中：%.1f%%", progress.percentage));
                    if (callback != null) {
                        callback.onDownloadProgress(percent);
                    }
                })
        ).thenAccept(path -> SwingUtilities.invokeLater(() -> {
            progressBar.setValue(100);
            statusLabel.setText("下载完成");
            if (callback != null) {
                callback.onDownloadComplete(path.toString());
            }
            addLog("下载完成：" + primaryFile.filename);

            if (downloadDependenciesCheckbox.isSelected()
                    && selectedVersion.dependencies != null) {
                downloadDependencies(selectedVersion.dependencies,
                        selectedVersion.gameVersions.isEmpty()
                                ? "1.20.1" : selectedVersion.gameVersions.get(0),
                        selectedVersion.loaders.isEmpty()
                                ? "fabric" : selectedVersion.loaders.get(0));
            } else {
                showDownloadCompleteDialog();
            }
        })).exceptionally(ex -> {
            SwingUtilities.invokeLater(() -> {
                statusLabel.setText("下载失败");
                progressBar.setVisible(false);
                if (callback != null) {
                    callback.onDownloadFailed(ex.getMessage());
                }
                addLog("下载失败：" + ex.getMessage());
                JOptionPane.showMessageDialog(this,
                        "下载失败：" + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
                resetDownloadState();
            });
            return null;
        });
    }

    private void downloadDependencies(List<Dependency> dependencies,
                                      String gameVersion, String loader) {
        List<Dependency> required = dependencies.stream()
                .filter(d -> "required".equals(d.dependencyType) && d.projectId != null)
                .collect(Collectors.toList());

        if (required.isEmpty()) {
            showDownloadCompleteDialog();
            return;
        }

        addLog("检测到 " + required.size() + " 个前置 Mod，开始下载…");
        CompletableFuture<Void> future = CompletableFuture.completedFuture(null);
        for (Dependency dep : required) {
            future = future.thenCompose(v ->
                    downloadSingleDependency(dep.projectId, gameVersion, loader));
        }

        future.thenRun(() -> SwingUtilities.invokeLater(() -> {
            addLog("前置 Mod 处理完成");
            showDownloadCompleteDialog();
        })).exceptionally(ex -> {
            SwingUtilities.invokeLater(() -> {
                addLog("前置 Mod 下载失败：" + ex.getMessage());
                showDownloadCompleteDialog();
            });
            return null;
        });
    }

    private CompletableFuture<Void> downloadSingleDependency(String projectId,
                                                             String gameVersion, String loader) {
        Path modsDir = Paths.get(savePath);
        if (ModrinthService.looksInstalled(modsDir, projectId, null)) {
            addLog("前置已存在，跳过：" + projectId);
            return CompletableFuture.completedFuture(null);
        }

        return modrinthService.getLatestCompatibleVersionAsync(projectId, gameVersion, loader)
                .thenCompose(version -> {
                    if (version == null || version.files.isEmpty()) {
                        addLog("未找到前置的兼容版本：" + projectId);
                        return CompletableFuture.completedFuture(null);
                    }
                    ModFile file = version.files.stream()
                            .filter(f -> f.primary)
                            .findFirst()
                            .orElse(version.files.get(0));

                    Path target = Paths.get(savePath, file.filename);
                    if (java.nio.file.Files.isRegularFile(target)) {
                        addLog("前置已存在，跳过：" + file.filename);
                        return CompletableFuture.completedFuture(null);
                    }
                    addLog("下载前置：" + file.filename);
                    return modrinthService.downloadModAsync(file.url, target, null)
                            .thenAccept(path -> addLog("前置完成：" + file.filename));
                })
                .exceptionally(ex -> {
                    addLog("前置下载失败：" + ex.getMessage());
                    return null;
                });
    }

    private void showDownloadCompleteDialog() {
        progressBar.setVisible(false);
        int option = JOptionPane.showConfirmDialog(this,
                "下载完成，是否打开所在文件夹？",
                "下载完成", JOptionPane.YES_NO_OPTION, JOptionPane.INFORMATION_MESSAGE);
        if (option == JOptionPane.YES_OPTION) {
            try {
                Desktop.getDesktop().open(new File(savePath));
            } catch (Exception ignored) {
                // 打不开就算了，不影响下载结果
            }
        }
        resetDownloadState();
    }

    private void resetDownloadState() {
        isDownloading = false;
        downloadButton.setEnabled(selectedVersion != null);
        progressBar.setVisible(false);
        progressBar.setValue(0);
        statusLabel.setText("准备就绪");
    }

    private void addLog(String message) {
        System.out.println("[ModDownload] " + message);
        if (callback != null) {
            callback.onDownloadStarted(message);
        }
    }

    // ==================== 列表渲染 ====================

    /**
     * 版本行渲染器。
     *
     * <p>格式与需求一致：类型图标 + 版本号（左），加载器-游戏版本（右）。
     * 图标按 Modrinth 的 version_type 取：release 用 Release.png，
     * beta 用 Beta.png，alpha 用 Alpha.png。</p>
     */
    private class VersionListCellRenderer extends JPanel
            implements ListCellRenderer<ModVersion> {

        private final JLabel iconLabel = new JLabel();
        private final JLabel versionLabel = new JLabel();
        private final JLabel metaLabel = new JLabel();

        private VersionListCellRenderer() {
            super(new BorderLayout(8, 0));
            setOpaque(true);
            setBorder(new EmptyBorder(4, 10, 4, 12));

            iconLabel.setPreferredSize(new Dimension(20, 22));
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

        @Override
        public Component getListCellRendererComponent(JList<? extends ModVersion> list,
                                                      ModVersion value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            setBackground(isSelected ? UiKit.PRIMARY_PALE : UiKit.CARD_BG);
            versionLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.TEXT);
            metaLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.TEXT_SECONDARY);

            if (value == null) {
                iconLabel.setIcon(null);
                versionLabel.setText("");
                metaLabel.setText("");
                return this;
            }

            iconLabel.setIcon(UiKit.versionIcon(badgeOf(value.versionType), 16));
            versionLabel.setText(value.versionNumber);

            String loaders = value.loaders == null || value.loaders.isEmpty()
                    ? "通用"
                    : value.loaders.stream().map(ModDownloadDialog::loaderLabel)
                    .collect(Collectors.joining(" / "));
            String games = value.gameVersions == null || value.gameVersions.isEmpty()
                    ? "未知"
                    : String.join(", ", value.gameVersions);
            metaLabel.setText(loaders + "-" + games);
            return this;
        }
    }

    /** Modrinth 的发版类型转成图标类型 */
    private static UiKit.VersionBadge badgeOf(String versionType) {
        if (versionType == null) {
            return UiKit.VersionBadge.RELEASE;
        }
        return switch (versionType.toLowerCase(Locale.ROOT)) {
            case "beta" -> UiKit.VersionBadge.OLD_BETA;
            case "alpha" -> UiKit.VersionBadge.OLD_ALPHA;
            default -> UiKit.VersionBadge.RELEASE;
        };
    }

    /** 加载器的显示名 */
    private static String loaderLabel(String loader) {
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
            default -> loader;
        };
    }
}
