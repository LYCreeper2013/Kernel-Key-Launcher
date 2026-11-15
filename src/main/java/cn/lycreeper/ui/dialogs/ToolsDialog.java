package cn.lycreeper.ui.dialogs;

import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.ui.UiKit;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.border.MatteBorder;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.nio.file.Path;

/**
 * 工具箱：把模组管理、存档备份、快速联机与常用目录集中到一个对话框。
 *
 * <p>启动页布局保持不变，只多一个「工具」按钮；日常维护都从这里进。</p>
 */
public class ToolsDialog extends JDialog {

    private final Path gameDir;
    private final JLabel quickPlayStatus = new JLabel();

    public ToolsDialog(Window owner, Path gameDir) {
        super(owner, "工具箱", ModalityType.APPLICATION_MODAL);
        this.gameDir = gameDir;

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(800, 560);
        setResizable(false);
        setLocationRelativeTo(owner);
        setContentPane(buildContent());

        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        updateQuickPlayStatus();
    }

    private JPanel buildContent() {
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(UiKit.BG);
        root.setBorder(new EmptyBorder(16, 18, 14, 18));

        JPanel header = UiKit.pageHeader("工具箱", "游戏目录: " + gameDir, UiKit.PRIMARY_DARK);
        root.add(header, BorderLayout.NORTH);

        JPanel grid = new JPanel(new GridLayout(2, 2, 12, 12));
        grid.setOpaque(false);

        JButton modButton = UiKit.button("打开模组管理", UiKit.PRIMARY, Color.WHITE);
        modButton.addActionListener(e -> new ModManagerDialog(this, gameDir).setVisible(true));
        grid.add(createToolCard("模组管理",
                "查看 mods 目录：按文件名搜索，启用 / 禁用或删除模组；启停会在游戏下次启动时生效。",
                UiKit.PRIMARY, modButton));

        JButton backupButton = UiKit.button("打开存档备份", UiKit.SUCCESS, Color.WHITE);
        backupButton.addActionListener(e -> new WorldBackupDialog(this, gameDir).setVisible(true));
        grid.add(createToolCard("存档备份",
                "把 saves 里的世界打包成 zip 存到 backups 目录，不修改原存档；适合大更新或换电脑前留一手。",
                UiKit.SUCCESS, backupButton));

        JButton quickPlayButton = UiKit.button("设置快速联机", UiKit.DARK, Color.WHITE);
        quickPlayButton.addActionListener(e -> new QuickPlayDialog(this, this::updateQuickPlayStatus).setVisible(true));
        quickPlayStatus.setFont(UiKit.TINY_FONT);
        quickPlayStatus.setForeground(UiKit.MUTED);
        grid.add(createToolCard("快速联机",
                "启动游戏后直接进入指定服务器；支持粘贴 host:port，会按游戏版本自动选择参数。",
                UiKit.DARK, quickPlayButton, quickPlayStatus));

        JButton gameDirButton = UiKit.smallButton("游戏目录", UiKit.DARK);
        gameDirButton.addActionListener(e -> UiKit.openDirectory(this, gameDir));
        JButton logsDirButton = UiKit.smallButton("日志目录", UiKit.DARK);
        logsDirButton.addActionListener(e -> UiKit.openDirectory(this, LauncherPaths.logsDir()));
        JButton screenshotDirButton = UiKit.smallButton("截图目录", UiKit.DARK);
        screenshotDirButton.addActionListener(e -> UiKit.openDirectory(this, gameDir.resolve("screenshots")));
        grid.add(createToolCard("常用目录",
                "一键在文件管理器里打开游戏目录、启动器日志目录和游戏截图目录。",
                UiKit.WARNING, gameDirButton, logsDirButton, screenshotDirButton));

        root.add(grid, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout(10, 0));
        footer.setOpaque(false);
        JLabel hint = new JLabel("提示：请在游戏未运行时进行模组 / 存档操作。");
        hint.setFont(UiKit.TINY_FONT);
        hint.setForeground(UiKit.MUTED);
        footer.add(hint, BorderLayout.WEST);

        JButton closeButton = UiKit.button("关闭", UiKit.DARK, Color.WHITE);
        closeButton.addActionListener(e -> dispose());
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        right.setOpaque(false);
        right.add(closeButton);
        footer.add(right, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);

        return root;
    }

    private JPanel createToolCard(String title, String description, Color accent, JComponent... actions) {
        JPanel card = new JPanel(new BorderLayout(0, 8));
        card.setBackground(UiKit.CARD_BG);
        card.setBorder(BorderFactory.createCompoundBorder(
                new MatteBorder(0, 4, 0, 0, accent),
                BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(UiKit.BORDER, 1, true),
                        new EmptyBorder(12, 14, 10, 14))));

        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(UiKit.TITLE_FONT);
        titleLabel.setForeground(accent.darker());

        JTextArea desc = new JTextArea(description);
        desc.setEditable(false);
        desc.setLineWrap(true);
        desc.setWrapStyleWord(true);
        desc.setFont(UiKit.LABEL_FONT);
        desc.setForeground(UiKit.MUTED);
        desc.setOpaque(false);
        desc.setFocusable(false);
        desc.setBorder(null);

        JPanel text = new JPanel();
        text.setOpaque(false);
        text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        desc.setAlignmentX(Component.LEFT_ALIGNMENT);
        text.add(titleLabel);
        text.add(Box.createVerticalStrut(5));
        text.add(desc);
        card.add(text, BorderLayout.CENTER);

        JPanel actionsPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        actionsPanel.setOpaque(false);
        for (JComponent action : actions) {
            actionsPanel.add(action);
        }
        card.add(actionsPanel, BorderLayout.SOUTH);
        return card;
    }

    private void updateQuickPlayStatus() {
        String address = LauncherConfig.get().quickPlayAddress();
        quickPlayStatus.setText(address.isEmpty() ? "当前未启用" : "当前: " + address);
    }
}
