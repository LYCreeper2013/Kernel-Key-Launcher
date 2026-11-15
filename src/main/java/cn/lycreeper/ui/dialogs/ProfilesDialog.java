package cn.lycreeper.ui.dialogs;

import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.ui.UiKit;
import cn.lycreeper.util.LaunchProfile;
import cn.lycreeper.util.LaunchProfileManager;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.List;

/**
 * 启动配置文件管理对话框。
 *
 * <p>列出所有已保存的配置，支持新建、编辑、复制、删除、设为默认，
 * 并可将选中配置应用到当前启动器设置。内置的“默认配置”不可删除。
 * 双击配置即可编辑。</p>
 */
public class ProfilesDialog extends JDialog {

    private final LaunchProfileManager manager = LaunchProfileManager.get();
    private final LauncherConfig config;
    private final DefaultListModel<LaunchProfile> listModel = new DefaultListModel<>();
    private final JList<LaunchProfile> profileList = new JList<>(listModel);

    private final JButton newButton = UiKit.button("新建配置", UiKit.PRIMARY, Color.WHITE);
    private final JButton editButton = UiKit.button("编辑", UiKit.NEUTRAL, Color.WHITE);
    private final JButton copyButton = UiKit.button("复制", UiKit.NEUTRAL, Color.WHITE);
    private final JButton deleteButton = UiKit.button("删除", UiKit.DANGER, Color.WHITE);
    private final JButton applyButton = UiKit.button("应用到当前", UiKit.SUCCESS, Color.WHITE);
    private final JButton closeButton = UiKit.button("关闭", UiKit.DARK, Color.WHITE);

    private final JLabel detailLabel = new JLabel(" ");

    public ProfilesDialog(Window owner, LauncherConfig config) {
        super(owner, "启动配置文件", ModalityType.APPLICATION_MODAL);
        this.config = config;
        setSize(760, 520);
        setMinimumSize(new Dimension(640, 420));
        setLocationRelativeTo(owner);
        setContentPane(buildContent());

        loadProfiles();
        refreshButtons(null);

        profileList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                refreshButtons(profileList.getSelectedValue());
            }
        });
        profileList.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    editSelected();
                }
            }
        });

        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    private JPanel buildContent() {
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(UiKit.BG);
        root.setBorder(new EmptyBorder(0, 0, 0, 0));

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(UiKit.CARD_BG);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UiKit.BORDER),
                new EmptyBorder(12, 14, 12, 14)));
        header.add(UiKit.pageHeader("启动配置文件",
                "为不同版本/模组组合保存独立启动设置，快速切换无需反复修改",
                UiKit.PRIMARY_DARK), BorderLayout.WEST);
        root.add(header, BorderLayout.NORTH);

        // 左侧列表
        JPanel listPanel = new JPanel(new BorderLayout(0, 6));
        listPanel.setBackground(UiKit.CARD_BG);
        listPanel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UiKit.BORDER),
                new EmptyBorder(10, 10, 10, 10)));

        profileList.setFont(UiKit.LABEL_FONT);
        profileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        profileList.setFixedCellHeight(UiKit.ROW_HEIGHT);
        profileList.setCellRenderer(new ProfileCellRenderer());
        JScrollPane scroll = new JScrollPane(profileList);
        scroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        listPanel.add(scroll, BorderLayout.CENTER);

        detailLabel.setFont(UiKit.SMALL_FONT);
        detailLabel.setForeground(UiKit.MUTED);
        detailLabel.setBorder(new EmptyBorder(6, 10, 6, 10));
        listPanel.add(detailLabel, BorderLayout.SOUTH);

        // 中间操作按钮
        JPanel actions = new JPanel();
        actions.setOpaque(false);
        actions.setLayout(new BoxLayout(actions, BoxLayout.Y_AXIS));
        actions.setAlignmentY(Component.CENTER_ALIGNMENT);

        newButton.setAlignmentX(Component.CENTER_ALIGNMENT);
        newButton.setMaximumSize(new Dimension(120, 36));
        newButton.addActionListener(e -> newProfile());
        actions.add(newButton);
        actions.add(Box.createVerticalStrut(8));

        editButton.setAlignmentX(Component.CENTER_ALIGNMENT);
        editButton.setMaximumSize(new Dimension(80, 30));
        editButton.addActionListener(e -> editSelected());
        actions.add(editButton);
        actions.add(Box.createVerticalStrut(6));

        copyButton.setAlignmentX(Component.CENTER_ALIGNMENT);
        copyButton.setMaximumSize(new Dimension(80, 30));
        copyButton.addActionListener(e -> copySelected());
        actions.add(copyButton);
        actions.add(Box.createVerticalStrut(6));

        deleteButton.setAlignmentX(Component.CENTER_ALIGNMENT);
        deleteButton.setMaximumSize(new Dimension(80, 30));
        deleteButton.addActionListener(e -> deleteSelected());
        actions.add(deleteButton);
        actions.add(Box.createVerticalStrut(16));

        applyButton.setAlignmentX(Component.CENTER_ALIGNMENT);
        applyButton.setMaximumSize(new Dimension(120, 36));
        applyButton.addActionListener(e -> applySelected(config));
        actions.add(applyButton);

        JPanel center = new JPanel(new BorderLayout());
        center.setOpaque(false);
        center.setBorder(new EmptyBorder(0, 0, 0, 8));
        center.add(actions, BorderLayout.CENTER);

        // 将左侧列表和中间按钮放在同一行
        JPanel body = new JPanel(new BorderLayout(10, 0));
        body.setOpaque(false);
        body.setBorder(new EmptyBorder(12, 14, 12, 14));
        body.add(listPanel, BorderLayout.CENTER);
        body.add(center, BorderLayout.EAST);

        root.add(body, BorderLayout.CENTER);

        // 底部按钮
        JPanel footer = new JPanel(new BorderLayout());
        footer.setBackground(UiKit.CARD_BG);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, UiKit.BORDER),
                new EmptyBorder(10, 14, 10, 14)));

        closeButton.addActionListener(e -> dispose());
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);
        right.add(closeButton);
        footer.add(right, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);

        return root;
    }

    private void loadProfiles() {
        listModel.clear();
        for (LaunchProfile p : manager.all()) {
            listModel.addElement(p);
        }
    }

    private void refreshButtons(LaunchProfile selected) {
        boolean has = selected != null;
        editButton.setEnabled(has);
        copyButton.setEnabled(has);
        deleteButton.setEnabled(has && !selected.builtin);
        applyButton.setEnabled(has);
        if (selected != null) {
            String mem = selected.minMemoryMb + "~" + selected.maxMemoryMb + " MB";
            String extra = "，JVM: " + selected.extraJvmArgs + "，游戏: " + selected.extraGameArgs;
            detailLabel.setText(selected.name + " · " + mem + extra);
        } else {
            detailLabel.setText(" ");
        }
    }

    private void newProfile() {
        List<String> versions = listVersions();
        ProfileEditDialog dlg = new ProfileEditDialog(this, versions, null);
        dlg.setVisible(true);
        LaunchProfile created = dlg.saveAndGet();
        if (created != null) {
            loadProfiles();
        }
    }

    private void editSelected() {
        LaunchProfile selected = profileList.getSelectedValue();
        if (selected == null) {
            return;
        }
        List<String> versions = listVersions();
        ProfileEditDialog dlg = new ProfileEditDialog(this, versions, selected);
        dlg.setVisible(true);
        LaunchProfile updated = dlg.saveAndGet();
        if (updated != null) {
            loadProfiles();
        }
    }

    private void copySelected() {
        LaunchProfile selected = profileList.getSelectedValue();
        if (selected == null) {
            return;
        }
        try {
            manager.copy(selected.id);
            loadProfiles();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "复制失败：" + e.getMessage(),
                    "操作失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void deleteSelected() {
        LaunchProfile selected = profileList.getSelectedValue();
        if (selected == null) {
            return;
        }
        int choice = JOptionPane.showConfirmDialog(this,
                "确定删除配置「" + selected.name + "」吗？\\n此操作不可撤销。",
                "删除配置", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            manager.delete(selected.id);
            loadProfiles();
            refreshButtons(null);
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "删除失败：" + e.getMessage(),
                    "操作失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void applySelected(LauncherConfig config) {
        LaunchProfile selected = profileList.getSelectedValue();
        if (selected == null) {
            return;
        }
        config.applyProfile(selected);
        config.setActiveProfileId(selected.id);
        try {
            config.save();
        } catch (RuntimeException e) {
            JOptionPane.showMessageDialog(this, "保存失败：" + e.getMessage(),
                    "保存失败", JOptionPane.ERROR_MESSAGE);
            return;
        }
        JOptionPane.showMessageDialog(this,
                "已将配置 \"" + selected.name + "\" 应用到当前启动设置。",
                "应用成功", JOptionPane.INFORMATION_MESSAGE);
    }

    /** 列出已安装的版本 ID，供编辑对话框下拉框使用。 */
    private List<String> listVersions() {
        try {
            java.util.List<cn.lycreeper.version.VersionManager.InstalledVersion> vs =
                    new cn.lycreeper.version.VersionManager(
                            cn.lycreeper.core.LauncherPaths.defaultGameDir()).list();
            java.util.List<String> ids = new java.util.ArrayList<>();
            for (cn.lycreeper.version.VersionManager.InstalledVersion v : vs) {
                ids.add(v.id);
            }
            return ids;
        } catch (Exception ignored) {
            return java.util.List.of();
        }
    }

    /** 列表单元格：显示名称、版本、内存。 */
    private static final class ProfileCellRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof LaunchProfile p) {
                String text = p.name;
                if (p.builtin) {
                    text = "★ " + text;
                }
                setText(text);
                if (!isSelected) {
                    setForeground(UiKit.TEXT);
                }
            }
            setBorder(new EmptyBorder(4, 8, 4, 8));
            return this;
        }
    }
}
