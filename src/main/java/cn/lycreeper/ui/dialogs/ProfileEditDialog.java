package cn.lycreeper.ui.dialogs;

import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.util.LaunchProfile;
import cn.lycreeper.util.LaunchProfileManager;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * 新建或编辑一个启动配置文件。
 *
 * <p>配置包含版本、Java 路径、内存、JVM/游戏参数、窗口大小、快速联机
 * 与行为设置。编辑时只允许修改除 ID 外的所有字段；名称重复（不区分
 * 大小写）会被拒绝。</p>
 */
public class ProfileEditDialog extends JDialog {

    private final LaunchProfileManager manager = LaunchProfileManager.get();
    private final List<String> installedVersions;
    private final LaunchProfile original; // null 表示新建

    private final JTextField nameField = new JTextField(24);
    private final JComboBox<String> versionCombo = new JComboBox<>();
    private final JTextField javaPathField = new JTextField(22);
    private final JTextField minMemoryField = new JTextField(5);
    private final JTextField maxMemoryField = new JTextField(5);
    private final JTextField jvmArgsField = new JTextField(26);
    private final JTextField gameArgsField = new JTextField(26);
    private final JSpinner widthSpinner = new JSpinner(new SpinnerNumberModel(854, 320, 7680, 1));
    private final JSpinner heightSpinner = new JSpinner(new SpinnerNumberModel(480, 240, 4320, 1));
    private final JCheckBox quickPlayBox = new JCheckBox("启动游戏后自动加入服务器");
    private final JTextField quickPlayServerField = new JTextField(18);
    private final JSpinner portSpinner = new JSpinner(new SpinnerNumberModel(25565, 1, 65535, 1));
    private final JCheckBox closeAfterLaunchBox = new JCheckBox("启动游戏后自动关闭启动器");
    private final JCheckBox showGameLogBox = new JCheckBox("把游戏日志同步显示到启动页日志区");
    private final JTextField offlineNameField = new JTextField(16);

    private final JButton saveButton = UiKit.button("保存", UiKit.SUCCESS, Color.WHITE);
    private final JButton cancelButton = UiKit.button("取消", UiKit.NEUTRAL, Color.WHITE);
    private final JButton deleteButton = UiKit.button("删除配置", UiKit.DANGER, Color.WHITE);

    private boolean modified;

    public ProfileEditDialog(Window owner, List<String> installedVersions, LaunchProfile original) {
        super(owner, original == null ? "新建启动配置" : "编辑配置", ModalityType.APPLICATION_MODAL);
        this.installedVersions = installedVersions;
        this.original = original;

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(680, 620);
        setMinimumSize(new Dimension(560, 480));
        setLocationRelativeTo(owner);
        setContentPane(buildContent());

        loadFromProfile();
        installEscapeToClose();
    }

    private JPanel buildContent() {
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(UiKit.BG);
        root.setBorder(new EmptyBorder(0, 0, 0, 0));

        String subtitle = original == null
                ? "填写配置名称与启动参数，保存后即可在启动页快速切换"
                : "修改配置后保存；启动时会覆盖全局设置";
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(UiKit.CARD_BG);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UiKit.BORDER),
                new EmptyBorder(12, 14, 12, 14)));
        header.add(UiKit.pageHeader(getTitle(), subtitle, UiKit.PRIMARY_DARK), BorderLayout.WEST);
        root.add(header, BorderLayout.NORTH);

        JPanel content = new ScrollablePanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(UiKit.BG);
        content.setBorder(new EmptyBorder(12, 14, 12, 14));

        addCard(content, createBasicCard());
        content.add(Box.createVerticalStrut(10));
        addCard(content, createMemoryCard());
        content.add(Box.createVerticalStrut(10));
        addCard(content, createArgsCard());
        content.add(Box.createVerticalStrut(10));
        addCard(content, createWindowCard());
        content.add(Box.createVerticalStrut(10));
        addCard(content, createBehaviorCard());
        content.add(Box.createVerticalGlue());

        JScrollPane scroll = new JScrollPane(content);
        scroll.setBorder(null);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        root.add(scroll, BorderLayout.CENTER);

        // ---- 底部按钮 ----
        JPanel footer = new JPanel(new BorderLayout());
        footer.setBackground(UiKit.CARD_BG);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, UiKit.BORDER),
                new EmptyBorder(10, 14, 10, 14)));

        deleteButton.setEnabled(original != null && !original.builtin);
        deleteButton.addActionListener(e -> deleteProfile());

        JButton openDirButton = UiKit.button("打开配置目录", UiKit.DARK, Color.WHITE);
        openDirButton.addActionListener(e -> openDataDir());

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        left.setOpaque(false);
        left.add(deleteButton);
        left.add(openDirButton);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);
        right.add(cancelButton);
        right.add(saveButton);

        footer.add(left, BorderLayout.WEST);
        footer.add(right, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);

        return root;
    }

    private void addCard(JPanel content, JPanel card) {
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        for (Component child : card.getComponents()) {
            if (child instanceof JComponent jc) {
                jc.setAlignmentX(Component.LEFT_ALIGNMENT);
            }
        }
        content.add(card);
    }

    /** 基本：名称、版本、Java 路径。 */
    private JPanel createBasicCard() {
        JPanel card = UiKit.card("基本");
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.setBackground(UiKit.CARD_BG);
        nameField.setFont(UiKit.LABEL_FONT);
        nameField.setToolTipText("配置的展示名称，例如“原版 1.20.1”或“Fabric 模组包”");
        row.add(newLabel("名称:"));
        row.add(nameField);
        card.add(row);

        card.add(Box.createVerticalStrut(6));

        JPanel verRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        verRow.setBackground(UiKit.CARD_BG);
        versionCombo.setFont(UiKit.LABEL_FONT);
        versionCombo.setToolTipText("该配置启动时使用的游戏版本");
        verRow.add(newLabel("版本:"));
        verRow.add(versionCombo);
        card.add(verRow);

        card.add(Box.createVerticalStrut(6));

        JPanel javaRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        javaRow.setBackground(UiKit.CARD_BG);
        javaPathField.setFont(UiKit.LABEL_FONT);
        javaPathField.setToolTipText("Java 可执行文件路径；留空表示自动选择");
        JButton browseJavaBtn = UiKit.smallButton("浏览…", UiKit.NEUTRAL);
        browseJavaBtn.addActionListener(ev -> pickJavaPath());
        javaRow.add(newLabel("Java 路径:"));
        javaRow.add(javaPathField);
        javaRow.add(browseJavaBtn);
        card.add(javaRow);

        JLabel hint = new JLabel("不确定时版本与 Java 路径均可留空，启动时使用全局设置");
        hint.setFont(UiKit.TINY_FONT);
        hint.setForeground(UiKit.MUTED);
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(Box.createVerticalStrut(3));
        card.add(hint);
        return card;
    }

    /** 内存。 */
    private JPanel createMemoryCard() {
        JPanel card = UiKit.card("内存");
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.setBackground(UiKit.CARD_BG);
        minMemoryField.setFont(UiKit.LABEL_FONT);
        minMemoryField.setHorizontalAlignment(JTextField.RIGHT);
        minMemoryField.setPreferredSize(new Dimension(66, UiKit.CONTROL_HEIGHT));
        maxMemoryField.setFont(UiKit.LABEL_FONT);
        maxMemoryField.setHorizontalAlignment(JTextField.RIGHT);
        maxMemoryField.setPreferredSize(new Dimension(66, UiKit.CONTROL_HEIGHT));
        row.add(newLabel("最小:"));
        row.add(minMemoryField);
        row.add(new JLabel("MB"));
        row.add(Box.createHorizontalStrut(18));
        row.add(newLabel("最大:"));
        row.add(maxMemoryField);
        row.add(new JLabel("MB"));
        card.add(row);
        return card;
    }

    /** 参数。 */
    private JPanel createArgsCard() {
        JPanel card = UiKit.card("启动参数");
        jvmArgsField.setFont(UiKit.LABEL_FONT);
        jvmArgsField.setToolTipText("JVM 参数，多个用空格分隔，例如 -XX:+UseG1GC");
        JPanel jvmRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        jvmRow.setBackground(UiKit.CARD_BG);
        jvmRow.add(newLabel("JVM:"));
        jvmRow.add(jvmArgsField);
        card.add(jvmRow);

        card.add(Box.createVerticalStrut(6));

        gameArgsField.setFont(UiKit.LABEL_FONT);
        gameArgsField.setToolTipText("游戏参数，多个用空格分隔，例如 --fullscreen");
        JPanel gameRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        gameRow.setBackground(UiKit.CARD_BG);
        gameRow.add(newLabel("游戏:"));
        gameRow.add(gameArgsField);
        card.add(gameRow);
        return card;
    }

    /** 窗口大小。 */
    private JPanel createWindowCard() {
        JPanel card = UiKit.card("游戏窗口");
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.setBackground(UiKit.CARD_BG);
        widthSpinner.setFont(UiKit.LABEL_FONT);
        heightSpinner.setFont(UiKit.LABEL_FONT);
        widthSpinner.setPreferredSize(new Dimension(90, UiKit.CONTROL_HEIGHT));
        heightSpinner.setPreferredSize(new Dimension(90, UiKit.CONTROL_HEIGHT));
        row.add(newLabel("宽:"));
        row.add(widthSpinner);
        row.add(newLabel("高:"));
        row.add(heightSpinner);
        card.add(row);
        return card;
    }

    /** 行为。 */
    private JPanel createBehaviorCard() {
        JPanel card = UiKit.card("行为");
        for (JCheckBox box : new JCheckBox[]{quickPlayBox, closeAfterLaunchBox,
                showGameLogBox}) {
            box.setFont(UiKit.LABEL_FONT);
            box.setBackground(UiKit.CARD_BG);
            box.setFocusPainted(false);
            box.setAlignmentX(Component.LEFT_ALIGNMENT);
            card.add(box);
        }
        quickPlayBox.addActionListener(ev -> syncQuickPlay());

        JPanel qpRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        qpRow.setBackground(UiKit.CARD_BG);
        qpRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        quickPlayServerField.setFont(UiKit.LABEL_FONT);
        quickPlayServerField.setPreferredSize(new Dimension(150, UiKit.CONTROL_HEIGHT));
        quickPlayServerField.setToolTipText("服务器地址，例如 example.com 或 example.com:25565");
        portSpinner.setFont(UiKit.LABEL_FONT);
        portSpinner.setPreferredSize(new Dimension(70, UiKit.CONTROL_HEIGHT));
        qpRow.add(newLabel("服务器:"));
        qpRow.add(quickPlayServerField);
        qpRow.add(newLabel("端口:"));
        qpRow.add(portSpinner);
        card.add(Box.createVerticalStrut(6));
        card.add(qpRow);

        card.add(Box.createVerticalStrut(6));
        JLabel offlineLabel = newLabel("离线玩家名:");
        offlineLabel.setFont(UiKit.LABEL_FONT);
        offlineNameField.setFont(UiKit.LABEL_FONT);
        offlineNameField.setPreferredSize(new Dimension(150, UiKit.CONTROL_HEIGHT));
        JPanel nameRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        nameRow.setBackground(UiKit.CARD_BG);
        nameRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        nameRow.add(offlineLabel);
        nameRow.add(offlineNameField);
        card.add(nameRow);

        syncQuickPlay();
        return card;
    }

    private JLabel newLabel(String text) {
        JLabel l = new JLabel(text);
        l.setFont(UiKit.LABEL_FONT);
        l.setForeground(UiKit.TEXT_SECONDARY);
        return l;
    }

    private void loadFromProfile() {
        if (original != null) {
            nameField.setText(original.name);
            versionCombo.addItem("");
            for (String v : installedVersions) {
                versionCombo.addItem(v);
            }
            versionCombo.setSelectedItem(original.versionId);
            javaPathField.setText(original.javaPath);
            minMemoryField.setText(String.valueOf(original.minMemoryMb));
            maxMemoryField.setText(String.valueOf(original.maxMemoryMb));
            jvmArgsField.setText(original.extraJvmArgs);
            gameArgsField.setText(original.extraGameArgs);
            widthSpinner.setValue(original.windowWidth);
            heightSpinner.setValue(original.windowHeight);
            quickPlayBox.setSelected(original.quickPlayEnabled);
            quickPlayServerField.setText(original.quickPlayServer);
            portSpinner.setValue(original.quickPlayPort);
            closeAfterLaunchBox.setSelected(original.closeAfterLaunch);
            showGameLogBox.setSelected(original.showGameLog);
            offlineNameField.setText(original.offlineUsername);
            deleteButton.setEnabled(!original.builtin);
        } else {
            nameField.setText("新建配置");
            versionCombo.addItem("");
            for (String v : installedVersions) {
                versionCombo.addItem(v);
            }
            versionCombo.setSelectedIndex(0);
            deleteButton.setVisible(false);
        }
        // 名称变化时标记已修改（用于检测重名）
        nameField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { modified = true; }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { modified = true; }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { modified = true; }
        });
    }

    private void syncQuickPlay() {
        boolean enabled = quickPlayBox.isSelected();
        quickPlayServerField.setEnabled(enabled);
        portSpinner.setEnabled(enabled);
    }

    private void pickJavaPath() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择 java 可执行文件");
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        String cur = javaPathField.getText().trim();
        if (!cur.isEmpty()) {
            java.io.File f = new java.io.File(cur);
            if (f.isFile()) {
                chooser.setCurrentDirectory(f.getParentFile());
            }
        }
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            javaPathField.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    private void deleteProfile() {
        if (original == null || original.builtin) {
            return;
        }
        int choice = JOptionPane.showConfirmDialog(this,
                "确定删除配置「" + original.name + "」吗？\\n此操作不可撤销。",
                "删除配置", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            manager.delete(original.id);
            dispose();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "删除失败：" + e.getMessage(),
                    "操作失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void openDataDir() {
        Path dir = cn.lycreeper.core.LauncherPaths.dataDir();
        try {
            if (Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(dir.toFile());
            } else {
                JOptionPane.showMessageDialog(this, "配置目录: " + dir, "配置目录",
                        JOptionPane.INFORMATION_MESSAGE);
            }
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "打开目录失败: " + e.getMessage(),
                    "打开失败", JOptionPane.WARNING_MESSAGE);
        }
    }

    private void installEscapeToClose() {
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    /** 读取界面并保存配置。保存后若原配置为 null，返回新建的配置。 */
    public LaunchProfile saveProfile() {
        String name = nameField.getText().trim();
        if (name.isEmpty()) {
            JOptionPane.showMessageDialog(this, "配置名称不能为空",
                    "保存失败", JOptionPane.ERROR_MESSAGE);
            return null;
        }
        // 检查重名（排除自身）
        String checkName = name;
        for (LaunchProfile p : manager.all()) {
            if (p.id.equals(original == null ? "" : original.id)) {
                continue;
            }
            if (p.name.equalsIgnoreCase(checkName)) {
                JOptionPane.showMessageDialog(this, "已存在名为 \"" + name + "\" 的配置",
                        "保存失败", JOptionPane.ERROR_MESSAGE);
                return null;
            }
        }

        String versionId = (String) versionCombo.getSelectedItem();
        if (versionId == null) {
            versionId = "";
        }
        String javaPath = javaPathField.getText().trim();

        int minMem = parseMemory(minMemoryField, 1024);
        int maxMem = parseMemory(maxMemoryField, 4096);
        if (minMem > maxMem) {
            int t = minMem; minMem = maxMem; maxMem = t;
        }

        LaunchProfile profile = new LaunchProfile.Builder()
                .id(original == null ? null : original.id)
                .name(name)
                .versionId(versionId)
                .javaPath(javaPath)
                .memory(minMem, maxMem)
                .jvmArgs(jvmArgsField.getText().trim())
                .gameArgs(gameArgsField.getText().trim())
                .window(((Integer) widthSpinner.getValue()),
                        ((Integer) heightSpinner.getValue()))
                .quickPlay(quickPlayBox.isSelected(),
                        quickPlayServerField.getText().trim(),
                        ((Integer) portSpinner.getValue()))
                .behavior(closeAfterLaunchBox.isSelected(),
                        showGameLogBox.isSelected(),
                        offlineNameField.getText().trim())
                .builtin(original != null && original.builtin)
                .build();

        manager.save(profile);
        return profile;
    }

    private static int parseMemory(JTextField field, int fallback) {
        try {
            return Integer.parseInt(field.getText().trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** 读取界面并保存配置。保存成功后返回保存的配置；失败返回 {@code null}。 */
    public LaunchProfile saveAndGet() {
        return saveProfile();
    }

    @Override
    public String getTitle() {
        return original == null ? "新建启动配置" : "编辑配置 — " + original.name;
    }

    public static final class ScrollablePanel extends JPanel implements Scrollable {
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
