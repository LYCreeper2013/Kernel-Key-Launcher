package cn.lycreeper.ui.dialogs;

import cn.lycreeper.core.Async;
import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.core.TaskMonitor;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.ui.VersionEvents;
import cn.lycreeper.version.LoaderType;
import cn.lycreeper.version.VersionInstaller;
import cn.lycreeper.version.VersionManager;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 版本管理：左侧选版本，右侧管理该版本的
 * 模组 / 资源包 / 光影 / 存档与版本名称，并保留校验修复、删除等操作。
 */
public class VersionManagerDialog extends JDialog {

    private final Path gameDir;
    private final VersionManager versionManager;
    private final VersionInstaller versionInstaller;
    private final String initialVersionId;

    private final DefaultListModel<VersionManager.InstalledVersion> listModel = new DefaultListModel<>();
    private final JList<VersionManager.InstalledVersion> versionList = new JList<>(listModel);
    private final JLabel countLabel = new JLabel(" ");
    private final JLabel detailName = new JLabel("未选择版本");
    private final JLabel detailPath = new JLabel(" ");
    private final JLabel detailState = new JLabel(" ");
    private final JTextArea logArea = UiKit.logArea();
    private final JProgressBar progressBar = new JProgressBar(0, 100);
    private final JLabel statusLabel = new JLabel("就绪");
    private final JButton repairButton = UiKit.button("校验并修复", UiKit.PRIMARY, Color.WHITE);
    private final JButton openDirButton = UiKit.button("打开版本目录", UiKit.DARK, Color.WHITE);
    private final JButton deleteButton = UiKit.button("删除", UiKit.DANGER, Color.WHITE);
    private final JButton refreshButton = UiKit.smallButton("刷新", UiKit.NEUTRAL);
    private final JButton cancelTaskButton = UiKit.button("取消操作", UiKit.WARNING, Color.WHITE);

    private final VersionFilePanel modsPanel =
            new VersionFilePanel("模组", "mods 目录为空：把 .jar 放进该目录后点「刷新」即可看到", false);
    private final VersionFilePanel resourcePacksPanel =
            new VersionFilePanel("资源包", "resourcepacks 目录为空：可把资源包 zip 或文件夹放进该目录");
    private final VersionFilePanel shaderPacksPanel =
            new VersionFilePanel("光影", "shaderpacks 目录为空：可把光影包 zip 或文件夹放进该目录");
    private final VersionSavePanel savesPanel = new VersionSavePanel();

    private final JTextField versionNameField = new JTextField(18);
    private final JButton renameButton = UiKit.smallButton("重命名", UiKit.PRIMARY);
    private final JLabel versionNameHint = new JLabel(" ");

    private TaskMonitor.Cancellable runningMonitor;
    private boolean busy;
    /** 上一帧详情里显示的版本 id，用来判断输入框要不要跟着换 */
    private String shownVersionId;

    public VersionManagerDialog(Window owner, Path gameDir) {
        this(owner, gameDir, null);
    }

    public VersionManagerDialog(Window owner, Path gameDir, String initialVersionId) {
        super(owner, "版本管理", ModalityType.APPLICATION_MODAL);
        this.gameDir = gameDir;
        this.versionManager = new VersionManager(gameDir);
        this.versionInstaller = new VersionInstaller(gameDir);
        this.initialVersionId = initialVersionId;

        buildUi();
        setSize(1040, 720);
        setMinimumSize(new Dimension(880, 560));
        setLocationRelativeTo(owner);

        reload();

        // 关掉对话框时取消后台任务，别让它往看不见的地方写日志
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                if (runningMonitor != null) {
                    runningMonitor.cancel();
                }
            }
        });
    }

    // ==================== 界面 ====================

    private void buildUi() {
        setLayout(new BorderLayout(0, 0));
        setBackground(UiKit.BG);

        JPanel header = new JPanel(new BorderLayout(10, 0));
        header.setBackground(UiKit.CARD_BG);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UiKit.BORDER),
                new EmptyBorder(10, 14, 10, 14)));

        JPanel titlePanel = UiKit.pageHeader("版本管理",
                "左侧选择版本，右侧管理该版本的模组 / 资源包 / 光影 / 存档与版本名称",
                UiKit.PRIMARY_DARK);

        JPanel headerRight = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        headerRight.setBackground(UiKit.CARD_BG);
        headerRight.add(countLabel);
        headerRight.add(refreshButton);

        header.add(titlePanel, BorderLayout.WEST);
        header.add(headerRight, BorderLayout.EAST);

        // ---- 左侧版本列表 ----
        versionList.setFont(UiKit.LABEL_FONT);
        versionList.setBackground(UiKit.CARD_BG);
        versionList.setFixedCellHeight(42);
        versionList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        versionList.setSelectionBackground(UiKit.PRIMARY_PALE);
        versionList.setSelectionForeground(UiKit.PRIMARY_DARK);
        versionList.setCellRenderer(new VersionCellRenderer());
        versionList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateDetails();
            }
        });

        JScrollPane listScroll = new JScrollPane(versionList);
        listScroll.setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, UiKit.BORDER));
        listScroll.getVerticalScrollBar().setUnitIncrement(16);
        listScroll.setPreferredSize(new Dimension(280, 400));

        // ---- 右侧：版本信息 + 重命名 + 分类面板 + 原操作/日志 ----
        JPanel right = new JPanel(new BorderLayout(0, 0));
        right.setBackground(UiKit.BG);

        JPanel rightTop = new JPanel();
        rightTop.setLayout(new BoxLayout(rightTop, BoxLayout.Y_AXIS));
        rightTop.setBackground(UiKit.BG);
        rightTop.setBorder(new EmptyBorder(10, 14, 4, 14));

        detailName.setFont(UiKit.TITLE_FONT);
        detailName.setForeground(UiKit.TEXT);
        detailName.setAlignmentX(Component.LEFT_ALIGNMENT);

        detailPath.setFont(UiKit.TINY_FONT);
        detailPath.setForeground(UiKit.MUTED);
        detailPath.setAlignmentX(Component.LEFT_ALIGNMENT);

        detailState.setFont(UiKit.LABEL_FONT);
        detailState.setForeground(UiKit.TEXT);
        detailState.setAlignmentX(Component.LEFT_ALIGNMENT);

        rightTop.add(detailName);
        rightTop.add(Box.createVerticalStrut(4));
        rightTop.add(detailPath);
        rightTop.add(Box.createVerticalStrut(4));
        rightTop.add(detailState);

        rightTop.add(Box.createVerticalStrut(8));

        // 版本名称重命名行
        JPanel renameRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        renameRow.setOpaque(false);
        renameRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel renameLabel = new JLabel("版本名称:");
        renameLabel.setFont(UiKit.LABEL_FONT);
        renameLabel.setForeground(UiKit.TEXT_SECONDARY);
        UiKit.styleTextField(versionNameField);
        versionNameField.setPreferredSize(new Dimension(220, UiKit.CONTROL_HEIGHT));
        versionNameField.setToolTipText("版本在 versions 目录下的名称；会同步重命名版本目录与 JSON / jar");
        renameButton.setToolTipText("把当前版本重命名为输入框中的名称");
        renameButton.addActionListener(e -> renameSelected());
        versionNameField.addActionListener(e -> renameSelected());
        versionNameHint.setFont(UiKit.TINY_FONT);
        versionNameHint.setForeground(UiKit.MUTED);
        renameRow.add(renameLabel);
        renameRow.add(versionNameField);
        renameRow.add(renameButton);
        renameRow.add(versionNameHint);
        rightTop.add(renameRow);
        rightTop.add(Box.createVerticalStrut(6));

        rightTop.add(Box.createVerticalStrut(4));

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actions.setOpaque(false);
        actions.setAlignmentX(Component.LEFT_ALIGNMENT);
        actions.add(repairButton);
        actions.add(openDirButton);
        actions.add(deleteButton);
        rightTop.add(actions);

        rightTop.setMaximumSize(new Dimension(Integer.MAX_VALUE, rightTop.getPreferredSize().height));
        right.add(rightTop, BorderLayout.NORTH);

        JTabbedPane tabs = UiKit.leftNavTabs();
        tabs.addTab("模组", modsPanel);
        tabs.addTab("资源包", resourcePacksPanel);
        tabs.addTab("光影", shaderPacksPanel);
        tabs.addTab("存档", savesPanel);
        UiKit.refreshTabForegrounds(tabs);
        tabs.addChangeListener(e -> UiKit.refreshTabForegrounds(tabs));

        JPanel tabArea = new JPanel(new BorderLayout());
        tabArea.setBackground(UiKit.BG);
        tabArea.setBorder(new EmptyBorder(0, 8, 4, 8));
        tabArea.add(tabs, BorderLayout.CENTER);

        JScrollPane logScroll = new JScrollPane(logArea);
        logScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        logScroll.setPreferredSize(new Dimension(100, 84));

        right.add(tabArea, BorderLayout.CENTER);
        right.add(logScroll, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, listScroll, right);
        split.setDividerLocation(280);
        split.setBorder(null);
        split.setDividerSize(0);

        add(header, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);

        // ---- 底部状态栏 ----
        JPanel footer = new JPanel(new BorderLayout(10, 0));
        footer.setBackground(UiKit.CARD_BG);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, UiKit.BORDER),
                new EmptyBorder(8, 14, 8, 14)));

        progressBar.setStringPainted(true);
        progressBar.setVisible(false);
        progressBar.setForeground(UiKit.PRIMARY);
        progressBar.setBackground(UiKit.PRIMARY_PALE);

        statusLabel.setFont(UiKit.TINY_FONT);
        statusLabel.setForeground(UiKit.MUTED);

        JPanel statusPanel = new JPanel();
        statusPanel.setLayout(new BoxLayout(statusPanel, BoxLayout.Y_AXIS));
        statusPanel.setOpaque(false);
        statusPanel.add(statusLabel);
        statusPanel.add(Box.createVerticalStrut(4));
        statusPanel.add(progressBar);

        cancelTaskButton.setVisible(false);
        cancelTaskButton.addActionListener(e -> {
            if (runningMonitor != null) {
                runningMonitor.cancel();
                appendLog("已请求取消，等待当前步骤结束...");
            }
        });

        JButton closeButton = UiKit.button("关闭", UiKit.NEUTRAL, Color.WHITE);
        closeButton.addActionListener(e -> dispose());

        JPanel footerRight = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        footerRight.setOpaque(false);
        footerRight.add(cancelTaskButton);
        footerRight.add(closeButton);

        footer.add(statusPanel, BorderLayout.CENTER);
        footer.add(footerRight, BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);

        // ---- 事件 ----
        refreshButton.addActionListener(e -> reload());
        repairButton.addActionListener(e -> repairSelected());
        openDirButton.addActionListener(e -> openSelectedDir());
        deleteButton.addActionListener(e -> deleteSelected());

        updateDetails();
    }

    private static class VersionCellRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value,
                                                      int index, boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof VersionManager.InstalledVersion version) {
                String text = version.displayName();
                if (!version.id.equals(version.displayName())) {
                    text += "　(" + version.id + ")";
                }
                if (version.broken) {
                    text += "  [警告]";
                }
                setText(text);
                setFont(UiKit.LABEL_FONT);
                setBorder(new EmptyBorder(8, 12, 8, 12));
                if (!isSelected) {
                    setBackground(UiKit.CARD_BG);
                    setForeground(version.broken || !version.hasJar ? UiKit.DANGER : UiKit.TEXT);
                }
            }
            return this;
        }
    }

    // ==================== 数据加载 ====================

    private void reload() {
        VersionManager.InstalledVersion previous = versionList.getSelectedValue();
        String targetId = previous != null ? previous.id : initialVersionId;

        appendLog("正在扫描已安装版本...");
        Async.supplyThen(versionManager::list, versions -> {
            listModel.clear();
            for (VersionManager.InstalledVersion version : versions) {
                listModel.addElement(version);
            }
            countLabel.setText("已安装 " + versions.size() + " 个版本");
            countLabel.setFont(UiKit.LABEL_FONT);
            countLabel.setForeground(UiKit.MUTED);

            if (targetId != null) {
                for (int i = 0; i < listModel.size(); i++) {
                    if (listModel.get(i).id.equals(targetId)) {
                        versionList.setSelectedIndex(i);
                        break;
                    }
                }
            }
            if (versionList.getSelectedIndex() < 0 && !listModel.isEmpty()) {
                versionList.setSelectedIndex(0);
            }
            appendLog("共 " + versions.size() + " 个版本");
            updateDetails();
        }, error -> appendLog("读取版本列表失败: " + error.getMessage()));
    }

    private void updateDetails() {
        VersionManager.InstalledVersion version = versionList.getSelectedValue();
        boolean has = version != null;

        repairButton.setEnabled(has && !busy);
        openDirButton.setEnabled(has && !busy);
        deleteButton.setEnabled(has && !busy);
        renameButton.setEnabled(has && !busy);
        versionNameField.setEnabled(has && !busy);

        if (!has) {
            detailName.setText("未选择版本");
            detailPath.setText(" ");
            detailState.setText(" ");
            shownVersionId = null;
            versionNameField.setText("");
            versionNameHint.setText(" ");
            modsPanel.setDirectory(null);
            resourcePacksPanel.setDirectory(null);
            shaderPacksPanel.setDirectory(null);
            savesPanel.setDirectory(null, null);
            return;
        }

        Path versionDir = LauncherPaths.versionDir(gameDir, version.id);
        detailName.setText(version.displayName() + (version.broken ? "（配置损坏）" : ""));
        detailPath.setText(versionDir.toString());

        StringBuilder state = new StringBuilder();
        state.append("加载器: ").append(version.loader.displayName());
        state.append("　·　类型: ").append(version.type == null ? "未知" : version.type);
        state.append("　·　客户端 jar: ").append(version.hasJar ? "有" : "缺失");
        if (version.broken) {
            state.append("　·　版本 JSON 解析失败");
        }
        detailState.setText(state.toString());
        detailState.setForeground(version.broken || !version.hasJar ? UiKit.DANGER : UiKit.TEXT);

        // 换到另一个版本时才重置输入框；重命名失败时保留用户输入
        if (!version.id.equals(shownVersionId)) {
            shownVersionId = version.id;
            versionNameField.setText(version.id);
            versionNameHint.setText(" ");
        }

        // 分类面板跟随游戏实际读取的目录：版本隔离开启时是 versions/<id>，否则是根目录
        Path launchDir = cn.lycreeper.core.LauncherConfig.get().isVersionIsolation()
                ? LauncherPaths.isolatedGameDir(gameDir, version.id) : gameDir;
        modsPanel.setDirectory(launchDir.resolve("mods"));
        resourcePacksPanel.setDirectory(launchDir.resolve("resourcepacks"));
        shaderPacksPanel.setDirectory(launchDir.resolve("shaderpacks"));
        // 备份跟旧工具箱一致，放在同一游戏目录的 backups 下
        savesPanel.setDirectory(launchDir.resolve("saves"),
                cn.lycreeper.util.WorldManager.backupsDir(launchDir));
    }

    // ==================== 操作 ====================

    private void renameSelected() {
        VersionManager.InstalledVersion version = versionList.getSelectedValue();
        if (version == null || busy) {
            return;
        }
        String newName = versionNameField.getText().trim();
        if (newName.isEmpty()) {
            versionNameHint.setText("请输入版本名称");
            return;
        }
        if (newName.equals(version.id)) {
            versionNameHint.setText("名称没有变化");
            return;
        }
        if (!newName.matches("[^\\\\/:*?\"<>|]+")) {
            versionNameHint.setText("不能包含 \\ / : * ? \" < > |");
            return;
        }
        if (versionManager.nameTaken(newName)) {
            versionNameHint.setText("该名称已被占用");
            return;
        }

        setBusy(true);
        appendLog("正在重命名版本: " + version.id + " → " + newName);
        Async.run(() -> {
            try {
                versionManager.rename(version.id, newName);
                // 当前选中的版本改过名后，配置里的 lastVersion 也要跟着换
                Async.onEdt(() -> {
                    cn.lycreeper.core.LauncherConfig cfg =
                            cn.lycreeper.core.LauncherConfig.get();
                    if (version.id.equals(cfg.getLastVersion())) {
                        cfg.setLastVersion(newName);
                        try {
                            cfg.save();
                        } catch (RuntimeException ignored) {
                        }
                    }
                    appendLog("[成功] 版本已重命名为: " + newName);
                    setBusy(false);
                    versionNameHint.setText("已重命名");
                    VersionEvents.fireVersionsChanged();
                    recallSelection(newName);
                });
            } catch (IOException e) {
                Async.onEdt(() -> {
                    appendLog("[失败] 重命名失败: " + e.getMessage());
                    versionNameHint.setText("重命名失败");
                    setBusy(false);
                });
            }
        });
    }

    /** 重命名 / 删除后重新扫描，并尽量选中指定版本。 */
    private void recallSelection(String targetId) {
        Async.supplyThen(versionManager::list, versions -> {
            listModel.clear();
            for (VersionManager.InstalledVersion version : versions) {
                listModel.addElement(version);
            }
            countLabel.setText("已安装 " + versions.size() + " 个版本");
            for (int i = 0; i < listModel.size(); i++) {
                if (listModel.get(i).id.equals(targetId)) {
                    versionList.setSelectedIndex(i);
                    break;
                }
            }
            if (versionList.getSelectedIndex() < 0 && !listModel.isEmpty()) {
                versionList.setSelectedIndex(0);
            }
            updateDetails();
        }, error -> appendLog("读取版本列表失败: " + error.getMessage()));
    }

    private void repairSelected() {
        VersionManager.InstalledVersion version = versionList.getSelectedValue();
        if (version == null || busy) {
            return;
        }
        setBusy(true);
        appendLog("开始校验并修复: " + version.displayName());
        appendLog("提示: 修复会按 sha1 全量校验依赖库与资源，较大版本可能需要几分钟");

        runningMonitor = new TaskMonitor.Cancellable(
                message -> Async.onEdt(() -> appendLog(message)),
                fraction -> Async.onEdt(() -> applyProgress(fraction)));

        Async.run(() -> {
            try {
                if (version.loader == LoaderType.VANILLA) {
                    versionInstaller.repairVanilla(version.id, runningMonitor);
                } else {
                    versionInstaller.repairRuntime(version.id, runningMonitor);
                }
                Async.onEdt(() -> {
                    appendLog("[成功] 修复完成: " + version.id);
                    VersionEvents.fireVersionsChanged();
                    setBusy(false);
                    recallSelection(version.id);
                });
            } catch (TaskMonitor.CancelledException e) {
                Async.onEdt(() -> {
                    appendLog("已取消修复");
                    setBusy(false);
                });
            } catch (Exception e) {
                Async.onEdt(() -> {
                    appendLog("[失败] 修复失败: " + e.getMessage());
                    setBusy(false);
                });
            }
        });
    }

    private void openSelectedDir() {
        VersionManager.InstalledVersion version = versionList.getSelectedValue();
        if (version == null) {
            return;
        }
        Path dir = LauncherPaths.versionDir(gameDir, version.id);
        if (!Files.isDirectory(dir)) {
            appendLog("版本目录不存在: " + dir);
            return;
        }
        try {
            if (Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(dir.toFile());
                appendLog("已打开目录: " + dir);
            } else {
                appendLog("当前系统不支持直接打开目录，路径: " + dir);
            }
        } catch (Exception e) {
            appendLog("打开目录失败: " + e.getMessage());
        }
    }

    private void deleteSelected() {
        VersionManager.InstalledVersion version = versionList.getSelectedValue();
        if (version == null || busy) {
            return;
        }
        setBusy(true);

        // 先查有没有别的版本继承它（删基础版本会让一串版本失效）
        Async.supplyThen(() -> versionManager.dependentsOf(version.id), dependents -> {
            setBusy(false);
            if (!dependents.isEmpty()) {
                JOptionPane.showMessageDialog(this,
                        "无法删除 " + version.displayName() + "：\n\n以下版本继承了它，需要先删除它们：\n"
                                + String.join("\n", dependents),
                        "存在依赖", JOptionPane.WARNING_MESSAGE);
                return;
            }
            Path dir = LauncherPaths.versionDir(gameDir, version.id);
            int result = JOptionPane.showConfirmDialog(this,
                    "确定要删除版本 " + version.displayName() + " 吗？\n\n"
                            + dir + "\n\n该操作会删除整个版本目录，且不可恢复。\n"
                            + "若开启了版本隔离，该版本目录里的模组、资源包、光影和存档也会一并删除。",
                    "删除版本", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (result != JOptionPane.YES_OPTION) {
                return;
            }
            setBusy(true);
            appendLog("正在删除版本: " + version.id);
            Async.run(() -> {
                try {
                    versionManager.delete(version.id);
                    Async.onEdt(() -> {
                        appendLog("[成功] 已删除版本: " + version.id);
                        VersionEvents.fireVersionsChanged();
                        setBusy(false);
                        reload();
                    });
                } catch (IOException e) {
                    Async.onEdt(() -> {
                        appendLog("[失败] 删除失败: " + e.getMessage());
                        setBusy(false);
                    });
                }
            });
        }, error -> {
            setBusy(false);
            appendLog("检查版本依赖失败: " + error.getMessage());
        });
    }

    // ==================== 辅助 ====================

    private void setBusy(boolean value) {
        this.busy = value;
        refreshButton.setEnabled(!value);
        versionList.setEnabled(!value);
        cancelTaskButton.setVisible(value);
        cancelTaskButton.setEnabled(value);
        progressBar.setVisible(value);
        if (value) {
            progressBar.setIndeterminate(false);
            progressBar.setValue(0);
        }
        updateDetails();
    }

    private void applyProgress(double fraction) {
        if (fraction < 0) {
            progressBar.setIndeterminate(true);
            progressBar.setVisible(true);
        } else {
            progressBar.setIndeterminate(false);
            progressBar.setVisible(true);
            progressBar.setValue((int) Math.round(Math.min(1.0, fraction) * 100));
        }
    }

    private void appendLog(String message) {
        UiKit.appendLog(logArea, message);
        statusLabel.setText(message);
    }
}
