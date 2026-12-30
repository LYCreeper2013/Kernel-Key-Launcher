package cn.lycreeper.ui.dialogs;

import cn.lycreeper.core.Async;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.util.LocalItemMeta;
import cn.lycreeper.util.LocalItemTranslation;
import cn.lycreeper.util.VersionFiles;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 某个版本目录下 mods / resourcepacks / shaderpacks 的通用管理面板。
 *
 * <p>列表条目与下载页一致：左侧图标、名称、简介，右侧状态与体积；
 * 图标与名称简介都从文件本身读取（模组读 mods.toml / fabric.mod.json，
 * 资源包读 pack.mcmeta 与 pack.png），并异步补上中文翻译。
 * 左键双击或点按钮切换启用 / 禁用（重命名加 .disabled 后缀），也可删除。</p>
 */
public final class VersionFilePanel extends JPanel {

    private final String kind;
    private final String emptyHint;
    /** 是否也列出文件夹（资源包 / 光影支持文件夹，模组只认 jar）。 */
    private final boolean includeDirectories;
    private final LocalItemMeta.Kind metaKind;

    private final DefaultListModel<VersionFiles.Entry> listModel = new DefaultListModel<>();
    private final JList<VersionFiles.Entry> fileList = new JList<>(listModel);
    private final JTextField searchField = new JTextField(14);
    private final JLabel countLabel = new JLabel(" ");
    private final JLabel dirLabel = new JLabel(" ");
    private final JLabel detailLabel = new JLabel(" ");
    private final JLabel statusLabel = new JLabel(" ");
    private final JButton toggleButton = UiKit.button("启用 / 禁用", UiKit.PRIMARY, Color.WHITE);
    private final JButton deleteButton = UiKit.button("删除", UiKit.DANGER, Color.WHITE);
    private final JButton refreshButton = UiKit.smallButton("刷新", UiKit.NEUTRAL);
    private final JButton openButton = UiKit.smallButton("打开目录", UiKit.DARK);

    /** 缩放后的条目图标缓存：渲染器每帧都会取，不能每次重新缩放 */
    private static final Map<String, ImageIcon> ICON_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    private Path directory;
    private List<VersionFiles.Entry> allEntries = List.of();
    /** 已解析的展示信息，key 见 {@link LocalItemMeta#key}；并发读写在加载线程里 */
    private volatile Map<String, LocalItemMeta> metas = new java.util.concurrent.ConcurrentHashMap<>();
    /** 读包内元数据是纯 IO，多线程并行，几百个模组也能很快读完 */
    private static final java.util.concurrent.ExecutorService META_LOADERS =
            java.util.concurrent.Executors.newFixedThreadPool(4,
                    cn.lycreeper.core.Async.daemonFactory("kkmcl-local-meta-loader"));
    /** 每次切换目录 / 刷新递增，旧的异步结果回来时据此丢弃 */
    private long loadToken;

    public VersionFilePanel(String kind, String emptyHint) {
        this(kind, emptyHint, true);
    }

    public VersionFilePanel(String kind, String emptyHint, boolean includeDirectories) {
        this.kind = kind;
        this.emptyHint = emptyHint;
        this.includeDirectories = includeDirectories;
        this.metaKind = switch (kind) {
            case "资源包" -> LocalItemMeta.Kind.RESOURCEPACK;
            case "光影" -> LocalItemMeta.Kind.SHADERPACK;
            default -> LocalItemMeta.Kind.MOD;
        };
        setLayout(new BorderLayout(0, 8));
        setOpaque(false);
        setBorder(new EmptyBorder(10, 8, 4, 8));
        buildUi();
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

        searchField.setFont(UiKit.LABEL_FONT);
        searchField.setPreferredSize(new Dimension(180, 28));
        searchField.setToolTipText("按名称或文件名过滤");
        UiKit.styleTextField(searchField);
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                applyFilter();
            }
        });
        JPanel searchPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        searchPanel.setOpaque(false);
        JLabel searchLabel = new JLabel("搜索:");
        searchLabel.setFont(UiKit.LABEL_FONT);
        searchLabel.setForeground(UiKit.TEXT_SECONDARY);
        searchPanel.add(searchLabel);
        searchPanel.add(searchField);
        toolbar.add(searchPanel, BorderLayout.WEST);

        JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        tools.setOpaque(false);
        countLabel.setFont(UiKit.LABEL_FONT);
        countLabel.setForeground(UiKit.MUTED);
        refreshButton.addActionListener(e -> reload());
        openButton.addActionListener(e -> {
            if (directory != null) {
                UiKit.openDirectory(this, directory);
            }
        });
        tools.add(countLabel);
        tools.add(refreshButton);
        tools.add(openButton);
        tools.add(toggleButton);
        tools.add(deleteButton);
        toolbar.add(tools, BorderLayout.EAST);

        north.add(dirLabel);
        north.add(Box.createVerticalStrut(4));
        north.add(toolbar);
        add(north, BorderLayout.NORTH);

        fileList.setFont(UiKit.LABEL_FONT);
        fileList.setBackground(UiKit.CARD_BG);
        fileList.setForeground(UiKit.TEXT);
        fileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        fileList.setSelectionBackground(UiKit.PRIMARY_PALE);
        fileList.setSelectionForeground(UiKit.PRIMARY_DARK);
        fileList.setFixedCellHeight(62);
        fileList.setCellRenderer(new EntryCellRenderer());
        fileList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateSelection();
            }
        });
        fileList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    toggleSelected();
                }
            }
        });
        fileList.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "version-files-delete");
        fileList.getActionMap().put("version-files-delete", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                deleteSelected();
            }
        });

        JScrollPane scroll = new JScrollPane(fileList);
        scroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        // 滚到哪里翻译到哪里：只对可见行查中文名，避免一次打几百个请求
        scroll.getViewport().addChangeListener(e -> translateVisibleTitles());
        add(scroll, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(0, 4));
        south.setOpaque(false);

        JPanel info = new JPanel();
        info.setOpaque(false);
        info.setLayout(new BoxLayout(info, BoxLayout.Y_AXIS));
        detailLabel.setFont(UiKit.SMALL_FONT);
        detailLabel.setForeground(UiKit.TEXT);
        statusLabel.setFont(UiKit.SMALL_FONT);
        statusLabel.setForeground(UiKit.MUTED);
        detailLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        statusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        info.add(detailLabel);
        info.add(Box.createVerticalStrut(3));
        info.add(statusLabel);
        south.add(info, BorderLayout.CENTER);

        toggleButton.setEnabled(false);
        toggleButton.addActionListener(e -> toggleSelected());
        deleteButton.setEnabled(false);
        deleteButton.addActionListener(e -> deleteSelected());
        add(south, BorderLayout.SOUTH);

        updateSelection();
    }

    /** 取（或缓存）条目的 34px 图标。 */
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

    /** 当前显示的目录，供测试与外部判断用。 */
    public Path directory() {
        return directory;
    }

    /** 切换当前版本对应的目录；传 null 表示没有选中版本。 */
    public void setDirectory(Path dir) {
        if (dir == null) {
            directory = null;
            loadToken++;
            allEntries = List.of();
            metas = new java.util.concurrent.ConcurrentHashMap<>();
            listModel.clear();
            dirLabel.setText(" ");
            countLabel.setText(" ");
            statusLabel.setText("请先在左侧选择一个版本");
            updateSelection();
            return;
        }
        if (dir.equals(directory)) {
            return;
        }
        directory = dir;
        dirLabel.setText("目录: " + dir);
        dirLabel.setToolTipText(dir.toString());
        reload();
    }

    private void reload() {
        if (directory == null) {
            return;
        }
        reload("");
    }

    private void reload(String note) {
        if (directory == null) {
            return;
        }
        final long token = ++loadToken;
        final Path target = directory;
        statusLabel.setText("正在扫描 " + kind + " ...");
        Async.supplyThen(() -> VersionFiles.list(target, includeDirectories), entries -> {
            if (token != loadToken) {
                return;
            }
            allEntries = entries;
            applyFilter();
            loadMeta(token, entries);
            if (note != null && !note.isBlank()) {
                statusLabel.setText(note);
            } else if (entries.isEmpty()) {
                statusLabel.setText(emptyHint);
            } else {
                statusLabel.setText(" ");
            }
        }, error -> {
            if (token == loadToken) {
                statusLabel.setText("扫描失败: " + error.getMessage());
            }
        });
    }

    /** 先拿缓存，再并行读文件补全图标与简介，最后统一异步翻译。 */
    private void loadMeta(long token, List<VersionFiles.Entry> entries) {
        Map<String, LocalItemMeta> fresh = new java.util.concurrent.ConcurrentHashMap<>();
        List<VersionFiles.Entry> pending = new ArrayList<>();
        List<LocalItemMeta> ready = new ArrayList<>();
        for (VersionFiles.Entry entry : entries) {
            String key = cacheKey(entry);
            LocalItemMeta meta = LocalItemMeta.peek(key);
            if (meta != null) {
                fresh.put(key, meta);
                ready.add(meta);
            } else {
                pending.add(entry);
            }
        }
        metas = fresh;
        if (!pending.isEmpty()) {
            Async.run(() -> {
                List<LocalItemMeta> loaded = java.util.Collections.synchronizedList(new ArrayList<>());
                java.util.concurrent.atomic.AtomicInteger done =
                        new java.util.concurrent.atomic.AtomicInteger();
                java.util.concurrent.CountDownLatch latch =
                        new java.util.concurrent.CountDownLatch(pending.size());
                for (VersionFiles.Entry entry : pending) {
                    META_LOADERS.submit(() -> {
                        try {
                            LocalItemMeta meta = LocalItemMeta.load(cacheKey(entry), entry.path(),
                                    metaKind, entry.directory());
                            if (meta != null) {
                                loaded.add(meta);
                                // 每读完 10 个刷新一次，用户能逐步看到图标与名称
                                if (done.incrementAndGet() % 10 == 0) {
                                    Async.onEdt(() -> {
                                        if (token == loadToken) {
                                            fileList.repaint();
                                        }
                                    });
                                }
                            }
                        } finally {
                            latch.countDown();
                        }
                    });
                }
                try {
                    latch.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                List<LocalItemMeta> snapshot;
                synchronized (loaded) {
                    snapshot = new ArrayList<>(loaded);
                }
                Async.onEdt(() -> {
                    if (token != loadToken) {
                        return;
                    }
                    for (LocalItemMeta meta : snapshot) {
                        metas.put(meta.cacheKey, meta);
                    }
                    fileList.repaint();
                    updateSelection();
                    // 首屏先翻一页，之后的滚动再按可见行补
                    LocalItemTranslation.translateTitlesAsync(
                            snapshot.subList(0, Math.min(30, snapshot.size())), () -> {
                                if (token == loadToken) {
                                    fileList.repaint();
                                    updateSelection();
                                }
                            });
                    translateVisibleTitles();
                });
            });
        }
        if (!ready.isEmpty()) {
            translateVisibleTitles();
        }
    }

    /** 给当前可见的行补中文名。 */
    private void translateVisibleTitles() {
        int first = fileList.getFirstVisibleIndex();
        int last = fileList.getLastVisibleIndex();
        if (first < 0 || last < first) {
            return;
        }
        List<LocalItemMeta> visible = new ArrayList<>();
        for (int i = first; i <= last && i < listModel.getSize(); i++) {
            LocalItemMeta meta = metaFor(listModel.get(i));
            if (meta != null) {
                visible.add(meta);
            }
        }
        LocalItemTranslation.translateTitlesAsync(visible, () -> {
            fileList.repaint();
            updateSelection();
        });
    }

    private String cacheKey(VersionFiles.Entry entry) {
        return LocalItemMeta.key(entry.path(), metaKind, entry.modifiedAt(), entry.size());
    }

    private LocalItemMeta metaFor(VersionFiles.Entry entry) {
        return entry == null ? null : metas.get(cacheKey(entry));
    }

    private void applyFilter() {
        String query = searchField.getText().trim().toLowerCase(Locale.ROOT);
        listModel.clear();
        int enabled = 0;
        int disabled = 0;
        for (VersionFiles.Entry entry : allEntries) {
            if (entry.enabled()) {
                enabled++;
            } else {
                disabled++;
            }
            if (!query.isEmpty() && !matches(entry, query)) {
                continue;
            }
            listModel.addElement(entry);
        }
        countLabel.setText("共 " + allEntries.size() + " 个 · 启用 " + enabled + " / 禁用 " + disabled);
        updateSelection();
    }

    /** 文件名、解析出的名称、中文名都参与搜索。 */
    private boolean matches(VersionFiles.Entry entry, String query) {
        if (entry.fileName().toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        LocalItemMeta meta = metaFor(entry);
        if (meta == null) {
            return false;
        }
        return meta.name.toLowerCase(Locale.ROOT).contains(query)
                || meta.displayTitle().toLowerCase(Locale.ROOT).contains(query);
    }

    private void updateSelection() {
        VersionFiles.Entry entry = fileList.getSelectedValue();
        boolean has = entry != null;
        toggleButton.setEnabled(has);
        deleteButton.setEnabled(has);
        toggleButton.setText(!has ? "启用 / 禁用" : (entry.enabled() ? "禁用所选" : "启用所选"));
        if (!has) {
            detailLabel.setText(" ");
            return;
        }
        LocalItemMeta meta = metaFor(entry);
        String name = meta == null ? entry.displayName() : meta.displayTitle();
        detailLabel.setText(name + "　·　"
                + (entry.directory() ? "文件夹" : UiKit.formatSize(entry.size()))
                + "　·　" + (entry.enabled() ? "已启用" : "已禁用"));
        statusLabel.setText(entry.path().toString());
    }

    private void toggleSelected() {
        VersionFiles.Entry entry = fileList.getSelectedValue();
        if (entry == null) {
            return;
        }
        try {
            VersionFiles.toggle(entry);
            reload((entry.enabled() ? "已禁用: " : "已启用: ") + entry.displayName());
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "切换启用状态失败：\n" + e.getMessage(),
                    "操作失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void deleteSelected() {
        VersionFiles.Entry entry = fileList.getSelectedValue();
        if (entry == null) {
            return;
        }
        int choice = JOptionPane.showConfirmDialog(this,
                "确定删除「" + entry.displayName() + "」吗？\n文件: " + entry.fileName()
                        + "\n\n此操作不可撤销。",
                "删除" + kind, JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice != JOptionPane.YES_OPTION) {
            return;
        }
        final long token = loadToken;
        statusLabel.setText("正在删除 " + entry.fileName() + " ...");
        Async.run(() -> {
            try {
                VersionFiles.delete(entry);
                Async.onEdt(() -> {
                    if (token == loadToken) {
                        reload("已删除: " + entry.fileName());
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

    /**
     * 与下载页一致的列表行：左侧图标框，中间名称 + 简介，右侧状态与体积。
     */
    private final class EntryCellRenderer extends JPanel
            implements ListCellRenderer<VersionFiles.Entry> {

        private final JLabel iconLabel = new JLabel();
        private final JLabel titleLabel = new JLabel();
        private final JLabel descLabel = new JLabel();
        private final JLabel stateLabel = new JLabel();
        private final JLabel sizeLabel = new JLabel();

        private EntryCellRenderer() {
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
            stateLabel.setFont(UiKit.TINY_FONT);
            sizeLabel.setFont(UiKit.TINY_FONT);

            JPanel textPanel = new JPanel();
            textPanel.setOpaque(false);
            textPanel.setLayout(new BoxLayout(textPanel, BoxLayout.Y_AXIS));
            textPanel.add(titleLabel);
            textPanel.add(Box.createVerticalStrut(2));
            textPanel.add(descLabel);

            JPanel rightPanel = new JPanel();
            rightPanel.setOpaque(false);
            rightPanel.setLayout(new BoxLayout(rightPanel, BoxLayout.Y_AXIS));
            stateLabel.setAlignmentX(Component.RIGHT_ALIGNMENT);
            sizeLabel.setAlignmentX(Component.RIGHT_ALIGNMENT);
            rightPanel.add(stateLabel);
            rightPanel.add(Box.createVerticalStrut(2));
            rightPanel.add(sizeLabel);

            add(iconBox, BorderLayout.WEST);
            add(textPanel, BorderLayout.CENTER);
            add(rightPanel, BorderLayout.EAST);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends VersionFiles.Entry> list,
                                                      VersionFiles.Entry entry, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            LocalItemMeta meta = metaFor(entry);
            if (meta != null && meta.iconSource != null) {
                iconLabel.setIcon(scaledIcon(meta));
            } else {
                iconLabel.setIcon(UiKit.fallbackIcon("/pack.png", 34, 8));
            }

            String title = meta == null ? entry.displayName() : meta.displayTitle();
            String alt = meta == null ? "" : meta.altTitle();
            titleLabel.setText(alt.isEmpty() ? title : title + "  " + alt);
            titleLabel.setToolTipText(entry.fileName());

            descLabel.setText(meta == null ? "正在读取…" : meta.shortDescription());
            descLabel.setToolTipText(meta == null ? null : meta.displayDescription());

            stateLabel.setText(entry.enabled() ? "启用中" : "已禁用");
            sizeLabel.setText(entry.directory() ? "文件夹" : UiKit.formatSize(entry.size()));

            setBackground(isSelected ? UiKit.PRIMARY_PALE : UiKit.CARD_BG);
            titleLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK
                    : (entry.enabled() ? UiKit.TEXT : UiKit.MUTED));
            descLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.TEXT_SECONDARY);
            stateLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK
                    : (entry.enabled() ? UiKit.SUCCESS : UiKit.MUTED));
            sizeLabel.setForeground(isSelected ? UiKit.PRIMARY_DARK : UiKit.MUTED);
            return this;
        }
    }
}
