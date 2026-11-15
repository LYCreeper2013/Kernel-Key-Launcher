package cn.lycreeper.ui.dialogs;

import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.ui.UiKit;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.KeyEvent;

/**
 * 快速联机设置。
 *
 * <p>对应启动引擎里的 {@code serverAddress}：1.20+ 用
 * {@code --quickPlayMultiplayer}，旧版本自动走 {@code --server/--port}，
 * 所以地址与端口分开保存，避免旧版本把 {@code host:port} 当成主机名。</p>
 */
public class QuickPlayDialog extends JDialog {

    private final LauncherConfig config = LauncherConfig.get();
    private final Runnable onSaved;

    private final JCheckBox enableBox = new JCheckBox("启动游戏后自动加入服务器");
    private final JTextField serverField = new JTextField(24);
    private final JSpinner portSpinner;
    private final JLabel statusLabel = new JLabel();

    public QuickPlayDialog(Window owner, Runnable onSaved) {
        super(owner, "快速联机", ModalityType.APPLICATION_MODAL);
        this.onSaved = onSaved;
        this.portSpinner = new JSpinner(new SpinnerNumberModel(config.getQuickPlayPort(), 1, 65535, 1));

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(600, 400);
        setResizable(false);
        setLocationRelativeTo(owner);
        setContentPane(buildContent());

        loadFromConfig();
        installEscapeToClose();
    }

    private JPanel buildContent() {
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(UiKit.BG);
        root.setBorder(new EmptyBorder(16, 18, 14, 18));

        JPanel header = UiKit.pageHeader("快速联机", "启动游戏后直接进入指定服务器（1.20+ 与旧版本会自动选择对应参数）", UiKit.PRIMARY_DARK);
        root.add(header, BorderLayout.NORTH);

        JPanel card = UiKit.card("服务器");
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));

        enableBox.setFont(UiKit.BOLD_FONT);
        enableBox.setForeground(UiKit.TEXT);
        enableBox.setOpaque(false);
        enableBox.setFocusPainted(false);
        enableBox.setAlignmentX(Component.LEFT_ALIGNMENT);
        enableBox.addActionListener(e -> syncEnabledState());
        card.add(enableBox);
        card.add(Box.createVerticalStrut(10));

        JPanel serverRow = new JPanel(new BorderLayout(8, 0));
        serverRow.setOpaque(false);
        serverRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel serverLabel = new JLabel("服务器地址:");
        serverLabel.setFont(UiKit.LABEL_FONT);
        serverLabel.setPreferredSize(new Dimension(80, 28));
        serverField.setFont(UiKit.LABEL_FONT);
        serverField.setToolTipText("例如 example.com，或直接粘贴 example.com:25565");
        serverRow.add(serverLabel, BorderLayout.WEST);
        serverRow.add(serverField, BorderLayout.CENTER);
        card.add(serverRow);
        card.add(Box.createVerticalStrut(8));

        JPanel portRow = new JPanel(new BorderLayout(8, 0));
        portRow.setOpaque(false);
        portRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel portLabel = new JLabel("端口:");
        portLabel.setFont(UiKit.LABEL_FONT);
        portLabel.setPreferredSize(new Dimension(80, 28));
        portSpinner.setFont(UiKit.LABEL_FONT);
        ((JSpinner.DefaultEditor) portSpinner.getEditor()).getTextField().setFont(UiKit.LABEL_FONT);
        portRow.add(portLabel, BorderLayout.WEST);
        portRow.add(portSpinner, BorderLayout.CENTER);
        card.add(portRow);
        card.add(Box.createVerticalStrut(10));

        JLabel hint = new JLabel("提示：填写主机名即可；若粘贴了 host:port，保存时会自动拆分。");
        hint.setFont(UiKit.TINY_FONT);
        hint.setForeground(UiKit.MUTED);
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(hint);

        root.add(card, BorderLayout.CENTER);

        statusLabel.setFont(UiKit.LABEL_FONT);
        statusLabel.setForeground(UiKit.PRIMARY_DARK);

        JButton clearButton = UiKit.button("关闭快速联机", UiKit.NEUTRAL, Color.WHITE);
        clearButton.addActionListener(e -> {
            enableBox.setSelected(false);
            syncEnabledState();
        });

        JButton saveButton = UiKit.button("保存", UiKit.PRIMARY, Color.WHITE);
        saveButton.addActionListener(e -> save());
        getRootPane().setDefaultButton(saveButton);

        JButton closeButton = UiKit.button("取消", UiKit.DARK, Color.WHITE);
        closeButton.addActionListener(e -> dispose());

        JPanel footer = new JPanel(new BorderLayout(0, 0));
        footer.setOpaque(false);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);
        right.add(saveButton);
        right.add(closeButton);
        footer.add(clearButton, BorderLayout.WEST);
        footer.add(right, BorderLayout.EAST);

        JPanel south = new JPanel(new BorderLayout(0, 8));
        south.setOpaque(false);
        south.add(statusLabel, BorderLayout.NORTH);
        south.add(footer, BorderLayout.SOUTH);
        root.add(south, BorderLayout.SOUTH);

        return root;
    }

    private void loadFromConfig() {
        enableBox.setSelected(config.isQuickPlayEnabled());
        serverField.setText(config.getQuickPlayServer());
        portSpinner.setValue(config.getQuickPlayPort());
        syncEnabledState();
        updateStatus();
    }

    private void syncEnabledState() {
        boolean enabled = enableBox.isSelected();
        serverField.setEnabled(enabled);
        portSpinner.setEnabled(enabled);
    }

    private void updateStatus() {
        String address = config.quickPlayAddress();
        statusLabel.setText(address.isEmpty() ? "当前：未启用快速联机" : "当前：启动后进入 " + address);
    }

    private void save() {
        if (enableBox.isSelected()) {
            String server = serverField.getText().trim();
            if (server.isEmpty()) {
                JOptionPane.showMessageDialog(this, "请填写服务器地址", "无法保存", JOptionPane.WARNING_MESSAGE);
                serverField.requestFocusInWindow();
                return;
            }
            if (server.chars().anyMatch(Character::isWhitespace)) {
                JOptionPane.showMessageDialog(this, "服务器地址不能包含空格", "无法保存", JOptionPane.WARNING_MESSAGE);
                return;
            }
            HostPort split = splitHostPort(server);
            int port = split.port != null ? split.port : ((Number) portSpinner.getValue()).intValue();
            if (port < 1 || port > 65535) {
                JOptionPane.showMessageDialog(this, "端口必须在 1 ~ 65535 之间", "无法保存", JOptionPane.WARNING_MESSAGE);
                return;
            }
            config.setQuickPlayServer(split.host);
            config.setQuickPlayPort(port);
            config.setQuickPlayEnabled(true);
        } else {
            config.setQuickPlayEnabled(false);
        }

        try {
            config.save();
        } catch (RuntimeException e) {
            JOptionPane.showMessageDialog(this, "保存配置失败：\n" + e.getMessage(),
                    "保存失败", JOptionPane.ERROR_MESSAGE);
            return;
        }
        updateStatus();
        if (onSaved != null) {
            onSaved.run();
        }
        dispose();
    }

    /** 把 {@code host:port} 或 {@code [ipv6]:port} 拆成主机名 + 端口。 */
    private static HostPort splitHostPort(String raw) {
        int firstColon = raw.indexOf(':');
        int lastColon = raw.lastIndexOf(':');
        boolean singleColon = firstColon > 0 && firstColon == lastColon;
        boolean bracketed = raw.startsWith("[") && raw.indexOf("]:") > 0;
        if (!singleColon && !bracketed) {
            return new HostPort(raw, null);
        }
        String suffix = raw.substring(lastColon + 1);
        if (!suffix.matches("\\d{1,5}")) {
            return new HostPort(raw, null);
        }
        String host = raw.substring(0, lastColon);
        if (host.isBlank()) {
            return new HostPort(raw, null);
        }
        int port = Integer.parseInt(suffix);
        return new HostPort(host, port);
    }

    private void installEscapeToClose() {
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    private record HostPort(String host, Integer port) {
    }
}
