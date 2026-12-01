package cn.lycreeper.ui.dialogs;

import cn.lycreeper.ui.UiKit;
import cn.lycreeper.util.ModrinthService;
import cn.lycreeper.util.ModrinthService.*;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.border.TitledBorder;
import java.awt.*;
import java.awt.event.*;
import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

public class ModDownloadDialog extends JDialog {

    // Mod 信息
    private final String modName;
    private final String modSlug;
    private final String iconUrl;
    private final String savePath;

    // UI 组件
    private JLabel modIconLabel;
    private JLabel modNameLabel;
    private JLabel modSlugLabel;
    private JLabel savePathLabel;
    private JLabel selectedVersionLabel;
    private JComboBox<String> versionFilterCombo;
    private JComboBox<String> gameVersionFilterCombo;
    private JComboBox<String> loaderFilterCombo;
    private JList<ModVersion> versionList;
    private DefaultListModel<ModVersion> versionListModel;
    private JTextArea versionDetailArea;
    private JButton downloadButton;
    private JProgressBar progressBar;
    private JLabel statusLabel;
    private JCheckBox downloadDependenciesCheckbox;

    // 服务
    private ModrinthService modrinthService;
    private List<ModVersion> allVersions;
    private ModVersion selectedVersion;
    private boolean isDownloading = false;

    // 回调
    private DownloadCallback callback;

    public interface DownloadCallback {
        void onDownloadStarted(String fileName);
        void onDownloadProgress(int percent);
        void onDownloadComplete(String filePath);
        void onDownloadFailed(String error);
    }

    public ModDownloadDialog(Window owner, String modName, String modSlug, String iconUrl, String savePath) {
        super(owner, "Mod下载 - " + modName, ModalityType.APPLICATION_MODAL);
        this.modName = modName;
        this.modSlug = modSlug;
        this.iconUrl = iconUrl;
        this.savePath = savePath;

        modrinthService = new ModrinthService();

        initUI();
        loadVersions();

        setSize(750, 650);
        setLocationRelativeTo(owner);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
    }

    public void setDownloadCallback(DownloadCallback callback) {
        this.callback = callback;
    }

    private void initUI() {
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(UiKit.BG);

        // 头部信息区域
        root.add(createHeaderPanel(), BorderLayout.NORTH);

        // 中间内容区域
        root.add(createContentPanel(), BorderLayout.CENTER);

        // 底部状态栏
        root.add(createStatusPanel(), BorderLayout.SOUTH);

        setContentPane(root);
    }

    /**
     * 头部卡片：白色底 + 底部分隔线，和「安装游戏」对话框的头部保持同一套样式。
     */
    private JPanel createHeaderPanel() {
        JPanel header = new JPanel(new BorderLayout(15, 0));
        header.setBackground(UiKit.CARD_BG);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UiKit.BORDER),
                new EmptyBorder(15, 15, 15, 15)));

        // Mod 图标
        JPanel iconPanel = new JPanel(new BorderLayout());
        iconPanel.setBackground(UiKit.CARD_BG);
        modIconLabel = new JLabel();
        modIconLabel.setPreferredSize(new Dimension(80, 80));
        modIconLabel.setHorizontalAlignment(SwingConstants.CENTER);
        modIconLabel.setVerticalAlignment(SwingConstants.CENTER);
        modIconLabel.setBorder(BorderFactory.createLineBorder(UiKit.BORDER_STRONG));
        // 远程图标加载完成前先显示通用整合包图标，加载失败也保持这个占位。
        modIconLabel.setIcon(UiKit.imageIcon("/pack.png", 56, 10));
        modIconLabel.setText("");
        iconPanel.add(modIconLabel, BorderLayout.CENTER);

        // Mod 信息
        JPanel infoPanel = new JPanel();
        infoPanel.setLayout(new BoxLayout(infoPanel, BoxLayout.Y_AXIS));
        infoPanel.setBackground(UiKit.CARD_BG);

        modNameLabel = new JLabel(modName);
        modNameLabel.setFont(UiKit.HEADING_FONT);
        modNameLabel.setForeground(UiKit.TEXT);

        modSlugLabel = new JLabel("ID: " + modSlug);
        modSlugLabel.setFont(UiKit.SMALL_FONT);
        modSlugLabel.setForeground(UiKit.TEXT_SECONDARY);

        savePathLabel = new JLabel("保存路径: " + savePath);
        savePathLabel.setFont(UiKit.SMALL_FONT);
        savePathLabel.setForeground(UiKit.TEXT_SECONDARY);

        infoPanel.add(modNameLabel);
        infoPanel.add(Box.createVerticalStrut(5));
        infoPanel.add(modSlugLabel);
        infoPanel.add(Box.createVerticalStrut(5));
        infoPanel.add(savePathLabel);

        header.add(iconPanel, BorderLayout.WEST);
        header.add(infoPanel, BorderLayout.CENTER);

        // 加载图标
        loadIcon();

        return header;
    }

    private JPanel createContentPanel() {
        JPanel content = new JPanel(new BorderLayout(10, 10));
        content.setBackground(UiKit.BG);
        content.setBorder(new EmptyBorder(10, 15, 10, 15));

        // 基本信息区域
        JPanel infoPanel = createInfoPanel();

        // 版本列表区域
        JPanel versionPanel = createVersionPanel();

        // 下载选项区域
        JPanel downloadPanel = createDownloadPanel();

        // 组装
        JPanel topPanel = new JPanel(new BorderLayout());
        topPanel.setBackground(UiKit.BG);
        topPanel.add(infoPanel, BorderLayout.NORTH);
        topPanel.add(versionPanel, BorderLayout.CENTER);

        content.add(topPanel, BorderLayout.CENTER);
        content.add(downloadPanel, BorderLayout.SOUTH);

        return content;
    }

    private JPanel createInfoPanel() {
        JPanel panel = UiKit.card();
        panel.setLayout(new GridBagLayout());
        panel.setBackground(UiKit.CARD_BG);

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(5, 5, 5, 5);
        gbc.anchor = GridBagConstraints.WEST;

        // 标题
        JLabel titleLabel = new JLabel("Mod 信息");
        titleLabel.setFont(UiKit.TITLE_FONT);
        titleLabel.setForeground(UiKit.TEXT);
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.gridwidth = 2;
        panel.add(titleLabel, gbc);

        // Mod Slug
        gbc.gridy = 1;
        gbc.gridwidth = 1;
        panel.add(labeledValue("Mod Slug:"), gbc);
        gbc.gridx = 1;
        panel.add(new JLabel(modSlug), gbc);

        // 保存路径
        gbc.gridx = 0;
        gbc.gridy = 2;
        panel.add(labeledValue("保存路径:"), gbc);
        gbc.gridx = 1;
        JLabel pathValue = new JLabel(savePath);
        pathValue.setForeground(UiKit.TEXT_SECONDARY);
        panel.add(pathValue, gbc);

        // 当前版本
        gbc.gridx = 0;
        gbc.gridy = 3;
        panel.add(labeledValue("当前版本:"), gbc);
        gbc.gridx = 1;
        selectedVersionLabel = new JLabel("未选择");
        selectedVersionLabel.setForeground(UiKit.PRIMARY_DARK);
        selectedVersionLabel.setFont(UiKit.SMALL_BOLD_FONT);
        panel.add(selectedVersionLabel, gbc);

        return panel;
    }

    /** 生成统一字号/颜色的说明标签。 */
    private static JLabel labeledValue(String text) {
        JLabel label = new JLabel(text);
        label.setFont(UiKit.LABEL_FONT);
        label.setForeground(UiKit.TEXT_SECONDARY);
        return label;
    }

    private JPanel createVersionPanel() {
        JPanel panel = UiKit.card();
        panel.setLayout(new BorderLayout(10, 10));
        panel.setBackground(UiKit.CARD_BG);

        // 标题和筛选栏都要显示，标题放 NORTH、筛选栏紧随其下
        // 不能都塞进 NORTH（后添加的会覆盖先添加的）。
        JPanel titleWrap = new JPanel(new BorderLayout());
        titleWrap.setBackground(UiKit.CARD_BG);
        titleWrap.add(UiKit.sectionHeader("可用版本列表"), BorderLayout.NORTH);

        // 筛选栏
        JPanel filterPanel = createFilterPanel();
        titleWrap.add(filterPanel, BorderLayout.CENTER);
        panel.add(titleWrap, BorderLayout.NORTH);

        // 版本列表
        versionListModel = new DefaultListModel<>();
        versionList = new JList<>(versionListModel);
        versionList.setCellRenderer(new VersionListCellRenderer());
        versionList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        versionList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                onVersionSelected();
            }
        });
        JScrollPane listScroll = new JScrollPane(versionList);
        UiKit.styleScrollPane(listScroll);
        listScroll.setPreferredSize(new Dimension(400, 200));
        panel.add(listScroll, BorderLayout.CENTER);

        // 版本详情区域
        JPanel detailPanel = createVersionDetailPanel();
        panel.add(detailPanel, BorderLayout.SOUTH);

        return panel;
    }

    private JPanel createFilterPanel() {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 15, 10));
        panel.setBackground(UiKit.CARD_BG);
        panel.setBorder(new EmptyBorder(0, 0, 10, 0));

        JLabel filterLabel = new JLabel("筛选:");
        filterLabel.setFont(UiKit.LABEL_FONT);
        panel.add(filterLabel);

        versionFilterCombo = new JComboBox<>(new String[]{"所有版本", "按游戏版本", "按加载器"});
        versionFilterCombo.setPreferredSize(new Dimension(120, 28));
        versionFilterCombo.addActionListener(e -> onFilterChanged());
        panel.add(versionFilterCombo);

        gameVersionFilterCombo = new JComboBox<>();
        gameVersionFilterCombo.setPreferredSize(new Dimension(120, 28));
        gameVersionFilterCombo.setVisible(false);
        gameVersionFilterCombo.addActionListener(e -> applyFilter());
        panel.add(gameVersionFilterCombo);

        loaderFilterCombo = new JComboBox<>(new String[]{"fabric", "forge", "quilt", "neoforge"});
        loaderFilterCombo.setPreferredSize(new Dimension(100, 28));
        loaderFilterCombo.setVisible(false);
        loaderFilterCombo.addActionListener(e -> applyFilter());
        panel.add(loaderFilterCombo);

        // 下拉框统一走 UiKit 的扁平样式。
        UiKit.styleComboBox(versionFilterCombo);
        UiKit.styleComboBox(gameVersionFilterCombo);
        UiKit.styleComboBox(loaderFilterCombo);

        return panel;
    }

    private JPanel createVersionDetailPanel() {
        JPanel panel = new JPanel(new BorderLayout(5, 5));
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(UiKit.BORDER),
                "版本详情",
                TitledBorder.LEFT,
                TitledBorder.TOP,
                UiKit.SMALL_BOLD_FONT,
                UiKit.TEXT
        ));

        versionDetailArea = new JTextArea(4, 40);
        versionDetailArea.setEditable(false);
        versionDetailArea.setFont(UiKit.TINY_FONT);
        versionDetailArea.setBackground(UiKit.SURFACE_SOFT);
        versionDetailArea.setForeground(UiKit.TEXT);
        versionDetailArea.setCaretColor(UiKit.PRIMARY_DARK);
        versionDetailArea.setSelectionColor(UiKit.PRIMARY_SOFT);
        versionDetailArea.setLineWrap(true);
        versionDetailArea.setWrapStyleWord(true);

        JScrollPane detailScroll = new JScrollPane(versionDetailArea);
        UiKit.styleScrollPane(detailScroll);
        detailScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        detailScroll.getViewport().setBackground(UiKit.SURFACE_SOFT);
        panel.add(detailScroll, BorderLayout.CENTER);

        return panel;
    }

    private JPanel createDownloadPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        panel.setBorder(new EmptyBorder(15, 15, 15, 15));

        // 自动下载前置 Mod 选项
        downloadDependenciesCheckbox = new JCheckBox("自动下载前置 Mod", true);
        downloadDependenciesCheckbox.setFont(UiKit.LABEL_FONT);
        downloadDependenciesCheckbox.setForeground(UiKit.TEXT);
        downloadDependenciesCheckbox.setOpaque(false);

        // 下载按钮：走 UiKit 的按钮助手，字体/圆角/悬停与其他页面一致。
        downloadButton = UiKit.button("下载选中的版本", UiKit.SUCCESS, Color.WHITE);
        downloadButton.setPreferredSize(new Dimension(200, 40));
        downloadButton.setEnabled(false);
        downloadButton.addActionListener(e -> downloadMod());

        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.CENTER));
        buttonPanel.setOpaque(false);
        buttonPanel.add(downloadButton);

        panel.add(downloadDependenciesCheckbox);
        panel.add(Box.createVerticalStrut(10));
        panel.add(buttonPanel);

        return panel;
    }

    private JPanel createStatusPanel() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(UiKit.SURFACE_SOFT);
        panel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, UiKit.BORDER),
                new EmptyBorder(8, 15, 8, 15)
        ));

        statusLabel = new JLabel("准备就绪");
        statusLabel.setFont(UiKit.SMALL_FONT);
        statusLabel.setForeground(UiKit.TEXT_SECONDARY);

        progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        progressBar.setPreferredSize(new Dimension(150, 20));
        progressBar.setVisible(false);

        panel.add(statusLabel, BorderLayout.WEST);
        panel.add(progressBar, BorderLayout.EAST);

        return panel;
    }

    private void loadIcon() {
        // 走 UiKit 的缓存加载，同一个 Mod 不会重复下载图片
        modIconLabel.setIcon(UiKit.cachedRemoteIcon(iconUrl, 56, 10, "/pack.png", modIconLabel));
        modIconLabel.setText("");
    }

    private void loadVersions() {
        statusLabel.setText("正在加载版本列表...");
        downloadButton.setEnabled(false);

        modrinthService.getModVersionsAsync(modSlug)
                .thenAccept(versions -> {
                    SwingUtilities.invokeLater(() -> {
                        allVersions = versions;
                        versionListModel.clear();
                        for (ModVersion v : versions) {
                            versionListModel.addElement(v);
                        }

                        // 初始化筛选器
                        initFilters();

                        statusLabel.setText("找到 " + versions.size() + " 个版本");
                        if (!versions.isEmpty()) {
                            versionList.setSelectedIndex(0);
                            downloadButton.setEnabled(true);
                        }
                    });
                })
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

    private void initFilters() {
        if (allVersions == null) return;

        // 获取所有唯一的游戏版本
        List<String> gameVersions = allVersions.stream()
                .flatMap(v -> v.gameVersions.stream())
                .distinct()
                .sorted((a, b) -> b.compareTo(a))
                .collect(Collectors.toList());

        gameVersionFilterCombo.removeAllItems();
        for (String v : gameVersions) {
            gameVersionFilterCombo.addItem(v);
        }
    }

    private void onFilterChanged() {
        int selected = versionFilterCombo.getSelectedIndex();

        gameVersionFilterCombo.setVisible(selected == 1);
        loaderFilterCombo.setVisible(selected == 2);

        if (selected == 0) {
            applyFilter();
        }
    }

    private void applyFilter() {
        if (allVersions == null) return;

        int filterType = versionFilterCombo.getSelectedIndex();
        List<ModVersion> filtered = new java.util.ArrayList<>(allVersions);

        if (filterType == 1) {
            String selectedGameVersion = (String) gameVersionFilterCombo.getSelectedItem();
            if (selectedGameVersion != null) {
                filtered = filtered.stream()
                        .filter(v -> v.gameVersions.contains(selectedGameVersion))
                        .collect(Collectors.toList());
            }
        } else if (filterType == 2) {
            String selectedLoader = (String) loaderFilterCombo.getSelectedItem();
            if (selectedLoader != null) {
                filtered = filtered.stream()
                        .filter(v -> v.loaders.contains(selectedLoader))
                        .collect(Collectors.toList());
            }
        }

        versionListModel.clear();
        for (ModVersion v : filtered) {
            versionListModel.addElement(v);
        }

        if (!filtered.isEmpty()) {
            versionList.setSelectedIndex(0);
            statusLabel.setText("找到 " + filtered.size() + " 个版本");
        } else {
            statusLabel.setText("没有符合条件的版本");
            downloadButton.setEnabled(false);
        }
    }

    private void onVersionSelected() {
        selectedVersion = versionList.getSelectedValue();
        if (selectedVersion == null) return;

        // 更新选择的版本显示
        selectedVersionLabel.setText(selectedVersion.name + " (" + selectedVersion.versionNumber + ")");

        // 更新版本详情
        String detail = String.format("""
            版本号: %s
            名称: %s
            发布日期: %s
            支持的 Minecraft 版本: %s
            支持的加载器: %s
            前置依赖:
            """,
                selectedVersion.versionNumber,
                selectedVersion.name,
                selectedVersion.datePublished != null ? selectedVersion.datePublished.substring(0, 10) : "未知",
                selectedVersion.gameVersions.isEmpty() ? "未知"
                        : String.join(", ", selectedVersion.gameVersions),
                selectedVersion.loaders.isEmpty() ? "通用"
                        : String.join(" / ", selectedVersion.loaders.stream()
                        .map(ModDownloadDialog::loaderLabel).toList())
        );

        // 把依赖也列出来，方便判断前置是否齐全
        if (selectedVersion.dependencies == null || selectedVersion.dependencies.isEmpty()) {
            detail += "  无\n";
        } else {
            for (Dependency dependency : selectedVersion.dependencies) {
                detail += "  • " + dependencyLabel(dependency) + "\n";
            }
        }
        detail += "文件列表:\n";

        for (ModFile file : selectedVersion.files) {
            detail += String.format("  • %s (%.2f MB)%s\n",
                    file.filename,
                    file.size / 1024.0 / 1024.0,
                    file.primary ? " [主要]" : "");
        }

        versionDetailArea.setText(detail);
        versionDetailArea.setCaretPosition(0);

        downloadButton.setEnabled(true);
    }

    private void downloadMod() {
        if (selectedVersion == null) {
            JOptionPane.showMessageDialog(this, "请先选择一个版本", "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }

        if (selectedVersion.files.isEmpty()) {
            JOptionPane.showMessageDialog(this, "该版本没有可下载的文件", "错误", JOptionPane.ERROR_MESSAGE);
            return;
        }

        isDownloading = true;
        downloadButton.setEnabled(false);
        progressBar.setVisible(true);
        progressBar.setValue(0);

        ModFile primaryFile = selectedVersion.files.stream()
                .filter(f -> f.primary)
                .findFirst()
                .orElse(selectedVersion.files.get(0));

        // 确认下载
        String gameVersions = String.join(", ", selectedVersion.gameVersions);
        String loaders = String.join(", ", selectedVersion.loaders);

        Path targetPath = Paths.get(savePath, primaryFile.filename);
        boolean alreadyInstalled = java.nio.file.Files.isRegularFile(targetPath);
        if (!alreadyInstalled) {
            // 同名文件没有，但同项目别的版本已经有了，也提示一下
            alreadyInstalled = ModrinthService.looksInstalled(Paths.get(savePath), modSlug, modName);
        }

        String warning = alreadyInstalled
                ? "\n\n注意：目录中已有该模组，继续下载会替换现有文件。\n如只是想换版本，建议先在 mods 目录里删掉旧文件。"
                : "";

        int confirm = JOptionPane.showConfirmDialog(this,
                String.format("即将下载:\n\n版本: %s (%s)\n文件: %s\n大小: %.2f MB\n\n支持的 Minecraft: %s\n支持的加载器: %s%s\n\n是否继续？",
                        selectedVersion.name,
                        selectedVersion.versionNumber,
                        primaryFile.filename,
                        primaryFile.size / 1024.0 / 1024.0,
                        gameVersions,
                        loaders,
                        warning),
                "确认下载",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.QUESTION_MESSAGE);

        if (confirm != JOptionPane.YES_OPTION) {
            resetDownloadState();
            return;
        }

        if (alreadyInstalled) {
            addLog("注意：目录中已存在 " + modName + "，本次下载会替换原有文件");
        }

        statusLabel.setText("正在下载: " + primaryFile.filename);
        if (callback != null) {
            callback.onDownloadStarted(primaryFile.filename);
        }

        // 创建保存目录
        File saveDir = new File(savePath);
        if (!saveDir.exists()) {
            saveDir.mkdirs();
        }

        // 下载主 Mod
        modrinthService.downloadModAsync(primaryFile.url, targetPath, progress -> {
            SwingUtilities.invokeLater(() -> {
                int percent = (int) progress.percentage;
                progressBar.setValue(percent);
                statusLabel.setText(String.format("下载中: %.1f%% - %s", progress.percentage, progress.status));
                if (callback != null) {
                    callback.onDownloadProgress(percent);
                }
            });
        }).thenAccept(path -> {
            // 下载完成
            SwingUtilities.invokeLater(() -> {
                statusLabel.setText("下载完成！");
                progressBar.setValue(100);

                if (callback != null) {
                    callback.onDownloadComplete(path.toString());
                }

                addLog("[完成] 下载完成: " + primaryFile.filename);

                // 自动下载前置 Mod
                if (downloadDependenciesCheckbox.isSelected() && selectedVersion.dependencies != null) {
                    downloadDependencies(selectedVersion.dependencies,
                            selectedVersion.gameVersions.isEmpty() ? "1.20.4" : selectedVersion.gameVersions.get(0),
                            selectedVersion.loaders.isEmpty() ? "fabric" : selectedVersion.loaders.get(0));
                } else {
                    showDownloadCompleteDialog(primaryFile.filename);
                }
            });
        }).exceptionally(ex -> {
            SwingUtilities.invokeLater(() -> {
                statusLabel.setText("下载失败");
                progressBar.setVisible(false);
                if (callback != null) {
                    callback.onDownloadFailed(ex.getMessage());
                }
                addLog("[失败] 下载失败: " + ex.getMessage());
                JOptionPane.showMessageDialog(this,
                        "下载失败: " + ex.getMessage(),
                        "错误", JOptionPane.ERROR_MESSAGE);
                resetDownloadState();
            });
            return null;
        });
    }

    private void downloadDependencies(List<Dependency> dependencies, String gameVersion, String loader) {
        List<Dependency> requiredDeps = dependencies.stream()
                .filter(d -> "required".equals(d.dependencyType) && d.projectId != null)
                .collect(Collectors.toList());

        if (requiredDeps.isEmpty()) {
            showDownloadCompleteDialog(null);
            return;
        }

        addLog("检测到 " + requiredDeps.size() + " 个前置 Mod，开始下载...");

        // 逐个下载前置 Mod
        CompletableFuture<Void> future = CompletableFuture.completedFuture(null);
        for (Dependency dep : requiredDeps) {
            future = future.thenCompose(v -> downloadSingleDependency(dep.projectId, gameVersion, loader));
        }

        future.thenRun(() -> {
            SwingUtilities.invokeLater(() -> {
                addLog("所有前置 Mod 下载完成！");
                showDownloadCompleteDialog(null);
            });
        }).exceptionally(ex -> {
            SwingUtilities.invokeLater(() -> {
                addLog("前置 Mod 下载失败: " + ex.getMessage());
                showDownloadCompleteDialog(null);
            });
            return null;
        });
    }

    private CompletableFuture<Void> downloadSingleDependency(String projectId, String gameVersion, String loader) {
        // 前置已经装过就不再下一次，避免同一项目装两份或覆盖用户手动放的版本
        Path modsDir = Paths.get(savePath);
        if (ModrinthService.looksInstalled(modsDir, projectId, null)) {
            addLog("前置 Mod 已存在，跳过: " + projectId);
            return CompletableFuture.completedFuture(null);
        }

        addLog("正在下载前置 Mod: " + projectId);

        return modrinthService.getLatestCompatibleVersionAsync(projectId, gameVersion, loader)
                .thenCompose(version -> {
                    if (version == null || version.files.isEmpty()) {
                        addLog("未找到前置 Mod 的兼容版本: " + projectId);
                        return CompletableFuture.completedFuture(null);
                    }

                    ModFile file = version.files.stream()
                            .filter(f -> f.primary)
                            .findFirst()
                            .orElse(version.files.get(0));

                    Path targetPath = Paths.get(savePath, file.filename);
                    if (java.nio.file.Files.isRegularFile(targetPath)) {
                        addLog("  已存在，跳过: " + file.filename);
                        return CompletableFuture.completedFuture(null);
                    }

                    addLog("  下载: " + file.filename);

                    return modrinthService.downloadModAsync(file.url, targetPath, null)
                            .thenAccept(path -> {
                                addLog("  [完成] 前置 Mod 下载完成: " + file.filename);
                            });
                })
                .exceptionally(ex -> {
                    addLog("  [失败] 前置 Mod 下载失败: " + ex.getMessage());
                    return null;
                });
    }

    private void showDownloadCompleteDialog(String fileName) {
        progressBar.setVisible(false);

        int option = JOptionPane.showConfirmDialog(this,
                "下载完成！\n\n是否打开所在文件夹？",
                "下载完成",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.INFORMATION_MESSAGE);

        if (option == JOptionPane.YES_OPTION) {
            try {
                Desktop.getDesktop().open(new File(savePath));
            } catch (Exception ex) {
                ex.printStackTrace();
            }
        }

        resetDownloadState();
    }

    private void resetDownloadState() {
        isDownloading = false;
        downloadButton.setEnabled(true);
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

    // 版本列表渲染器：版本号 + 支持的游戏版本与加载器
    private static class VersionListCellRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value,
                                                      int index, boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof ModVersion) {
                ModVersion v = (ModVersion) value;
                // 游戏版本全部列出，中间用逗号分隔
                String gameVersions = v.gameVersions == null || v.gameVersions.isEmpty()
                        ? "未知游戏版本" : String.join(", ", v.gameVersions);
                String loaders = v.loaders == null || v.loaders.isEmpty()
                        ? "通用" : String.join(" / ", v.loaders.stream()
                        .map(ModDownloadDialog::loaderLabel)
                        .toList());
                setText(String.format(
                        "<html><b>%s</b>&nbsp;&nbsp;<font color='#0f766e'>%s | %s</font>"
                                + "<br><font size='2' color='#737373'>%s</font></html>",
                        v.versionNumber, summarizeGameVersions(v.gameVersions), loaders,
                        gameVersions));
            }
            return this;
        }
    }

    /** 版本很多时只显示首尾，例如「1.19.2 - 1.21.1」 */
    private static String summarizeGameVersions(List<String> versions) {
        if (versions == null || versions.isEmpty()) {
            return "未知";
        }
        if (versions.size() == 1) {
            return versions.get(0);
        }
        return versions.get(versions.size() - 1) + " - " + versions.get(0);
    }

    /** 加载器的显示名 */
    private static String loaderLabel(String loader) {
        if (loader == null) {
            return "通用";
        }
        return switch (loader.toLowerCase(java.util.Locale.ROOT)) {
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

    /** 依赖的显示文字：类型 + 项目 ID */
    private static String dependencyLabel(Dependency dependency) {
        String type = switch (dependency.dependencyType == null ? ""
                : dependency.dependencyType.toLowerCase(java.util.Locale.ROOT)) {
            case "required" -> "必需";
            case "optional" -> "可选";
            case "incompatible" -> "不兼容";
            case "embedded" -> "已内置";
            default -> "依赖";
        };
        String target = dependency.projectId != null && !dependency.projectId.isBlank()
                ? dependency.projectId : dependency.versionId;
        return type + "：" + (target == null || target.isBlank() ? "未知项目" : target);
    }
}
