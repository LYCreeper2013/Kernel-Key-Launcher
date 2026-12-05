package cn.lycreeper.ui.dialogs;

import cn.lycreeper.core.Async;
import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.core.TaskMonitor;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.ui.VersionEvents;
import cn.lycreeper.version.LoaderType;
import cn.lycreeper.version.OptiFineInstaller;
import cn.lycreeper.version.VersionManager;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * OptiFine 安装对话框。
 *
 * <p>打开时自动扫描已安装版本，按基础版本的加载器判定兼容性：
 * 原版 / Forge 可装，Fabric / Quilt / NeoForge 直接禁用并说明原因。</p>
 */
public class OptiFineDialog extends JDialog {

    private final Path gameDir;
    private final VersionManager versionManager;
    private final OptiFineInstaller installer;

    private final JComboBox<VersionManager.InstalledVersion> baseVersionCombo = new JComboBox<>();
    private final JComboBox<OptiFineInstaller.OptiFineVersion> optiFineCombo = new JComboBox<>();
    private final JLabel compatLabel = new JLabel(" ");
    private final JLabel hintLabel = new JLabel(" ");
    private final JTextField nameField = new JTextField(22);
    private final JTextArea logArea = UiKit.logArea();
    private final JProgressBar progressBar = new JProgressBar(0, 100);
    private final JLabel statusLabel = new JLabel("正在读取已安装版本...");
    private final JButton installButton = UiKit.button("开始安装", UiKit.SUCCESS, Color.WHITE);
    private final JButton cancelButton = UiKit.button("取消", UiKit.DANGER, Color.WHITE);
    private final JButton closeButton = UiKit.button("关闭", UiKit.NEUTRAL, Color.WHITE);

    private TaskMonitor.Cancellable monitor;
    private boolean busy;
    private boolean loadingOptiFine;

    public OptiFineDialog(Window owner, Path gameDir) {
        super(owner, "安装 OptiFine 高清修复", ModalityType.APPLICATION_MODAL);
        this.gameDir = gameDir;
        this.versionManager = new VersionManager(gameDir);
        this.installer = new OptiFineInstaller(gameDir);

        buildUi();
        setSize(680, 620);
        setMinimumSize(new Dimension(580, 500));
        setLocationRelativeTo(owner);

        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                if (monitor != null) {
                    monitor.cancel();
                }
            }
        });

        loadBaseVersions();
    }

    // ==================== 界面 ====================

    private void buildUi() {
        setLayout(new BorderLayout());
        setBackground(UiKit.BG);

        // ---- 顶部 ----
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(UiKit.CARD_BG);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UiKit.BORDER),
                new EmptyBorder(12, 14, 12, 14)));

        JLabel title = new JLabel("安装 OptiFine 高清修复");
        title.setFont(UiKit.TITLE_FONT);
        title.setForeground(UiKit.PRIMARY_DARK);

        JLabel subtitle = new JLabel("OptiFine 只能装在原版或 Forge 上，Fabric / Quilt / NeoForge 不兼容");
        subtitle.setFont(UiKit.TINY_FONT);
        subtitle.setForeground(UiKit.MUTED);

        JPanel headerText = new JPanel();
        headerText.setLayout(new BoxLayout(headerText, BoxLayout.Y_AXIS));
        headerText.setOpaque(false);
        headerText.add(title);
        headerText.add(Box.createVerticalStrut(3));
        headerText.add(subtitle);
        header.add(headerText, BorderLayout.WEST);
        add(header, BorderLayout.NORTH);

        // ---- 表单 ----
        JPanel content = new JPanel(new BorderLayout(0, 10));
        content.setBackground(UiKit.BG);
        content.setBorder(new EmptyBorder(12, 14, 12, 14));

        JPanel form = UiKit.card("安装选项");

        // 基础版本
        JPanel baseRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        baseRow.setBackground(UiKit.CARD_BG);
        JLabel baseLabel = new JLabel("基础版本:");
        baseLabel.setFont(UiKit.LABEL_FONT);
        baseVersionCombo.setFont(UiKit.LABEL_FONT);
        baseVersionCombo.setPreferredSize(new Dimension(330, UiKit.CONTROL_HEIGHT));
        baseVersionCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value,
                                                          int index, boolean selected,
                                                          boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                if (value instanceof VersionManager.InstalledVersion version) {
                    setText(version.id + "　(" + version.loader.displayName() + ")");
                }
                return this;
            }
        });
        baseVersionCombo.addActionListener(e -> onBaseVersionChanged());
        baseRow.add(baseLabel);
        baseRow.add(baseVersionCombo);
        form.add(baseRow);

        // OptiFine 版本
        JPanel ofRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        ofRow.setBackground(UiKit.CARD_BG);
        JLabel ofLabel = new JLabel("OptiFine:");
        ofLabel.setFont(UiKit.LABEL_FONT);
        optiFineCombo.setFont(UiKit.LABEL_FONT);
        optiFineCombo.setPreferredSize(new Dimension(330, UiKit.CONTROL_HEIGHT));
        optiFineCombo.addActionListener(e -> updateHint());
        ofRow.add(ofLabel);
        ofRow.add(optiFineCombo);
        form.add(ofRow);

        // 兼容性提示
        compatLabel.setFont(UiKit.SMALL_FONT);
        compatLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        compatLabel.setBorder(new EmptyBorder(6, 2, 2, 2));
        form.add(compatLabel);

        // 版本名（仅原版流程需要）
        JPanel nameRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        nameRow.setBackground(UiKit.CARD_BG);
        JLabel nameLabel = new JLabel("版本名称:");
        nameLabel.setFont(UiKit.LABEL_FONT);
        nameField.setFont(UiKit.LABEL_FONT);
        nameField.setPreferredSize(new Dimension(330, UiKit.CONTROL_HEIGHT));
        nameField.setToolTipText("原版流程下新版本目录名；Forge 流程会直接放进该版本的 mods/");
        nameRow.add(nameLabel);
        nameRow.add(nameField);
        form.add(nameRow);

        hintLabel.setFont(UiKit.TINY_FONT);
        hintLabel.setForeground(UiKit.MUTED);
        hintLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        hintLabel.setBorder(new EmptyBorder(4, 2, 0, 2));
        form.add(hintLabel);

        content.add(form, BorderLayout.NORTH);

        JScrollPane logScroll = new JScrollPane(logArea);
        logScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        content.add(logScroll, BorderLayout.CENTER);
        add(content, BorderLayout.CENTER);

        // ---- 底部 ----
        JPanel footer = new JPanel(new BorderLayout(10, 0));
        footer.setBackground(UiKit.CARD_BG);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, UiKit.BORDER),
                new EmptyBorder(10, 14, 10, 14)));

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

        cancelButton.setEnabled(false);
        cancelButton.addActionListener(e -> {
            if (monitor != null) {
                monitor.cancel();
                appendLog("已请求取消，等待当前步骤结束...");
            }
        });
        closeButton.addActionListener(e -> dispose());
        installButton.addActionListener(e -> startInstall());
        installButton.setEnabled(false);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(cancelButton);
        buttons.add(installButton);
        buttons.add(closeButton);

        footer.add(statusPanel, BorderLayout.CENTER);
        footer.add(buttons, BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);
    }

    // ==================== 数据加载 ====================

    private void loadBaseVersions() {
        Async.supplyThen(() -> {
            // 全部列出来：用户要能看到「当前加载器为什么不兼容」，
            // 直接过滤掉 Fabric 版本反而让人以为没装游戏
            return versionManager.list();
        }, versions -> {
            baseVersionCombo.removeAllItems();
            if (versions.isEmpty()) {
                statusLabel.setText("还没有安装任何版本，请先安装游戏");
                installButton.setEnabled(false);
                return;
            }
            for (VersionManager.InstalledVersion version : versions) {
                baseVersionCombo.addItem(version);
            }
            // 优先选中当前启动版本
            String last = LauncherConfig.get().getLastVersion();
            if (last != null && !last.isBlank()) {
                for (int i = 0; i < baseVersionCombo.getItemCount(); i++) {
                    if (baseVersionCombo.getItemAt(i).id.equals(last)) {
                        baseVersionCombo.setSelectedIndex(i);
                        break;
                    }
                }
            }
            onBaseVersionChanged();
        }, error -> statusLabel.setText("读取版本失败: " + error.getMessage()));
    }

    /** 基础版本变化：判兼容性 + 拉 OptiFine 列表 */
    private void onBaseVersionChanged() {
        VersionManager.InstalledVersion base =
                (VersionManager.InstalledVersion) baseVersionCombo.getSelectedItem();
        if (base == null) {
            return;
        }

        OptiFineInstaller.Compatibility compat = OptiFineInstaller.compatibility(base.loader);
        compatLabel.setText(compat.message());
        switch (compat.level()) {
            case OK -> compatLabel.setForeground(UiKit.SUCCESS_DARK);
            case WARN -> compatLabel.setForeground(UiKit.WARNING);
            case BLOCK -> compatLabel.setForeground(UiKit.DANGER);
        }

        boolean usable = compat.supported();
        optiFineCombo.setEnabled(usable && !busy);
        // Forge 直接进 mods，不需要新版本名
        boolean needName = usable && base.loader == LoaderType.VANILLA;
        nameField.setEnabled(needName);
        if (!needName) {
            nameField.setText("");
        }

        if (!usable) {
            optiFineCombo.removeAllItems();
            installButton.setEnabled(false);
            hintLabel.setText("该加载器无法安装 OptiFine，请换一个原版或 Forge 版本");
            return;
        }

        loadOptiFineVersions(base);
    }

    private void loadOptiFineVersions(VersionManager.InstalledVersion base) {
        if (loadingOptiFine) {
            return;
        }
        loadingOptiFine = true;
        optiFineCombo.removeAllItems();
        installButton.setEnabled(false);
        statusLabel.setText("正在获取 OptiFine " + base.baseVersion + " 的版本列表...");

        String mcVersion = base.baseVersion;
        Async.supplyThen(() -> installer.availableVersions(mcVersion, TaskMonitor.NULL),
                versions -> {
                    loadingOptiFine = false;
                    for (OptiFineInstaller.OptiFineVersion version : versions) {
                        optiFineCombo.addItem(version);
                    }
                    if (versions.isEmpty()) {
                        statusLabel.setText("OptiFine 没有支持 " + mcVersion + " 的版本");
                        return;
                    }
                    optiFineCombo.setSelectedIndex(0);
                    statusLabel.setText("找到 " + versions.size() + " 个 OptiFine 版本");
                    appendLog("Minecraft " + mcVersion + " 可用 OptiFine "
                            + versions.size() + " 个，已选中 "
                            + versions.get(0).edition());
                    updateHint();
                    installButton.setEnabled(true);
                },
                error -> {
                    loadingOptiFine = false;
                    statusLabel.setText("获取 OptiFine 版本失败: " + error.getMessage());
                    appendLog("[失败] " + error.getMessage());
                });
    }

    /** 提示本次安装的目标位置 */
    private void updateHint() {
        VersionManager.InstalledVersion base =
                (VersionManager.InstalledVersion) baseVersionCombo.getSelectedItem();
        OptiFineInstaller.OptiFineVersion of =
                (OptiFineInstaller.OptiFineVersion) optiFineCombo.getSelectedItem();
        if (base == null || of == null) {
            hintLabel.setText(" ");
            return;
        }

        if (base.loader == LoaderType.FORGE) {
            OptiFineInstaller.Compatibility withForge =
                    installer.compatibilityWithForge(base.loader, of, forgeVersionOf(base));
            if (withForge.level() != OptiFineInstaller.Compatibility.Level.OK) {
                compatLabel.setText(withForge.message());
                compatLabel.setForeground(withForge.level() == OptiFineInstaller.Compatibility.Level.WARN
                        ? UiKit.WARNING : UiKit.DANGER);
            }
            hintLabel.setText("将作为 Forge 模组放入: " + installer.modsDirOf(base.id));
        } else {
            String id = of.versionId();
            if (!nameField.getText().isBlank()) {
                id = nameField.getText().trim();
            }
            hintLabel.setText("将生成新版本: " + id + "（继承 " + base.id + "）");
        }
    }

    private String forgeVersionOf(VersionManager.InstalledVersion base) {
        // Forge 版本名形如 1.20.1-forge-47.4.28，取最后一段
        String id = base.id;
        int dash = id.lastIndexOf('-');
        return dash >= 0 ? id.substring(dash + 1) : "";
    }

    // ==================== 安装 ====================

    private void startInstall() {
        if (busy) {
            return;
        }
        VersionManager.InstalledVersion base =
                (VersionManager.InstalledVersion) baseVersionCombo.getSelectedItem();
        OptiFineInstaller.OptiFineVersion of =
                (OptiFineInstaller.OptiFineVersion) optiFineCombo.getSelectedItem();
        if (base == null || of == null) {
            warn("请先选择基础版本与 OptiFine 版本");
            return;
        }

        OptiFineInstaller.Compatibility compat = OptiFineInstaller.compatibility(base.loader);
        if (!compat.supported()) {
            warn(compat.message());
            return;
        }

        String customName = nameField.getText().trim();
        if (base.loader == LoaderType.VANILLA) {
            if (customName.isEmpty()) {
                customName = of.versionId();
                nameField.setText(customName);
            }
            if (!customName.matches("[^\\\\/:*?\"<>|]+")) {
                warn("版本名称不能包含以下字符: \\ / : * ? \" < > |");
                return;
            }
        }

        // 覆盖前确认
        if (base.loader == LoaderType.FORGE) {
            Path mod = installer.modsDirOf(base.id).resolve(of.modFileName());
            if (Files.isRegularFile(mod)) {
                int choice = JOptionPane.showConfirmDialog(this,
                        "mods 里已经有 " + of.modFileName() + "，是否覆盖？",
                        "已存在", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
                if (choice != JOptionPane.YES_OPTION) {
                    return;
                }
            }
        } else {
            String finalName = customName;
            if (versionManager.nameTaken(finalName)) {
                int choice = JOptionPane.showConfirmDialog(this,
                        "版本 " + finalName + " 已存在，是否改为校验修复？",
                        "版本已存在", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
                if (choice == JOptionPane.YES_OPTION) {
                    runRepair(finalName);
                }
                return;
            }
        }

        runInstall(base, of, customName);
    }

    private void runInstall(VersionManager.InstalledVersion base,
                            OptiFineInstaller.OptiFineVersion of, String customName) {
        setBusy(true);
        monitor = new TaskMonitor.Cancellable(
                message -> Async.onEdt(() -> appendLog(message)),
                fraction -> Async.onEdt(() -> applyProgress(fraction)));

        appendLog("========== 安装 OptiFine ==========");
        appendLog("基础版本: " + base.id + "（" + base.loader.displayName() + "）");
        appendLog("OptiFine: " + of.edition() + (of.preview() ? "（预览版）" : ""));

        String javaPath = LauncherConfig.get().getJavaPath();
        Async.run(() -> {
            try {
                OptiFineInstaller.InstallResult result = installer.install(
                        base.id, of, customName, javaPath, monitor);
                Async.onEdt(() -> finishSuccess(result));
            } catch (TaskMonitor.CancelledException e) {
                Async.onEdt(() -> {
                    appendLog("已取消安装");
                    setBusy(false);
                });
            } catch (Exception e) {
                Async.onEdt(() -> {
                    appendLog("[失败] 安装失败: " + e.getMessage());
                    setBusy(false);
                    JOptionPane.showMessageDialog(this,
                            "OptiFine 安装失败:\n" + e.getMessage() + "\n\n详细过程见下方日志。",
                            "安装失败", JOptionPane.ERROR_MESSAGE);
                });
            }
        });
    }

    private void runRepair(String versionId) {
        setBusy(true);
        appendLog("========== 校验修复: " + versionId + " ==========");
        Async.run(() -> {
            try {
                new cn.lycreeper.version.VersionInstaller(gameDir)
                        .repairRuntime(versionId, TaskMonitor.NULL);
                Async.onEdt(() -> {
                    appendLog("[成功] 修复完成: " + versionId);
                    setBusy(false);
                    VersionEvents.fireVersionsChanged();
                });
            } catch (Exception e) {
                Async.onEdt(() -> {
                    appendLog("[失败] " + e.getMessage());
                    setBusy(false);
                });
            }
        });
    }

    private void finishSuccess(OptiFineInstaller.InstallResult result) {
        setBusy(false);
        progressBar.setVisible(true);
        progressBar.setIndeterminate(false);
        progressBar.setValue(100);
        statusLabel.setText("安装完成");
        appendLog("[成功] " + result.summary());
        VersionEvents.fireVersionsChanged();

        String message = result.asMod()
                ? "OptiFine 已放进 " + result.versionId() + " 的 mods/\n\n"
                + "直接启动 " + result.versionId() + " 即可生效。"
                : "安装完成！\n\n新版本: " + result.versionId()
                + "\n\n请到「启动」页选择它启动游戏。";
        JOptionPane.showMessageDialog(this, message, "安装完成",
                JOptionPane.INFORMATION_MESSAGE);
    }

    // ==================== 辅助 ====================

    private void setBusy(boolean value) {
        busy = value;
        installButton.setEnabled(!value);
        cancelButton.setEnabled(value);
        baseVersionCombo.setEnabled(!value);
        optiFineCombo.setEnabled(!value && optiFineCombo.getItemCount() > 0);
        nameField.setEnabled(!value && baseVersionCombo.getSelectedItem() != null
                && ((VersionManager.InstalledVersion) baseVersionCombo.getSelectedItem())
                .loader == LoaderType.VANILLA);
        if (value) {
            progressBar.setVisible(true);
            progressBar.setIndeterminate(false);
            progressBar.setValue(0);
        }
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
    }

    private void warn(String message) {
        JOptionPane.showMessageDialog(this, message, "提示", JOptionPane.WARNING_MESSAGE);
    }
}