package cn.lycreeper.ui.dialogs;

import cn.lycreeper.core.Async;
import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.core.TaskMonitor;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.ui.VersionEvents;
import cn.lycreeper.version.LoaderInstaller;
import cn.lycreeper.version.LoaderType;
import cn.lycreeper.version.VersionInstaller;
import cn.lycreeper.version.VersionManager;
import cn.lycreeper.version.VersionManifest;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.nio.file.Path;

/**
 * 安装游戏对话框：选择一个版本（原版或加装 Fabric/Quilt/Forge/NeoForge）并安装。
 *
 * <p>这是「下载」页点选版本之后真正干活的窗口：原版走
 * {@link VersionInstaller}，加载器版本走 {@link LoaderInstaller}（Fabric/Quilt
 * 写官方 profile、Forge/NeoForge 跑官方 installer），安装过程全在后台执行，
 * 支持取消，完成后通过 {@link VersionEvents} 通知启动页刷新列表。</p>
 *
 * <p>如果目标版本名已经存在，会提示改为"校验并修复"已有版本，而不是覆盖安装。</p>
 */
public class InstallGameDialog extends JDialog {

    private final Path gameDir;
    private final VersionManifest.ManifestVersion manifestVersion;
    private final VersionManager versionManager;
    private final LoaderInstaller loaderInstaller;
    private final VersionInstaller versionInstaller;

    private final JComboBox<LoaderType> loaderCombo = new JComboBox<>(LoaderType.values());
    private final JLabel loaderVersionLabel = new JLabel("加载器版本:");
    private final JComboBox<LoaderInstaller.LoaderVersion> loaderVersionCombo = new JComboBox<>();
    private final JTextField nameField = new JTextField(22);
    private final JTextArea logArea = UiKit.logArea();
    private final JProgressBar progressBar = new JProgressBar(0, 100);
    private final JLabel statusLabel = new JLabel("选择加载器后点击「开始安装」");
    private final JButton installButton = UiKit.button("开始安装", UiKit.SUCCESS, Color.WHITE);
    private final JButton cancelButton = UiKit.button("取消安装", UiKit.DANGER, Color.WHITE);
    private final JButton closeButton = UiKit.button("关闭", UiKit.NEUTRAL, Color.WHITE);

    private TaskMonitor.Cancellable monitor;
    private boolean busy;
    /** 版本名还没被用户手动改过时，跟随加载器/版本自动生成。 */
    private boolean autoName = true;
    private boolean updatingName;

    public InstallGameDialog(Window owner, Path gameDir, VersionManifest.ManifestVersion manifestVersion) {
        super(owner, "安装 Minecraft " + manifestVersion.id(), ModalityType.APPLICATION_MODAL);
        this.gameDir = gameDir;
        this.manifestVersion = manifestVersion;
        this.versionManager = new VersionManager(gameDir);
        this.loaderInstaller = new LoaderInstaller(gameDir);
        this.versionInstaller = new VersionInstaller(gameDir);

        buildUi();
        setSize(660, 580);
        setMinimumSize(new Dimension(560, 460));
        setLocationRelativeTo(owner);

        loaderCombo.setSelectedItem(LoaderType.VANILLA);
        onLoaderChanged();

        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                if (monitor != null) {
                    monitor.cancel();
                }
            }
        });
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

        JLabel title = new JLabel("安装 Minecraft " + manifestVersion.id());
        title.setFont(UiKit.TITLE_FONT);
        title.setForeground(UiKit.PRIMARY_DARK);

        String typeText = manifestVersion.isRelease() ? "正式版"
                : (manifestVersion.isSnapshot() ? "预览版" : "旧版本");
        String date = manifestVersion.releaseTime() == null ? ""
                : manifestVersion.releaseTime().substring(0, Math.min(10, manifestVersion.releaseTime().length()));
        JLabel subtitle = new JLabel(typeText + (date.isEmpty() ? "" : " · 发布于 " + date));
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

        JPanel loaderRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        loaderRow.setBackground(UiKit.CARD_BG);
        JLabel loaderLabel = new JLabel("加载器:");
        loaderLabel.setFont(UiKit.LABEL_FONT);
        loaderCombo.setFont(UiKit.LABEL_FONT);
        loaderCombo.setPreferredSize(new Dimension(190, UiKit.CONTROL_HEIGHT));
        loaderCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value,
                                                          int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof LoaderType type) {
                    setText(type.displayName());
                }
                return this;
            }
        });
        loaderCombo.addActionListener(e -> onLoaderChanged());
        loaderRow.add(loaderLabel);
        loaderRow.add(loaderCombo);
        form.add(loaderRow);

        JPanel loaderVersionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        loaderVersionRow.setBackground(UiKit.CARD_BG);
        loaderVersionLabel.setFont(UiKit.LABEL_FONT);
        loaderVersionCombo.setFont(UiKit.LABEL_FONT);
        loaderVersionCombo.setPreferredSize(new Dimension(250, UiKit.CONTROL_HEIGHT));
        loaderVersionCombo.addActionListener(e -> updateDefaultName());
        loaderVersionRow.add(loaderVersionLabel);
        loaderVersionRow.add(loaderVersionCombo);
        form.add(loaderVersionRow);

        JPanel nameRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        nameRow.setBackground(UiKit.CARD_BG);
        JLabel nameLabel = new JLabel("版本名称:");
        nameLabel.setFont(UiKit.LABEL_FONT);
        nameField.setFont(UiKit.LABEL_FONT);
        nameField.setPreferredSize(new Dimension(250, UiKit.CONTROL_HEIGHT));
        nameField.setToolTipText("在「启动」页显示的名称，同时是版本目录名；不能包含 \\ / : * ? \" < > |");
        nameField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                markNameEdited();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                markNameEdited();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                markNameEdited();
            }
        });
        nameRow.add(nameLabel);
        nameRow.add(nameField);
        form.add(nameRow);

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

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(cancelButton);
        buttons.add(installButton);
        buttons.add(closeButton);

        footer.add(statusPanel, BorderLayout.CENTER);
        footer.add(buttons, BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);
    }

    // ==================== 交互 ====================

    private LoaderType selectedLoader() {
        Object selected = loaderCombo.getSelectedItem();
        return selected instanceof LoaderType type ? type : LoaderType.VANILLA;
    }

    private void markNameEdited() {
        if (!updatingName) {
            autoName = false;
        }
    }

    private void setNameSilently(String name) {
        updatingName = true;
        nameField.setText(name);
        updatingName = false;
    }

    private void onLoaderChanged() {
        if (busy) {
            return;
        }
        LoaderType type = selectedLoader();
        boolean vanilla = type == LoaderType.VANILLA;

        loaderVersionLabel.setVisible(!vanilla);
        loaderVersionCombo.setVisible(!vanilla);
        nameField.setEnabled(!vanilla);

        if (vanilla) {
            autoName = true;
            setNameSilently(manifestVersion.id());
            loaderVersionCombo.removeAllItems();
            installButton.setEnabled(true);
            appendLog("已选择原版：将下载官方客户端 jar、依赖库与全部资源");
        } else {
            autoName = true;
            loadLoaderVersions(type);
        }
    }

    private void loadLoaderVersions(LoaderType type) {
        loaderVersionCombo.removeAllItems();
        loaderVersionCombo.setEnabled(false);
        installButton.setEnabled(false);
        appendLog("正在获取 " + type.displayName() + " 的可用版本...");

        Async.supplyThen(() -> loaderInstaller.availableVersions(type, manifestVersion.id(), TaskMonitor.NULL),
                versions -> {
                    if (versions.isEmpty()) {
                        appendLog("[警告] " + type.displayName() + " 暂无支持 Minecraft "
                                + manifestVersion.id() + " 的版本，请换一个加载器或游戏版本");
                        installButton.setEnabled(false);
                        return;
                    }
                    for (LoaderInstaller.LoaderVersion version : versions) {
                        loaderVersionCombo.addItem(version);
                    }
                    LoaderInstaller.LoaderVersion preferred = versions.get(0);
                    for (LoaderInstaller.LoaderVersion version : versions) {
                        if (version.recommended()) {
                            preferred = version;
                            break;
                        }
                    }
                    loaderVersionCombo.setSelectedItem(preferred);
                    loaderVersionCombo.setEnabled(true);
                    installButton.setEnabled(true);
                    updateDefaultName();
                    appendLog("找到 " + versions.size() + " 个 " + type.displayName() + " 版本，已自动选中推荐版本");
                },
                error -> {
                    appendLog("获取 " + type.displayName() + " 版本列表失败: " + error.getMessage());
                    installButton.setEnabled(false);
                });
    }

    private void updateDefaultName() {
        LoaderType type = selectedLoader();
        if (type == LoaderType.VANILLA) {
            setNameSilently(manifestVersion.id());
            return;
        }
        Object selected = loaderVersionCombo.getSelectedItem();
        if (selected instanceof LoaderInstaller.LoaderVersion loaderVersion && autoName) {
            setNameSilently(LoaderInstaller.defaultVersionId(type, manifestVersion.id(), loaderVersion.version()));
        }
    }

    // ==================== 安装 ====================

    private void startInstall() {
        if (busy) {
            return;
        }
        LoaderType type = selectedLoader();
        Object selected = loaderVersionCombo.getSelectedItem();
        LoaderInstaller.LoaderVersion loaderVersion =
                selected instanceof LoaderInstaller.LoaderVersion lv ? lv : null;
        String name = nameField.getText().trim();

        if (type != LoaderType.VANILLA && loaderVersion == null) {
            warn("请先选择加载器版本（如果列表为空说明该加载器不支持这个游戏版本）");
            return;
        }
        if (name.isEmpty()) {
            warn("请输入版本名称");
            return;
        }
        if (!name.matches("[^\\\\/:*?\"<>|]+")) {
            warn("版本名称不能包含以下字符: \\ / : * ? \" < > |");
            return;
        }

        if (versionManager.nameTaken(name)) {
            int result = JOptionPane.showConfirmDialog(this,
                    "版本 " + name + " 已存在。\n\n是否改为「校验并修复」这个已安装的版本？",
                    "版本已存在", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
            if (result == JOptionPane.YES_OPTION) {
                runRepair(name);
            }
            return;
        }

        runInstall(type, name, loaderVersion);
    }

    private void runInstall(LoaderType type, String name, LoaderInstaller.LoaderVersion loaderVersion) {
        setBusy(true);
        monitor = newMonitor();
        appendLog("========== 开始安装 ==========");
        appendLog("目标版本: " + name);
        appendLog("Minecraft: " + manifestVersion.id());
        appendLog("加载器: " + type.displayName()
                + (loaderVersion == null ? "" : " " + loaderVersion.version()));

        String javaPath = LauncherConfig.get().getJavaPath();
        Async.run(() -> {
            try {
                if (type == LoaderType.VANILLA) {
                    versionInstaller.ensureVanilla(manifestVersion.id(), monitor);
                } else {
                    LoaderInstaller.InstallResult result = loaderInstaller.install(
                            type, manifestVersion.id(), loaderVersion.version(), name, javaPath, monitor);
                    if (result.alreadyInstalled()) {
                        appendLog("该版本已存在，已完成完整性校验");
                    }
                }
                Async.onEdt(() -> finishSuccess(name));
            } catch (TaskMonitor.CancelledException e) {
                Async.onEdt(() -> {
                    appendLog("已取消安装（未完成的文件会保留，可再次安装继续）");
                    setBusy(false);
                });
            } catch (Exception e) {
                Async.onEdt(() -> finishFailure(e));
            }
        });
    }

    private void runRepair(String name) {
        setBusy(true);
        monitor = newMonitor();
        appendLog("========== 校验并修复: " + name + " ==========");

        Async.run(() -> {
            try {
                var installed = versionManager.find(name);
                boolean vanilla = installed.isEmpty() || installed.get().loader == LoaderType.VANILLA;
                if (vanilla) {
                    versionInstaller.repairVanilla(name, monitor);
                } else {
                    versionInstaller.repairRuntime(name, monitor);
                }
                Async.onEdt(() -> {
                    appendLog("[成功] 修复完成: " + name);
                    setBusy(false);
                    VersionEvents.fireVersionsChanged();
                });
            } catch (TaskMonitor.CancelledException e) {
                Async.onEdt(() -> {
                    appendLog("已取消修复");
                    setBusy(false);
                });
            } catch (Exception e) {
                Async.onEdt(() -> finishFailure(e));
            }
        });
    }

    private TaskMonitor.Cancellable newMonitor() {
        return new TaskMonitor.Cancellable(
                message -> Async.onEdt(() -> appendLog(message)),
                fraction -> Async.onEdt(() -> applyProgress(fraction)));
    }

    private void finishSuccess(String versionName) {
        setBusy(false);
        progressBar.setVisible(true);
        progressBar.setIndeterminate(false);
        progressBar.setValue(100);
        appendLog("[成功] 安装完成: " + versionName);
        appendLog("请到「启动」页选择该版本启动游戏");
        VersionEvents.fireVersionsChanged();
        JOptionPane.showMessageDialog(this,
                "安装完成！\n\n版本: " + versionName + "\n\n请到「启动」页选择该版本启动游戏。",
                "安装完成", JOptionPane.INFORMATION_MESSAGE);
    }

    private void finishFailure(Throwable error) {
        setBusy(false);
        appendLog("[失败] 安装失败: " + error.getMessage());
        JOptionPane.showMessageDialog(this,
                "安装失败:\n" + error.getMessage() + "\n\n详细过程见下方日志。",
                "安装失败", JOptionPane.ERROR_MESSAGE);
    }

    private void warn(String message) {
        JOptionPane.showMessageDialog(this, message, "提示", JOptionPane.WARNING_MESSAGE);
    }

    // ==================== 辅助 ====================

    private void setBusy(boolean value) {
        this.busy = value;
        installButton.setEnabled(!value && (selectedLoader() == LoaderType.VANILLA
                || loaderVersionCombo.getSelectedItem() != null));
        cancelButton.setEnabled(value);
        loaderCombo.setEnabled(!value);
        loaderVersionCombo.setEnabled(!value && loaderVersionCombo.getItemCount() > 0);
        nameField.setEnabled(!value && selectedLoader() != LoaderType.VANILLA);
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
        statusLabel.setText(message);
    }
}
