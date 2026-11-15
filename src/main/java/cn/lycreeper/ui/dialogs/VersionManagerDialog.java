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
import java.util.List;

/**
 * 版本管理对话框：查看 / 校验修复 / 删除已安装的游戏版本。
 *
 * <p>「下载」页负责"装新的"，「版本管理」负责"保养旧的"：给出每个版本的
 * 加载器与完整性状态，并提供一键校验修复（按 sha1 重查所有依赖库与资源），
 * 删除时还会拦截"被加载器版本继承的原版版本"，避免删掉基础版本导致一串版本失效。</p>
 */
public class VersionManagerDialog extends JDialog {

    private final Path gameDir;
    private final VersionManager versionManager;
    private final VersionInstaller versionInstaller;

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

    private TaskMonitor.Cancellable runningMonitor;
    private boolean busy;

    public VersionManagerDialog(Window owner, Path gameDir) {
        super(owner, "版本管理", ModalityType.APPLICATION_MODAL);
        this.gameDir = gameDir;
        this.versionManager = new VersionManager(gameDir);
        this.versionInstaller = new VersionInstaller(gameDir);

        buildUi();
        setSize(880, 560);
        setMinimumSize(new Dimension(720, 440));
        setLocationRelativeTo(owner);

        reload();

        // 关闭时取消正在跑的任务，避免后台线程继续写日志到一个已经不可见的对话框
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

        JPanel titlePanel = UiKit.pageHeader("版本管理", "游戏目录: " + gameDir,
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
        listScroll.setPreferredSize(new Dimension(320, 400));

        // ---- 右侧详情 + 操作 + 日志 ----
        JPanel right = new JPanel(new BorderLayout(0, 8));
        right.setBackground(UiKit.BG);
        right.setBorder(new EmptyBorder(12, 12, 12, 12));

        JPanel rightTop = new JPanel();
        rightTop.setLayout(new BoxLayout(rightTop, BoxLayout.Y_AXIS));
        rightTop.setOpaque(false);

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
        rightTop.add(Box.createVerticalStrut(10));

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actions.setOpaque(false);
        actions.add(repairButton);
        actions.add(openDirButton);
        actions.add(deleteButton);
        rightTop.add(actions);

        right.add(rightTop, BorderLayout.NORTH);

        JScrollPane logScroll = new JScrollPane(logArea);
        logScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        right.add(logScroll, BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, listScroll, right);
        split.setDividerLocation(320);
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
        String targetId = previous != null ? previous.id : null;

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

        if (!has) {
            detailName.setText("未选择版本");
            detailPath.setText(" ");
            detailState.setText(" ");
            return;
        }

        detailName.setText(version.displayName() + (version.broken ? "（配置损坏）" : ""));
        detailPath.setText(LauncherPaths.versionDir(gameDir, version.id).toString());

        StringBuilder state = new StringBuilder();
        state.append("加载器: ").append(version.loader.displayName());
        state.append("　·　类型: ").append(version.type == null ? "未知" : version.type);
        state.append("　·　客户端 jar: ").append(version.hasJar ? "有" : "缺失");
        if (version.broken) {
            state.append("　·　版本 JSON 解析失败");
        }
        detailState.setText(state.toString());
        detailState.setForeground(version.broken || !version.hasJar ? UiKit.DANGER : UiKit.TEXT);
    }

    // ==================== 操作 ====================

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
                    reload();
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
                            + dir + "\n\n该操作会删除整个版本目录（存档不受影响），且不可恢复。",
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
