package cn.lycreeper.ui.panels;

import cn.lycreeper.core.Async;
import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.util.TerracottaInstaller;
import cn.lycreeper.util.TerracottaMetadata;
import cn.lycreeper.util.TerracottaService;
import com.google.gson.JsonObject;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Rectangle;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 「联机」页：陶瓦联机，流程照抄 HMCL。
 *
 * <p>安装：读 resources/terracotta.json，按镜像顺序下载安装包、校验 SHA-512、
 * 只解清单里的文件到 {@code Kernel/terracotta/<版本>}。</p>
 * <p>启动：{@code terracotta --hmcl <端口文件>}，读文件里的 {@code {"port": …}}。</p>
 * <p>建房 / 加入：带 {@code player} 和 {@code public_nodes} 调
 * {@code /state/scanning} 和 {@code /state/guesting}。</p>
 */
public class CoopPanel extends JPanel {

    /** 页面阶段 */
    private enum Phase {
        CHECKING, NOT_INSTALLED, INSTALLING, LAUNCHING, RUNNING, FAILED
    }

    private final LauncherConfig config = LauncherConfig.get();
    private final TerracottaService service = new TerracottaService();

    private final JLabel statusPill = new JLabel("检查中");
    private final JLabel detailLabel = new JLabel("正在检查陶瓦…");
    private final JLabel versionLabel = new JLabel(" ");
    private final JLabel roomLabel = new JLabel("—");
    private final JLabel qualityLabel = new JLabel(" ");

    private final JButton installButton = UiKit.smallButton("下载安装", UiKit.PRIMARY);
    private final JButton localInstallButton = UiKit.smallSecondaryButton("从压缩包安装");
    private final JButton linkButton = UiKit.smallSecondaryButton("发布页");
    private final JButton launchButton = UiKit.smallButton("启动陶瓦", UiKit.PRIMARY);
    private final JButton stopButton = UiKit.smallSecondaryButton("关闭");
    private final JButton webButton = UiKit.smallSecondaryButton("打开网页");
    private final JButton logButton = UiKit.smallSecondaryButton("导出日志");
    private final JButton hostButton = UiKit.smallButton("创建房间", UiKit.PRIMARY);
    private final JButton joinButton = UiKit.smallButton("加入房间", UiKit.PRIMARY);
    private final JButton leaveButton = UiKit.smallSecondaryButton("退出房间");
    private final JButton copyButton = UiKit.smallSecondaryButton("复制邀请码");

    private final JTextField playerField = new JTextField(14);
    private final JTextField inviteField = new JTextField(14);
    private final JTextArea logArea = UiKit.logArea();

    private Timer pollTimer;
    private Phase phase = Phase.CHECKING;
    private int lastIndex = -1;
    private boolean busy;

    public CoopPanel() {
        setLayout(new BorderLayout());
        setBackground(UiKit.BG);
        setBorder(new EmptyBorder(UiKit.PAGE_PADDING, UiKit.PAGE_PADDING,
                UiKit.PAGE_PADDING, UiKit.PAGE_PADDING));

        JPanel content = new ScrollablePanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(UiKit.BG);
        content.add(UiKit.pageHeader("联机",
                "陶瓦把局域网世界搬到公网：房主创建房间拿到邀请码，队友填邀请码加入"));
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createStatusCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createRoomCard());
        content.add(Box.createVerticalStrut(UiKit.GAP_MD));
        addCard(content, createLogCard());
        content.add(Box.createVerticalGlue());

        JScrollPane scroll = new JScrollPane(content);
        UiKit.styleScrollPane(scroll);
        scroll.getViewport().setBackground(UiKit.BG);
        scroll.setBorder(null);
        add(scroll, BorderLayout.CENTER);

        service.setLogSink(this::appendLog);
        bindActions();
        refreshVersion();
        SwingUtilities.invokeLater(this::checkAndMaybeLaunch);
    }

    // ==================== 界面 ====================

    private void addCard(JPanel content, JPanel card) {
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        for (Component child : card.getComponents()) {
            if (child instanceof javax.swing.JComponent jc) {
                jc.setAlignmentX(Component.LEFT_ALIGNMENT);
            }
        }
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, card.getPreferredSize().height));
        content.add(card);
    }

    private JPanel createStatusCard() {
        JPanel card = UiKit.card("联机工具");

        JPanel statusRow = rowPanel();
        statusPill.setFont(UiKit.SMALL_BOLD_FONT);
        statusPill.setForeground(UiKit.TEXT_SECONDARY);
        statusRow.add(statusPill);
        statusRow.add(detailLabel);
        card.add(statusRow);

        card.add(Box.createVerticalStrut(UiKit.GAP_SM));

        JPanel row1 = rowPanel();
        row1.add(installButton);
        row1.add(localInstallButton);
        row1.add(linkButton);
        card.add(row1);

        JPanel row2 = rowPanel();
        row2.add(launchButton);
        row2.add(stopButton);
        row2.add(webButton);
        row2.add(logButton);
        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(row2);

        versionLabel.setFont(UiKit.TINY_FONT);
        versionLabel.setForeground(UiKit.MUTED);
        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(versionLabel);
        return card;
    }

    private JPanel createRoomCard() {
        JPanel card = UiKit.card("房间");

        JPanel playerRow = rowPanel();
        playerRow.add(label("玩家名"));
        playerField.setFont(UiKit.LABEL_FONT);
        UiKit.styleTextField(playerField);
        playerField.setPreferredSize(new Dimension(150, UiKit.CONTROL_HEIGHT));
        playerField.setText(config.getCoopPlayerName());
        playerField.setToolTipText("建房 / 加入时告诉陶瓦你是谁；留空用离线登录名");
        playerField.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                config.setCoopPlayerName(playerField.getText().trim());
                save();
            }
        });
        playerRow.add(playerField);
        card.add(playerRow);

        card.add(Box.createVerticalStrut(UiKit.GAP_SM));

        JPanel hostRow = rowPanel();
        hostRow.add(hostButton);
        hostRow.add(leaveButton);
        card.add(hostRow);

        card.add(Box.createVerticalStrut(UiKit.GAP_SM));

        JPanel roomRow = rowPanel();
        roomRow.add(label("邀请码"));
        roomLabel.setFont(UiKit.monoFont(Font.BOLD, 16));
        roomLabel.setForeground(UiKit.TEXT);
        roomLabel.setPreferredSize(new Dimension(130, UiKit.CONTROL_HEIGHT));
        roomRow.add(roomLabel);
        roomRow.add(copyButton);
        card.add(roomRow);

        card.add(Box.createVerticalStrut(UiKit.GAP_SM));

        JPanel joinRow = rowPanel();
        joinRow.add(label("加入"));
        inviteField.setFont(UiKit.LABEL_FONT);
        UiKit.styleTextField(inviteField);
        inviteField.setPreferredSize(new Dimension(170, UiKit.CONTROL_HEIGHT));
        inviteField.setToolTipText("填房主给的邀请码");
        inviteField.addActionListener(e -> joinRoom());
        joinRow.add(inviteField);
        joinRow.add(joinButton);
        card.add(joinRow);

        qualityLabel.setFont(UiKit.TINY_FONT);
        qualityLabel.setForeground(UiKit.TEXT_SECONDARY);
        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(qualityLabel);

        JLabel hint = new JLabel("建房后先在游戏里「对局域网开放」，队友看到地址后直接连");
        hint.setFont(UiKit.TINY_FONT);
        hint.setForeground(UiKit.MUTED);
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(hint);
        return card;
    }

    private JPanel createLogCard() {
        JPanel card = UiKit.card("运行日志");
        logArea.setFont(UiKit.monoFont(Font.PLAIN, 12));

        JScrollPane scroll = new JScrollPane(logArea);
        UiKit.styleScrollPane(scroll);
        scroll.getViewport().setBackground(UiKit.PRIMARY_PALE);
        scroll.setPreferredSize(new Dimension(0, 200));
        scroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(scroll);

        JPanel row = rowPanel();
        JButton clear = UiKit.smallSecondaryButton("清空");
        clear.addActionListener(e -> logArea.setText(""));
        JButton copy = UiKit.smallSecondaryButton("复制");
        copy.addActionListener(e -> {
            try {
                java.awt.datatransfer.StringSelection selection =
                        new java.awt.datatransfer.StringSelection(logArea.getText());
                java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(selection, selection);
                appendLog("日志已复制到剪贴板");
            } catch (RuntimeException ex) {
                appendLog("复制失败：" + ex.getMessage());
            }
        });
        row.add(clear);
        row.add(copy);
        card.add(Box.createVerticalStrut(UiKit.GAP_XS));
        card.add(row);
        return card;
    }

    private JPanel rowPanel() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, UiKit.GAP_SM, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        return row;
    }

    private JLabel label(String text) {
        JLabel label = new JLabel(text);
        label.setFont(UiKit.LABEL_FONT);
        label.setForeground(UiKit.TEXT_SECONDARY);
        label.setPreferredSize(new Dimension(64, UiKit.CONTROL_HEIGHT));
        label.setVerticalAlignment(JLabel.CENTER);
        return label;
    }

    // ==================== 行为 ====================

    private void bindActions() {
        installButton.addActionListener(e -> downloadInstall(false));
        localInstallButton.addActionListener(e -> installFromArchive());
        linkButton.addActionListener(e -> openLinks());
        launchButton.addActionListener(e -> launchTerracotta(true));
        stopButton.addActionListener(e -> {
            stopPolling();
            service.stop();
            setPhase(Phase.NOT_INSTALLED, "已关闭", "点「启动陶瓦」可以再打开");
        });
        webButton.addActionListener(e -> openWeb());
        logButton.addActionListener(e -> exportLog());
        hostButton.addActionListener(e -> createRoom());
        joinButton.addActionListener(e -> joinRoom());
        leaveButton.addActionListener(e -> leaveRoom());
        copyButton.addActionListener(e -> {
            String code = roomLabel.getText();
            if (code != null && !code.isBlank() && !"—".equals(code)) {
                try {
                    java.awt.datatransfer.StringSelection selection =
                            new java.awt.datatransfer.StringSelection(code);
                    java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                            .setContents(selection, selection);
                    appendLog("邀请码已复制：" + code);
                } catch (RuntimeException ex) {
                    appendLog("复制失败：" + ex.getMessage());
                }
            }
        });
    }

    /** 打开页面时检查：没装就下载，装好了就直接启动（和 HMCL 一致） */
    private void checkAndMaybeLaunch() {
        setPhase(Phase.CHECKING, "检查中", "正在检查陶瓦安装状态…");
        Async.supplyThen(TerracottaMetadata::status, status -> {
            switch (status) {
                case READY -> launchTerracotta(false);
                case LEGACY_VERSION -> {
                    setPhase(Phase.NOT_INSTALLED, "需要更新",
                            "检测到旧版本，点「下载安装」换成最新版");
                    downloadInstall(true);
                }
                case NOT_EXIST -> {
                    setPhase(Phase.NOT_INSTALLED, "未安装", "正在自动下载陶瓦…");
                    downloadInstall(true);
                }
            }
        }, error -> setPhase(Phase.FAILED, "检查失败", error.getMessage()));
    }

    private void downloadInstall(boolean automatic) {
        if (busy) {
            return;
        }
        busy = true;
        setPhase(Phase.INSTALLING, "安装中", "正在下载陶瓦…");
        Async.supplyThen(() -> TerracottaInstaller.downloadAndInstall(this::appendLog),
                exe -> {
                    busy = false;
                    refreshVersion();
                    appendLog("安装完成：" + exe);
                    launchTerracotta(!automatic);
                },
                error -> {
                    busy = false;
                    setPhase(Phase.FAILED, "安装失败", error.getMessage());
                    appendLog("安装失败：" + error.getMessage());
                    if (!automatic) {
                        JOptionPane.showMessageDialog(this,
                                "安装陶瓦失败：\n" + error.getMessage(),
                                "安装失败", JOptionPane.ERROR_MESSAGE);
                    }
                });
    }

    private void installFromArchive() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择陶瓦安装包");
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "陶瓦安装包 (*.tar.gz, *.zip)", "gz", "zip"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path archive = chooser.getSelectedFile().toPath();
        if (!archive.getFileName().toString().equalsIgnoreCase(TerracottaMetadata.packageName())) {
            int choice = JOptionPane.showConfirmDialog(this,
                    "这个文件名和当前版本对不上：\n需要 " + TerracottaMetadata.packageName()
                            + "\n\n仍然尝试安装吗？",
                    "文件名不匹配", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (choice != JOptionPane.YES_OPTION) {
                return;
            }
        }
        if (busy) {
            return;
        }
        busy = true;
        setPhase(Phase.INSTALLING, "安装中", "正在从本地安装包安装…");
        Async.supplyThen(() -> {
            TerracottaInstaller.install(archive, this::appendLog);
            return TerracottaMetadata.executable();
        }, exe -> {
            busy = false;
            refreshVersion();
            appendLog("安装完成：" + exe);
            launchTerracotta(true);
        }, error -> {
            busy = false;
            setPhase(Phase.FAILED, "安装失败", error.getMessage());
            appendLog("安装失败：" + error.getMessage());
        });
    }

    private void launchTerracotta(boolean manual) {
        Path exe = TerracottaMetadata.executable();
        if (exe == null || !Files.isRegularFile(exe)) {
            setPhase(Phase.NOT_INSTALLED, "未安装", "先点「下载安装」");
            return;
        }
        setPhase(Phase.LAUNCHING, "启动中", "正在启动陶瓦…");
        Async.supplyThen(() -> service.launch(exe, 60_000), ok -> {
            if (ok) {
                setPhase(Phase.RUNNING, "运行中", "陶瓦已就绪");
                startPolling();
            } else {
                setPhase(Phase.FAILED, "启动失败", "详情看下面的日志");
                if (manual) {
                    JOptionPane.showMessageDialog(this, "陶瓦没能启动，详情看日志",
                            "启动失败", JOptionPane.ERROR_MESSAGE);
                }
            }
        }, error -> setPhase(Phase.FAILED, "启动失败", error.getMessage()));
    }

    // ==================== 状态轮询 ====================

    private void startPolling() {
        stopPolling();
        pollTimer = new Timer(700, e -> pollState());
        pollTimer.start();
        pollState();
    }

    private void stopPolling() {
        if (pollTimer != null) {
            pollTimer.stop();
            pollTimer = null;
        }
    }

    private void pollState() {
        if (!service.isRunning()) {
            stopPolling();
            return;
        }
        Async.supplyThen(service::state, this::applyState, error -> { });
    }

    private void applyState(JsonObject state) {
        if (state == null || !service.isRunning()) {
            return;
        }
        int index = state.has("index") ? state.get("index").getAsInt() : -1;
        if (index > 0 && index == lastIndex) {
            return;
        }
        lastIndex = index;
        String name = str(state, "state");

        switch (name) {
            case "waiting" -> {
                setPhase(Phase.RUNNING, "空闲", "可以创建房间或加入别人的房间");
                roomLabel.setText("—");
                qualityLabel.setText(" ");
            }
            case "host-scanning" -> {
                setPhase(Phase.RUNNING, "扫描中", "请在游戏里「对局域网开放」，陶瓦在找这个世界");
                qualityLabel.setText(" ");
            }
            case "host-starting" -> {
                setPhase(Phase.RUNNING, "创建中", "正在创建房间…");
            }
            case "host-ok" -> {
                setPhase(Phase.RUNNING, "房间已创建", "把邀请码发给队友");
                String room = str(state, "room");
                roomLabel.setText(room.isBlank() ? "—" : room);
                qualityLabel.setText(" ");
            }
            case "guest-connecting" -> {
                setPhase(Phase.RUNNING, "连接中", "正在连接房主的房间…");
            }
            case "guest-starting" -> {
                setPhase(Phase.RUNNING, "进入中", "正在进入房间…");
                qualityLabel.setText("连接质量：" + difficulty(str(state, "difficulty")));
            }
            case "guest-ok" -> {
                setPhase(Phase.RUNNING, "已联机", "在游戏里直接连下面的地址");
                String url = str(state, "url");
                qualityLabel.setText("联机地址：" + (url.isBlank() ? "—" : url));
            }
            case "exception" -> {
                setPhase(Phase.RUNNING, "出错了", exceptionText(state));
            }
            default -> {
                setPhase(Phase.RUNNING, name.isBlank() ? "未知" : name, "状态：" + name);
            }
        }
        updateButtons();
    }

    private String exceptionText(JsonObject state) {
        int type = state.has("type") ? state.get("type").getAsInt() : -1;
        return switch (type) {
            case 0 -> "连不上房主：对方网络不通";
            case 1 -> "和房主的连接被重置";
            case 2 -> "EasyTier 崩了（加入端），可以再试一次";
            case 3 -> "EasyTier 崩了（房主端），让房主重启陶瓦";
            case 4 -> "和服务器连接被重置";
            case 5 -> "房间校验失败，检查邀请码是否完整";
            default -> "出错了，详情看日志";
        };
    }

    private static String difficulty(String value) {
        return switch (value == null ? "" : value.toUpperCase(java.util.Locale.ROOT)) {
            case "EASIEST" -> "极佳";
            case "SIMPLE" -> "良好";
            case "MEDIUM" -> "一般";
            case "TOUGH" -> "较差";
            default -> "未知";
        };
    }

    // ==================== 建房 / 加入 ====================

    private void createRoom() {
        String player = playerName();
        if (player.isBlank()) {
            JOptionPane.showMessageDialog(this, "先填个玩家名", "玩家名为空",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        hostButton.setEnabled(false);
        appendLog("正在创建房间…");
        Async.supplyThen(() -> {
            List<String> nodes = TerracottaService.publicNodes();
            return service.scanning(player, nodes);
        }, ok -> {
            if (!ok) {
                appendLog("创建房间的请求被拒绝了");
                hostButton.setEnabled(true);
            }
        }, error -> {
            appendLog("创建房间出错：" + error.getMessage());
            hostButton.setEnabled(true);
        });
    }

    private void joinRoom() {
        String room = inviteField.getText().trim();
        if (room.isEmpty()) {
            JOptionPane.showMessageDialog(this, "先填邀请码", "邀请码为空",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String player = playerName();
        joinButton.setEnabled(false);
        appendLog("正在加入房间 " + room + " …");
        Async.supplyThen(() -> {
            List<String> nodes = TerracottaService.publicNodes();
            return service.guesting(room, player, nodes);
        }, ok -> {
            if (!ok) {
                appendLog("加入失败，检查邀请码是否正确");
                joinButton.setEnabled(true);
            }
        }, error -> {
            appendLog("加入出错：" + error.getMessage());
            joinButton.setEnabled(true);
        });
    }

    private void leaveRoom() {
        if (!service.isRunning()) {
            return;
        }
        appendLog("退出房间");
        Async.run(service::setWaiting);
    }

    private String playerName() {
        String typed = playerField.getText().trim();
        if (!typed.isEmpty()) {
            return typed;
        }
        return config.getOfflineUsername();
    }

    // ==================== 其它 ====================

    private void exportLog() {
        if (!service.isRunning()) {
            appendLog("陶瓦没在运行，没有可导出的日志");
            return;
        }
        Async.supplyThen(service::fetchLog, body -> {
            if (body == null || body.isBlank()) {
                appendLog("陶瓦没返回日志");
                return;
            }
            try {
                Path file = cn.lycreeper.util.KernelAssets.dir().resolve(
                        "terracotta-log-" + System.currentTimeMillis() + ".txt");
                Files.writeString(file, body);
                appendLog("日志已保存：" + file);
                JOptionPane.showMessageDialog(this, "日志已保存到：\n" + file,
                        "导出日志", JOptionPane.INFORMATION_MESSAGE);
            } catch (Exception e) {
                appendLog("保存日志失败：" + e.getMessage());
            }
        }, error -> appendLog("获取日志失败：" + error.getMessage()));
    }

    private void openWeb() {
        String url = service.webUrl();
        if (url.isBlank()) {
            return;
        }
        try {
            Desktop.getDesktop().browse(URI.create(url));
        } catch (Exception e) {
            appendLog("打开浏览器失败：" + e.getMessage());
        }
    }

    private void openLinks() {
        for (TerracottaMetadata.Link link : TerracottaMetadata.links()) {
            if (link.url() == null || link.url().isBlank()) {
                continue;
            }
            try {
                Desktop.getDesktop().browse(URI.create(link.url()));
                return;
            } catch (Exception ignored) {
                // 试下一个
            }
        }
        appendLog("没有可打开的发布页链接");
    }

    private void refreshVersion() {
        String version = TerracottaMetadata.version();
        if (version.isBlank()) {
            versionLabel.setText("安装信息缺失：resources/terracotta.json");
            return;
        }
        boolean supported = TerracottaMetadata.supported();
        versionLabel.setText("陶瓦 " + version + " · " + TerracottaMetadata.classifier()
                + (supported ? "" : "（这个平台没有安装包）"));
        versionLabel.setToolTipText(TerracottaMetadata.packageName());
    }

    private void setPhase(Phase phase, String pill, String detail) {
        this.phase = phase;
        statusPill.setText(pill);
        statusPill.setForeground(switch (phase) {
            case RUNNING -> UiKit.SUCCESS_DARK;
            case FAILED -> UiKit.DANGER;
            case CHECKING, INSTALLING, LAUNCHING -> UiKit.TEXT_SECONDARY;
            case NOT_INSTALLED -> UiKit.TEXT_SECONDARY;
        });
        detailLabel.setText(detail);
        updateButtons();
    }

    private void updateButtons() {
        boolean installed = TerracottaMetadata.status() == TerracottaMetadata.Status.READY;
        boolean running = service.isRunning();
        boolean working = phase == Phase.CHECKING || phase == Phase.INSTALLING
                || phase == Phase.LAUNCHING || busy;

        installButton.setEnabled(!working && !running);
        localInstallButton.setEnabled(!working && !running);
        launchButton.setEnabled(!working && installed && !running);
        stopButton.setEnabled(running);
        webButton.setEnabled(running);
        logButton.setEnabled(running);
        hostButton.setEnabled(running);
        joinButton.setEnabled(running);
        leaveButton.setEnabled(running);
        copyButton.setEnabled(!"—".equals(roomLabel.getText()));
    }

    private void appendLog(String message) {
        SwingUtilities.invokeLater(() -> {
            String line = "[" + new java.text.SimpleDateFormat("HH:mm:ss")
                    .format(new java.util.Date()) + "] " + message + "\n";
            logArea.append(line);
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
    }

    private void save() {
        try {
            config.save();
        } catch (RuntimeException e) {
            appendLog("保存配置失败：" + e.getMessage());
        }
    }

    private static String str(JsonObject json, String key) {
        if (json == null || !json.has(key) || json.get(key).isJsonNull()) {
            return "";
        }
        try {
            return json.get(key).getAsString();
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** 内容随滚动视口宽度伸展 */
    private static final class ScrollablePanel extends JPanel implements javax.swing.Scrollable {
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