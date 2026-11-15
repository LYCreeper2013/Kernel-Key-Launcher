package cn.lycreeper.ui.dialogs;

import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.core.TaskMonitor;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.util.JavaDownloadService;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.function.BiConsumer;

/**
 * 「自动下载 Java」对话框（对齐 HMCL 的 Java 管理能力）。
 *
 * <p>选择大版本后，从 Eclipse Adoptium 下载 Temurin JRE 并安装到
 * {@code <启动器数据目录>/java}。安装完成后通过回调把路径交还给启动面板，
 * 自动加入 Java 下拉框并设为当前选择。</p>
 */
public class JavaDownloadDialog extends JDialog {

    private record JavaOption(int major, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private static final JavaOption[] OPTIONS = {
            new JavaOption(8, "Java 8 · Minecraft 1.7.10 ~ 1.16.5"),
            new JavaOption(17, "Java 17 · Minecraft 1.17 ~ 1.20.4"),
            new JavaOption(21, "Java 21 · Minecraft 1.20.5 ~ 1.21.x"),
            new JavaOption(25, "Java 25 · Minecraft 1.21.9+ / 26.x")
    };

    private final JComboBox<JavaOption> versionCombo = new JComboBox<>(OPTIONS);
    private final JProgressBar progressBar = new JProgressBar(0, 100);
    private final JLabel statusLabel = new JLabel("准备就绪");
    private final JTextArea logArea = UiKit.logArea();
    private final JButton startButton = UiKit.button("开始下载", UiKit.PRIMARY, Color.WHITE);
    private final JButton cancelButton = UiKit.button("关闭", UiKit.NEUTRAL, Color.WHITE);

    private final BiConsumer<String, Integer> onInstalled;

    private volatile TaskMonitor.Cancellable monitor;
    private volatile boolean running;

    /**
     * @param owner         父窗口
     * @param requiredMajor 版本要求的 Java 大版本（用于预选；&lt;=0 表示不指定）
     * @param onInstalled   安装成功回调：(java 可执行文件路径, 大版本号)
     */
    public JavaDownloadDialog(Window owner, int requiredMajor, BiConsumer<String, Integer> onInstalled) {
        super(owner, "自动下载 Java", ModalityType.APPLICATION_MODAL);
        this.onInstalled = onInstalled;

        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setSize(640, 470);
        setLocationRelativeTo(owner);
        setContentPane(buildContent());
        selectRequiredVersion(requiredMajor);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (running) {
                    cancelDownload();
                } else {
                    dispose();
                }
            }
        });
    }

    private JPanel buildContent() {
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(UiKit.BG);
        root.setBorder(new EmptyBorder(16, 18, 14, 18));

        JPanel header = UiKit.pageHeader("自动下载 Java 运行时", "<html>下载源：Eclipse Adoptium（Temurin JRE，免费开源）<br>"
                + "安装位置：" + LauncherPaths.javaDir() + "</html>", UiKit.PRIMARY_DARK);
        root.add(header, BorderLayout.NORTH);

        JPanel center = new JPanel();
        center.setOpaque(false);
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));

        JPanel selectRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        selectRow.setOpaque(false);
        selectRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel selectLabel = new JLabel("选择版本:");
        selectLabel.setFont(UiKit.BOLD_FONT);
        versionCombo.setFont(UiKit.LABEL_FONT);
        versionCombo.setPreferredSize(new Dimension(380, UiKit.CONTROL_HEIGHT));
        selectRow.add(selectLabel);
        selectRow.add(versionCombo);
        center.add(selectRow);
        center.add(Box.createVerticalStrut(12));

        progressBar.setStringPainted(true);
        progressBar.setAlignmentX(Component.LEFT_ALIGNMENT);
        progressBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 22));
        center.add(progressBar);
        center.add(Box.createVerticalStrut(6));

        statusLabel.setFont(UiKit.LABEL_FONT);
        statusLabel.setForeground(UiKit.MUTED);
        statusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        center.add(statusLabel);
        center.add(Box.createVerticalStrut(8));

        logArea.setRows(8);
        JScrollPane scroll = new JScrollPane(logArea);
        scroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        scroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        center.add(scroll);

        root.add(center, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        startButton.addActionListener(e -> startDownload());
        cancelButton.addActionListener(e -> {
            if (running) {
                cancelDownload();
            } else {
                dispose();
            }
        });
        buttons.add(cancelButton);
        buttons.add(startButton);
        root.add(buttons, BorderLayout.SOUTH);
        return root;
    }

    private void selectRequiredVersion(int requiredMajor) {
        if (requiredMajor <= 0) {
            versionCombo.setSelectedIndex(OPTIONS.length - 1);
            return;
        }
        JavaOption exact = null;
        JavaOption next = null;
        for (JavaOption option : OPTIONS) {
            if (option.major == requiredMajor) {
                exact = option;
                break;
            }
            if (option.major > requiredMajor && (next == null || option.major < next.major)) {
                next = option;
            }
        }
        if (exact != null) {
            versionCombo.setSelectedItem(exact);
        } else if (next != null) {
            versionCombo.setSelectedItem(next);
        } else {
            versionCombo.setSelectedIndex(OPTIONS.length - 1);
        }
    }

    private void startDownload() {
        if (running) {
            return;
        }
        JavaOption option = (JavaOption) versionCombo.getSelectedItem();
        if (option == null) {
            return;
        }

        running = true;
        startButton.setEnabled(false);
        versionCombo.setEnabled(false);
        cancelButton.setText("取消");
        cancelButton.setEnabled(true);
        progressBar.setIndeterminate(true);
        progressBar.setValue(0);
        progressBar.setString("查询中...");
        logArea.setText("");

        TaskMonitor.Cancellable current = new TaskMonitor.Cancellable(
                message -> SwingUtilities.invokeLater(() -> {
                    statusLabel.setText(message);
                    UiKit.appendLog(logArea, message);
                }),
                fraction -> SwingUtilities.invokeLater(() -> {
                    if (fraction < 0) {
                        progressBar.setIndeterminate(true);
                    } else {
                        progressBar.setIndeterminate(false);
                        int percent = (int) Math.round(Math.max(0, Math.min(1, fraction)) * 100);
                        progressBar.setValue(percent);
                        progressBar.setString(percent + "%");
                    }
                }));
        monitor = current;

        new Thread(() -> {
            try {
                current.log("正在查询 Java " + option.major + " 的最新 JRE ...");
                JavaDownloadService.Release release = JavaDownloadService.resolve(option.major);
                current.log("下载地址: " + release.url());
                String path = JavaDownloadService.install(release, current);
                SwingUtilities.invokeLater(() -> {
                    running = false;
                    progressBar.setIndeterminate(false);
                    progressBar.setValue(100);
                    progressBar.setString("100%");
                    statusLabel.setText("安装完成");
                    UiKit.appendLog(logArea, "完成: " + path);
                    if (onInstalled != null) {
                        onInstalled.accept(path, option.major);
                    }
                    JOptionPane.showMessageDialog(this,
                            "Java " + option.major + " 安装完成：\n" + path
                                    + "\n\n已自动设为当前 Java，可以直接启动游戏。",
                            "安装完成", JOptionPane.INFORMATION_MESSAGE);
                    dispose();
                });
            } catch (TaskMonitor.CancelledException cancelled) {
                SwingUtilities.invokeLater(() -> {
                    current.log("已取消下载");
                    resetControls();
                });
            } catch (Exception error) {
                SwingUtilities.invokeLater(() -> {
                    current.log("[失败] 下载失败: " + error.getMessage());
                    statusLabel.setText("下载失败，请稍后重试");
                    resetControls();
                });
            }
        }, "kkmcl-java-download").start();
    }

    private void cancelDownload() {
        TaskMonitor.Cancellable current = monitor;
        if (current != null) {
            current.cancel();
        }
        statusLabel.setText("正在取消...");
        cancelButton.setEnabled(false);
    }

    private void resetControls() {
        running = false;
        startButton.setEnabled(true);
        versionCombo.setEnabled(true);
        cancelButton.setText("关闭");
        cancelButton.setEnabled(true);
        progressBar.setIndeterminate(false);
        progressBar.setValue(0);
        progressBar.setString("");
    }
}
