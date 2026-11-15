package cn.lycreeper.ui.dialogs;

import cn.lycreeper.core.Async;
import cn.lycreeper.core.TaskMonitor;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.util.WorldManager;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;

/**
 * 存档备份对话框：列出 {@code saves} 里的世界，并把选中的世界打成 zip 存到 {@code backups}。
 *
 * <p>备份在后台线程执行，可随时取消；取消/失败都会清理写了一半的文件。</p>
 */
public class WorldBackupDialog extends JDialog {

    private final Path savesDir;
    private final Path backupsDir;

    private final DefaultListModel<WorldManager.World> listModel = new DefaultListModel<>();
    private final JList<WorldManager.World> worldList = new JList<>(listModel);
    private final JLabel countLabel = new JLabel("正在扫描存档...");
    private final JLabel detailLabel = new JLabel(" ");
    private final JLabel statusLabel = new JLabel(" ");
    private final JProgressBar progressBar = new JProgressBar(0, 100);

    private final JButton backupButton = UiKit.button("备份所选存档", UiKit.SUCCESS, Color.WHITE);
    private final JButton cancelButton = UiKit.button("取消备份", UiKit.DANGER, Color.WHITE);
    private final JButton refreshButton = UiKit.smallButton("刷新", UiKit.NEUTRAL);
    private final JButton openSavesButton = UiKit.smallButton("打开存档目录", UiKit.DARK);
    private final JButton openBackupsButton = UiKit.smallButton("打开备份目录", UiKit.DARK);

    private TaskMonitor.Cancellable monitor;
    private boolean busy;

    public WorldBackupDialog(Window owner, Path gameDir) {
        super(owner, "存档备份", ModalityType.APPLICATION_MODAL);
        this.savesDir = WorldManager.savesDir(gameDir);
        this.backupsDir = WorldManager.backupsDir(gameDir);

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(860, 560);
        setLocationRelativeTo(owner);
        setContentPane(buildContent());

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                cancelBackup();
            }
        });

        refresh();
    }

    private JPanel buildContent() {
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(UiKit.BG);
        root.setBorder(new EmptyBorder(16, 18, 14, 18));

        JPanel header = UiKit.pageHeader("存档备份", "把世界打包为 zip 存到 backups 目录，不修改原存档", UiKit.PRIMARY_DARK);
        root.add(header, BorderLayout.NORTH);

        JPanel center = new JPanel(new BorderLayout(0, 8));
        center.setOpaque(false);

        JPanel toolbar = new JPanel(new BorderLayout(10, 0));
        toolbar.setOpaque(false);
        countLabel.setFont(UiKit.LABEL_FONT);
        countLabel.setForeground(UiKit.MUTED);
        toolbar.add(countLabel, BorderLayout.WEST);

        JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        tools.setOpaque(false);
        refreshButton.addActionListener(e -> refresh());
        openSavesButton.addActionListener(e -> UiKit.openDirectory(this, savesDir));
        openBackupsButton.addActionListener(e -> UiKit.openDirectory(this, backupsDir));
        tools.add(refreshButton);
        tools.add(openSavesButton);
        tools.add(openBackupsButton);
        toolbar.add(tools, BorderLayout.EAST);
        center.add(toolbar, BorderLayout.NORTH);

        worldList.setFont(UiKit.LABEL_FONT);
        worldList.setBackground(Color.WHITE);
        worldList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        worldList.setSelectionBackground(UiKit.PRIMARY_PALE);
        worldList.setSelectionForeground(UiKit.PRIMARY_DARK);
        worldList.setFixedCellHeight(32);
        worldList.setCellRenderer(new WorldCellRenderer());
        worldList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateSelection();
            }
        });

        JScrollPane scrollPane = new JScrollPane(worldList);
        scrollPane.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        center.add(scrollPane, BorderLayout.CENTER);

        detailLabel.setFont(UiKit.SMALL_FONT);
        detailLabel.setForeground(UiKit.TEXT);
        detailLabel.setBorder(new EmptyBorder(2, 2, 0, 2));
        center.add(detailLabel, BorderLayout.SOUTH);

        root.add(center, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(0, 8));
        south.setOpaque(false);

        progressBar.setStringPainted(true);
        progressBar.setVisible(false);
        progressBar.setPreferredSize(new Dimension(100, 16));
        statusLabel.setFont(UiKit.SMALL_FONT);
        statusLabel.setForeground(UiKit.MUTED);

        JPanel progressPanel = new JPanel(new BorderLayout(0, 4));
        progressPanel.setOpaque(false);
        progressPanel.add(progressBar, BorderLayout.NORTH);
        progressPanel.add(statusLabel, BorderLayout.SOUTH);
        south.add(progressPanel, BorderLayout.NORTH);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        backupButton.setEnabled(false);
        backupButton.addActionListener(e -> backupSelected());
        cancelButton.setVisible(false);
        cancelButton.addActionListener(e -> cancelBackup());
        JButton closeButton = UiKit.button("关闭", UiKit.DARK, Color.WHITE);
        closeButton.addActionListener(e -> {
            cancelBackup();
            dispose();
        });
        buttons.add(backupButton);
        buttons.add(cancelButton);
        buttons.add(closeButton);
        south.add(buttons, BorderLayout.SOUTH);

        root.add(south, BorderLayout.SOUTH);

        getRootPane().registerKeyboardAction(e -> {
            cancelBackup();
            dispose();
        }, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        return root;
    }

    private void refresh() {
        statusLabel.setText("正在扫描存档...");
        Async.supplyThen(() -> WorldManager.list(savesDir), worlds -> {
            listModel.clear();
            for (WorldManager.World world : worlds) {
                listModel.addElement(world);
            }
            countLabel.setText("共 " + worlds.size() + " 个存档");
            statusLabel.setText(worlds.isEmpty()
                    ? "saves 目录为空：进入游戏创建一个世界后即可在这里备份" : " ");
            updateSelection();
        }, error -> statusLabel.setText("扫描存档失败: " + error.getMessage()));
    }

    private void updateSelection() {
        WorldManager.World selected = worldList.getSelectedValue();
        if (selected == null) {
            backupButton.setEnabled(false);
            detailLabel.setText(" ");
            return;
        }
        backupButton.setEnabled(!busy);
        String modified = new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date(selected.modifiedAt()));
        detailLabel.setText(selected.dir() + "　·　" + UiKit.formatSize(selected.sizeBytes()) + "　·　" + modified);
    }

    private void backupSelected() {
        if (busy) {
            return;
        }
        WorldManager.World selected = worldList.getSelectedValue();
        if (selected == null) {
            return;
        }
        int choice = JOptionPane.showConfirmDialog(this,
                "确定备份存档「" + selected.name() + "」吗？\n"
                        + "大小约 " + UiKit.formatSize(selected.sizeBytes()) + "，将保存为 zip 到：\n" + backupsDir,
                "备份存档", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (choice != JOptionPane.YES_OPTION) {
            return;
        }

        monitor = new TaskMonitor.Cancellable(
                message -> SwingUtilities.invokeLater(() -> statusLabel.setText(message)),
                fraction -> SwingUtilities.invokeLater(() -> updateProgress(fraction)));
        setBusy(true);
        statusLabel.setText("正在准备备份...");

        Async.supplyThen(() -> WorldManager.backup(selected, backupsDir, monitor), path -> {
            setBusy(false);
            if (!isDisplayable()) {
                return;
            }
            updateProgress(1.0);
            statusLabel.setText("备份完成: " + path);
            int open = JOptionPane.showConfirmDialog(this,
                    "备份完成：\n" + path + "\n\n是否打开备份目录？",
                    "备份完成", JOptionPane.YES_NO_OPTION, JOptionPane.INFORMATION_MESSAGE);
            if (open == JOptionPane.YES_OPTION) {
                UiKit.openDirectory(this, backupsDir);
            }
        }, error -> {
            setBusy(false);
            if (!isDisplayable()) {
                return;
            }
            if (error instanceof TaskMonitor.CancelledException) {
                statusLabel.setText("已取消，未完成的备份文件已清理");
                updateProgress(0);
            } else {
                statusLabel.setText("备份失败: " + error.getMessage());
                JOptionPane.showMessageDialog(this, "备份失败：\n" + error.getMessage(),
                        "备份失败", JOptionPane.ERROR_MESSAGE);
            }
        });
    }

    private void updateProgress(double fraction) {
        if (fraction < 0) {
            progressBar.setIndeterminate(true);
            progressBar.setVisible(true);
            return;
        }
        progressBar.setIndeterminate(false);
        progressBar.setVisible(busy);
        progressBar.setValue((int) Math.round(Math.min(1.0, Math.max(0.0, fraction)) * 100));
    }

    private void setBusy(boolean busy) {
        this.busy = busy;
        backupButton.setEnabled(!busy && worldList.getSelectedValue() != null);
        refreshButton.setEnabled(!busy);
        worldList.setEnabled(!busy);
        cancelButton.setVisible(busy);
        progressBar.setVisible(busy);
        if (!busy) {
            progressBar.setIndeterminate(false);
        }
    }

    private void cancelBackup() {
        if (monitor != null) {
            monitor.cancel();
        }
    }

    /** 列表单元格：存档名 + 大小。 */
    private static final class WorldCellRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof WorldManager.World world) {
                setText("存档　" + world.name() + "　·　" + UiKit.formatSize(world.sizeBytes()));
            }
            setBorder(new EmptyBorder(3, 8, 3, 8));
            return this;
        }
    }
}
