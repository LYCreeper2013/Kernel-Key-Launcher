package cn.lycreeper.ui.dialogs;

import cn.lycreeper.core.Async;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.util.ModManager;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 模组管理对话框：查看 {@code mods} 目录、启用 / 禁用 / 删除模组。
 *
 * <p>启用状态通过 {@code .disabled} 后缀切换，改完下次启动游戏生效；
 * 这里不解析模组元数据，避免不同加载器的描述文件格式差异。</p>
 */
public class ModManagerDialog extends JDialog {

    private final Path modsDir;
    private final DefaultListModel<ModManager.ModFile> listModel = new DefaultListModel<>();
    private final JList<ModManager.ModFile> modList = new JList<>(listModel);
    private final JTextField searchField = new JTextField(16);
    private final JLabel countLabel = new JLabel("正在扫描...");
    private final JLabel detailLabel = new JLabel(" ");
    private final JLabel statusLabel = new JLabel(" ");
    private final JButton toggleButton = UiKit.button("启用 / 禁用", UiKit.PRIMARY, Color.WHITE);
    private final JButton deleteButton = UiKit.button("删除", UiKit.DANGER, Color.WHITE);

    private List<ModManager.ModFile> allMods = List.of();

    public ModManagerDialog(Window owner, Path gameDir) {
        super(owner, "模组管理", ModalityType.APPLICATION_MODAL);
        this.modsDir = ModManager.modsDir(gameDir);

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(820, 560);
        setLocationRelativeTo(owner);
        setContentPane(buildContent());
        installEscapeToClose();

        refresh("");
    }

    private JPanel buildContent() {
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(UiKit.BG);
        root.setBorder(new EmptyBorder(16, 18, 14, 18));

        JPanel header = UiKit.pageHeader("模组管理", "目录: " + modsDir + "（启用/禁用会重命名文件，游戏下次启动时生效）", UiKit.PRIMARY_DARK);
        root.add(header, BorderLayout.NORTH);

        JPanel center = new JPanel(new BorderLayout(0, 8));
        center.setOpaque(false);

        JPanel toolbar = new JPanel(new BorderLayout(10, 0));
        toolbar.setOpaque(false);

        JPanel searchPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        searchPanel.setOpaque(false);
        JLabel searchLabel = new JLabel("搜索:");
        searchLabel.setFont(UiKit.LABEL_FONT);
        searchField.setFont(UiKit.LABEL_FONT);
        searchField.setPreferredSize(new Dimension(220, 28));
        searchField.setToolTipText("按文件名过滤，例如 sodium / fabric");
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
        searchPanel.add(searchLabel);
        searchPanel.add(searchField);
        toolbar.add(searchPanel, BorderLayout.WEST);

        JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        tools.setOpaque(false);
        countLabel.setFont(UiKit.LABEL_FONT);
        countLabel.setForeground(UiKit.MUTED);
        tools.add(countLabel);

        JButton refreshButton = UiKit.smallButton("刷新", UiKit.NEUTRAL);
        refreshButton.addActionListener(e -> refresh(""));
        JButton openButton = UiKit.smallButton("打开 mods 目录", UiKit.DARK);
        openButton.addActionListener(e -> UiKit.openDirectory(this, modsDir));
        tools.add(refreshButton);
        tools.add(openButton);
        toolbar.add(tools, BorderLayout.EAST);

        center.add(toolbar, BorderLayout.NORTH);

        modList.setFont(UiKit.LABEL_FONT);
        modList.setBackground(Color.WHITE);
        modList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        modList.setSelectionBackground(UiKit.PRIMARY_PALE);
        modList.setSelectionForeground(UiKit.PRIMARY_DARK);
        modList.setFixedCellHeight(30);
        modList.setCellRenderer(new ModCellRenderer());
        modList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateSelection();
            }
        });
        modList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    toggleSelected();
                }
            }
        });

        JScrollPane scrollPane = new JScrollPane(modList);
        scrollPane.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        center.add(scrollPane, BorderLayout.CENTER);

        root.add(center, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(0, 8));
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

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        toggleButton.setEnabled(false);
        toggleButton.addActionListener(e -> toggleSelected());
        deleteButton.setEnabled(false);
        deleteButton.addActionListener(e -> deleteSelected());
        JButton closeButton = UiKit.button("关闭", UiKit.DARK, Color.WHITE);
        closeButton.addActionListener(e -> dispose());
        buttons.add(toggleButton);
        buttons.add(deleteButton);
        buttons.add(closeButton);
        south.add(buttons, BorderLayout.EAST);

        root.add(south, BorderLayout.SOUTH);

        getRootPane().registerKeyboardAction(e -> deleteSelected(),
                KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        return root;
    }

    private void refresh(String keepStatus) {
        statusLabel.setText("正在扫描 mods 目录...");
        Async.supplyThen(() -> ModManager.list(modsDir), mods -> {
            allMods = mods;
            applyFilter();
            if (!keepStatus.isBlank()) {
                statusLabel.setText(keepStatus);
            } else if (mods.isEmpty()) {
                statusLabel.setText("mods 目录为空：把 .jar 放进该目录后点「刷新」即可看到");
            } else {
                statusLabel.setText(" ");
            }
        }, error -> statusLabel.setText("扫描失败: " + error.getMessage()));
    }

    private void applyFilter() {
        String query = searchField.getText().trim().toLowerCase(Locale.ROOT);
        listModel.clear();
        int enabled = 0;
        int disabled = 0;
        for (ModManager.ModFile mod : allMods) {
            if (mod.enabled()) {
                enabled++;
            } else {
                disabled++;
            }
            if (!query.isEmpty() && !mod.fileName().toLowerCase(Locale.ROOT).contains(query)) {
                continue;
            }
            listModel.addElement(mod);
        }
        countLabel.setText("共 " + allMods.size() + " 个 · 启用 " + enabled + " / 禁用 " + disabled);
        updateSelection();
    }

    private void updateSelection() {
        ModManager.ModFile selected = modList.getSelectedValue();
        if (selected == null) {
            toggleButton.setEnabled(false);
            deleteButton.setEnabled(false);
            toggleButton.setText("启用 / 禁用");
            detailLabel.setText(" ");
            return;
        }
        toggleButton.setEnabled(true);
        deleteButton.setEnabled(true);
        toggleButton.setText(selected.enabled() ? "禁用所选" : "启用所选");
        String modified = new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date(selected.modifiedAt()));
        detailLabel.setText(selected.path().toString() + "　·　" + UiKit.formatSize(selected.size()) + "　·　" + modified);
    }

    private void toggleSelected() {
        ModManager.ModFile mod = modList.getSelectedValue();
        if (mod == null) {
            return;
        }
        try {
            ModManager.toggle(mod);
            refresh((mod.enabled() ? "已禁用: " : "已启用: ") + mod.fileName());
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "切换启用状态失败：\n" + e.getMessage(),
                    "操作失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void deleteSelected() {
        ModManager.ModFile mod = modList.getSelectedValue();
        if (mod == null) {
            return;
        }
        int choice = JOptionPane.showConfirmDialog(this,
                "确定删除模组「" + mod.displayName() + "」吗？\n文件: " + mod.fileName() + "\n\n此操作不可撤销。",
                "删除模组", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            ModManager.delete(mod);
            refresh("已删除: " + mod.fileName());
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "删除失败：\n" + e.getMessage(),
                    "操作失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void installEscapeToClose() {
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    /** 列表单元格：启用状态 + 名称 + 大小。 */
    private static final class ModCellRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof ModManager.ModFile mod) {
                setText((mod.enabled() ? "[启用] " : "[禁用] ") + mod.displayName()
                        + "　·　" + UiKit.formatSize(mod.size()));
                if (!isSelected) {
                    setForeground(mod.enabled() ? UiKit.TEXT : UiKit.MUTED);
                }
            }
            setBorder(new EmptyBorder(3, 8, 3, 8));
            return this;
        }
    }
}
