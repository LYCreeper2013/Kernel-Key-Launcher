package cn.lycreeper.ui.dialogs;

import cn.lycreeper.core.Async;
import cn.lycreeper.core.TaskMonitor;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.util.LocalItemMeta;
import cn.lycreeper.util.LocalItemTranslation;
import cn.lycreeper.util.WorldManager;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * 当前版本的存档管理：列表、zip 备份、删除与打开目录。
 *
 * <p>备份在后台执行，取消或失败都会清理写了一半的 zip。</p>
 */
public final class VersionSavePanel extends JPanel {

    private final DefaultListModel<WorldManager.World> listModel = new DefaultListModel<>();
    private final JList<WorldManager.World> worldList = new JList<>(listModel);
    private final JLabel countLabel = new JLabel(" ");
    private final JLabel dirLabel = new JLabel(" ");
    private final JLabel detailLabel = new JLabel(" ");
    private final JLabel statusLabel = new JLabel(" ");
    private final JProgressBar progressBar = new JProgressBar(0, 100);
    private final JButton backupButton = UiKit.button("备份所选", UiKit.SUCCESS, Color.WHITE);
    private final JButton deleteButton = UiKit.button("删除", UiKit.DANGER, Color.WHITE);
    private final JButton cancelButton = UiKit.button("取消备份", UiKit.DANGER, Color.WHITE);
    private final JButton refreshButton = UiKit.smallButton("刷新", UiKit.NEUTRAL);
    private final JButton openButton = UiKit.smallButton("打开目录", UiKit.DARK);

    /** 已解析的世界图标与名称，key 见 LocalItemMeta.key */
    private final java.util.Map<String, LocalItemMeta> metas = new java.util.HashMap<>();
    /** 缩放后的世界图标缓存 */
    private static final java.util.Map<String, ImageIcon> ICON_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    private Path savesDir;
    private Path backupsDir;
    private TaskMonitor.Cancellable monitor;
    private boolean busy;
    private long loadToken;

    public VersionSavePanel() {
        setLayout(new BorderLayout(0, 8));
        setOpaque(false);
        setBorder(new EmptyBorder(10, 8, 4, 8));
        buildUi();
        updateSelection();
    }

    private void buildUi() {
        JPanel north = new JPanel();
        north.setOpaque(false);
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));

        dirLabel.setFont(UiKit.TINY_FONT);
        dirLabel.setForeground(UiKit.MUTED);
        dirLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel toolbar = new JPanel(new BorderLayout(10, 0));
        toolbar.setOpaque(false);
        toolbar.setAlignmentX(Component.LEFT_ALIGNMENT);

        countLabel.setFont(UiKit.LABEL_FONT);
        countLabel.setForeground(UiKit.MUTED);
        toolbar.add(countLabel, BorderLayout.WEST);

        JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        tools.setOpaque(false);
        refreshButton.addActionListener(e -> reload(""));
        openButton.addActionListener(e -> {
            if (savesDir != null) {
                UiKit.openDirectory(this, savesDir);
            }
        });
        tools.add(refreshButton);
        tools.add(openButton);
        toolbar.add(tools, BorderLayout.EAST);

        north.add(dirLabel);
        north.add(Box.createVerticalStrut(4));
        north.add(toolbar);
        add(north, BorderLayout.NORTH);

        worldList.setFont(UiKit.LABEL_FONT);
        worldList.setBackground(UiKit.CARD_BG);
        worldList.setForeground(UiKit.TEXT);
        worldList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        worldList.setSelectionBackground(UiKit.PRIMARY_PALE);
        worldList.setSelectionForeground(UiKit.PRIMARY_DARK);
        worldList.setFixedCellHeight(62);
        worldList.setCellRenderer(new WorldCellRenderer());
        worldList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateSelection();
            }
        });

        JScrollPane scroll = new JScrollPane(worldList);
        scroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        add(scroll, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(0, 4));
        south.setOpaque(false);

        progressBar.setStringPainted(true);
        progressBar.setVisible(false);
        progressBar.setPreferredSize(new Dimension(100, 16));
        progressBar.setForeground(UiKit.PRIMARY);
        progressBar.setBackground(UiKit.PRIMARY_PALE);

        detailLabel.setFont(UiKit.SMALL_FONT);
        detailLabel.setForeground(UiKit.TEXT);
        statusLabel.setFont(UiKit.SMALL_FONT);
        statusLabel.setForeground(UiKit.MUTED);

        JPanel info = new JPanel();
        info.setOpaque(false);
        info.setLayout(new BoxLayout(info, BoxLayout.Y_AXIS));
        detailLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        statusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        info.add(detailLabel);
        info.add(Box.createVerticalStrut(3));
        info.add(statusLabel);
        info.add(Box.createVerticalStrut(4));
        info.add(progressBar);
        south.add(info, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        backupButton.setEnabled(false);
        backupButton.addActionListener(e -> backupSelected());
        deleteButton.setEnabled(false);
        deleteButton.addActionListener(e -> deleteSelected());
        cancelButton.setVisible(false);
        cancelButton.addActionListener(e -> cancelBackup());
        buttons.add(backupButton);
        buttons.add(deleteButton);
        buttons.add(cancelButton);
        south.add(buttons, BorderLayout.EAST);
        add(south, BorderLayout.SOUTH);

        worldList.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "version-saves-delete");
        worldList.getActionMap().put("version-saves-delete", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                deleteSelected();
            }
        });
    }

    /** 当前显示的存档目录，供测试与外部判断用。 */
    public Path savesDirectory() {
        return savesDir;
    }

    /** 切换当前版本的存档目录；null 表示没有选中版本。 */
    public void setDirectory(Path dir, Path backups) {
        if (dir == null) {
            savesDir = null;
            backupsDir = null;
            loadToken++;
            metas.clear();
            listModel.clear();
            dirLabel.setText(" ");
            countLabel.setText(" ");
            statusLabel.setText("请先在左侧选择一个版本");
            updateSelection();
            return;
        }
        if (dir.equals(savesDir)) {
            return;
        }
        savesDir = dir;
        backupsDir = backups;
        dirLabel.setText("存档目录: " + dir + "　·　备份目录: " + backups);
        reload("");
    }

    private void reload(String note) {
        if (savesDir == null) {
            return;
        }
        final long token = ++loadToken;
        final Path target = savesDir;
        statusLabel.setText("正在扫描存档...");
        Async.supplyThen(() -> WorldManager.list(target), worlds -> {
            if (token != loadToken) {
                return;
            }
            listModel.clear();
            for (WorldManager.World world : worlds) {
                listModel.addElement(world);
            }
            loadMeta(token, worlds);
            countLabel.setText("共 " + worlds.size() + " 个存档");
            if (note != null && !note.isBlank()) {
                statusLabel.setText(note);
            } else if (worlds.isEmpty()) {
                statusLabel.setText("saves 目录为空：进入游戏创建一个世界后即可在这里管理");
            } else {
                statusLabel.setText(" ");
            }
            updateSelection();
        }, error -> {
            if (token == loadToken) {
                statusLabel.setText("扫描存档失败: " + error.getMessage());
            }
        });
    }

    /** 先取缓存，再在后台读 level.dat 与 icon.png，最后补中文名。 */
    private void loadMeta(long token, java.util.List<WorldManager.World> worlds) {
        java.util.List<WorldManager.World> pending = new java.util.ArrayList<>();
        java.util.List<LocalItemMeta> ready = new java.util.ArrayList<>();
        metas.clear();
        for (WorldManager.World world : worlds) {
            String key = cacheKey(world);
            LocalItemMeta meta = LocalItemMeta.peek(key);
            if (meta != null) {
                metas.put(key, meta);
                ready.add(meta);
            } else {
                pending.add(world);
            }
        }
        if (!pending.isEmpty()) {
            Async.run(() -> {
                java.util.List<LocalItemMeta> loaded = new java.util.ArrayList<>();
                for (WorldManager.World world : pending) {
                    LocalItemMeta meta = LocalItemMeta.load(cacheKey(world), world.dir(),
                            LocalItemMeta.Kind.WORLD, true);
                    if (meta != null) {
                        loaded.add(meta);
                    }
                }
                Async.onEdt(() -> {
                    if (token != loadToken) {
                        return;
                    }
                    for (LocalItemMeta meta : loaded) {
                        metas.put(meta.cacheKey, meta);
                    }
                    worldList.repaint();
                    updateSelection();
                    LocalItemTranslation.translateTitlesAsync(loaded, () -> {
                        if (token == loadToken) {
                            worldList.repaint();
                            updateSelection();
                        }
                    });
                });
            });
        }
        if (!ready.isEmpty()) {
            LocalItemTranslation.translateTitlesAsync(ready, () -> {
                if (token == loadToken) {
                    worldList.repaint();
                    updateSelection();
                }
            });
        }
    }

    /** 取（或缓存）世界的 34px 图标。 */
    private static ImageIcon scaledIcon(LocalItemMeta meta) {
        String key = meta.cacheKey + "@34";
        ImageIcon cached = ICON_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        ImageIcon icon = UiKit.hidpiIcon(meta.iconSource, 34, 34);
        if (icon != null) {
            if (ICON_CACHE.size() > 2000) {
                ICON_CACHE.clear();
            }
            ICON_CACHE.put(key, icon);
        }
        return icon;
    }

    private String cacheKey(WorldManager.World world) {
        return LocalItemMeta.key(world.dir(), LocalItemMeta.Kind.WORLD,
                world.modifiedAt(), world.sizeBytes());
    }

    private LocalItemMeta metaFor(WorldManager.World world) {
        return world == null ? null : metas.get(cacheKey(world));
    }

    private void updateSelection() {
        WorldManager.World selected = worldList.getSelectedValue();
        boolean has = selected != null;
        backupButton.setEnabled(has && !busy);
        deleteButton.setEnabled(has && !busy);
        if (!has) {
            detailLabel.setText(" ");
            return;
        }
        String modified = new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date(selected.modifiedAt()));
        detailLabel.setText(selected.name() + "　·　" + UiKit.formatSize(selected.sizeBytes())
                + "　·　" + modified);
    }

    private void backupSelected() {
        if (busy) {
            return;
        }
        WorldManager.World selected = worldList.getSelectedValue();
        if (selected == null || backupsDir == null) {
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

    private void deleteSelected() {
        WorldManager.World selected = worldList.getSelectedValue();
        if (selected == null || busy) {
            return;
        }
        int choice = JOptionPane.showConfirmDialog(this,
                "确定删除存档「" + selected.name() + "」吗？\n"
                        + "大小约 " + UiKit.formatSize(selected.sizeBytes()) + "。\n\n此操作不可撤销，建议先备份。",
                "删除存档", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice != JOptionPane.YES_OPTION) {
            return;
        }
        final long token = loadToken;
        statusLabel.setText("正在删除存档 " + selected.name() + " ...");
        Async.run(() -> {
            try {
                cn.lycreeper.version.VersionManager.deleteRecursively(selected.dir());
                Async.onEdt(() -> {
                    if (token == loadToken) {
                        reload("已删除存档: " + selected.name());
                    }
                });
            } catch (IOException e) {
                Async.onEdt(() -> {
                    if (token == loadToken) {
                        statusLabel.setText("删除失败: " + e.getMessage());
                    }
                    JOptionPane.showMessageDialog(this, "删除失败：\n" + e.getMessage(),
                            "操作失败", JOptionPane.ERROR_MESSAGE);
                });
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

    private void setBusy(boolean value) {
        busy = value;
        refreshButton.setEnabled(!value);
        worldList.setEnabled(!value);
        cancelButton.setVisible(value);
        progressBar.setVisible(value);
        if (!value) {
            progressBar.setIndeterminate(false);
        }
        updateSelection();
    }

    private void cancelBackup() {
        if (monitor != null) {
            monitor.cancel();
        }
    }

    /** 与下载页一致的存档行：世界图标、世界名、目录与时间、体积。 */
    private final class WorldCellRenderer extends JPanel
            implements ListCellRenderer<WorldManager.World> {

        private final JLabel iconLabel = new JLabel();
        private final JLabel titleLabel = new JLabel();
        private final JLabel descLabel = new JLabel();
        private final JLabel sizeLabel = new JLabel();

        private WorldCellRenderer() {
            super(new BorderLayout(12, 2));
            setOpaque(true);
            setBorder(new EmptyBorder(7, 14, 7, 14));

            UiKit.RoundedPanel iconBox = new UiKit.RoundedPanel(UiKit.PRIMARY_PALE, 12);
            iconBox.setLayout(new BorderLayout());
            iconBox.setPreferredSize(new Dimension(44, 44));
            iconBox.add(iconLabel, BorderLayout.CENTER);
            iconLabel.setHorizontalAlignment(SwingConstants.CENTER);
            iconLabel.setVerticalAlignment(SwingConstants.CENTER);

            titleLabel.setFont(UiKit.BOLD_FONT);
            descLabel.setFont(UiKit.SMALL_FONT);
            sizeLabel.setFont(UiKit.TINY_FONT);

            JPanel textPanel = new JPanel();
            textPanel.setOpaque(false);
            textPanel.setLayout(new BoxLayout(textPanel, BoxLayout.Y_AXIS));
            textPanel.add(titleLabel);
            textPanel.add(Box.createVerticalStrut(2));
            textPanel.add(descLabel);

            add(iconBox, BorderLayout.WEST);
            add(textPanel, BorderLayout.CENTER);
            add(sizeLabel, BorderLayout.EAST);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends WorldManager.World> list,
                                                      WorldManager.World world, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            LocalItemMeta meta = metaFor(world);
            if (meta != null && meta.iconSource != null) {
                iconLabel.setIcon(scaledIcon(meta));
            } else {
                iconLabel.setIcon(UiKit.fallbackIcon("/pack.png", 34, 8));
            }

            String title = meta == null ? world.name() : meta.displayTitle();
            titleLabel.setText(title);
            titleLabel.setToolTipText(world.dir().toString());

            String modified = new SimpleDateFormat("yyyy-MM-dd HH:mm")
                    .format(new Date(world.modifiedAt()));
            descLabel.setText("存档目录: " + world.name() + "　·　最后修改 " + modified);

            sizeLabel.setText(UiKit.formatSize(world.sizeBytes()));

            setBackground(isSelected ? UiKit.PRIMARY_PALE : UiKit.CARD_BG);
            titleLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.TEXT);
            descLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.TEXT_SECONDARY);
            sizeLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.MUTED);
            return this;
        }
    }
}
