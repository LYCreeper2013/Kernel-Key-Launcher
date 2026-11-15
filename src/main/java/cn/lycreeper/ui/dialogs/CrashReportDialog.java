package cn.lycreeper.ui.dialogs;

import cn.lycreeper.launch.CrashReport;
import cn.lycreeper.ui.UiKit;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;

/**
 * 游戏异常退出后的崩溃报告查看器。
 *
 * <p>只展示 {@link CrashReport} 提取到的原因和日志开头，避免把几万行
 * 日志直接糊到界面上；需要完整内容时可以一键打开报告文件。</p>
 */
public class CrashReportDialog extends JDialog {

    private final CrashReport.Report report;

    public CrashReportDialog(Window owner, CrashReport.Report report) {
        super(owner, "游戏崩溃报告", ModalityType.APPLICATION_MODAL);
        this.report = report;

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(780, 570);
        setLocationRelativeTo(owner);
        setContentPane(buildContent());
    }

    private JPanel buildContent() {
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(UiKit.BG);
        root.setBorder(new EmptyBorder(16, 18, 14, 18));

        JPanel header = UiKit.pageHeader("游戏崩溃了", report.kind() + " · " + report.file(), UiKit.DANGER);
        root.add(header, BorderLayout.NORTH);

        JPanel center = new JPanel();
        center.setOpaque(false);
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));

        JLabel reasonLabel = new JLabel("崩溃原因");
        reasonLabel.setFont(UiKit.BOLD_FONT);
        reasonLabel.setForeground(UiKit.TEXT);
        reasonLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        center.add(reasonLabel);
        center.add(Box.createVerticalStrut(4));

        JTextArea reasonArea = new JTextArea(report.description());
        reasonArea.setEditable(false);
        reasonArea.setLineWrap(true);
        reasonArea.setWrapStyleWord(true);
        reasonArea.setFont(UiKit.LABEL_FONT);
        reasonArea.setForeground(UiKit.TEXT_SECONDARY);
        reasonArea.setBackground(UiKit.SURFACE_SOFT);
        reasonArea.setBorder(new EmptyBorder(8, 10, 8, 10));
        reasonArea.setRows(3);
        JScrollPane reasonScroll = new JScrollPane(reasonArea);
        reasonScroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        reasonScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER_STRONG));
        reasonScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 110));
        center.add(reasonScroll);
        center.add(Box.createVerticalStrut(12));

        JLabel previewLabel = new JLabel("报告摘要");
        previewLabel.setFont(UiKit.BOLD_FONT);
        previewLabel.setForeground(UiKit.TEXT);
        previewLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        center.add(previewLabel);
        center.add(Box.createVerticalStrut(4));

        JTextArea previewArea = new JTextArea(report.preview());
        previewArea.setEditable(false);
        previewArea.setFont(UiKit.MONO_FONT);
        previewArea.setBackground(Color.WHITE);
        previewArea.setForeground(UiKit.TEXT);
        previewArea.setCaretPosition(0);
        JScrollPane previewScroll = new JScrollPane(previewArea);
        previewScroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        previewScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        center.add(previewScroll);

        root.add(center, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);

        JButton copyButton = UiKit.button("复制摘要", UiKit.NEUTRAL, Color.WHITE);
        copyButton.addActionListener(e -> {
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(report.copyText()), null);
            copyButton.setText("已复制");
        });
        JButton openButton = UiKit.button("打开报告文件", UiKit.PRIMARY, Color.WHITE);
        openButton.addActionListener(e -> openReport());
        JButton closeButton = UiKit.button("关闭", UiKit.DARK, Color.WHITE);
        closeButton.addActionListener(e -> dispose());

        buttons.add(copyButton);
        buttons.add(openButton);
        buttons.add(closeButton);
        root.add(buttons, BorderLayout.SOUTH);
        return root;
    }

    private void openReport() {
        try {
            if (!Desktop.isDesktopSupported()) {
                throw new IOException("当前系统不支持打开文件");
            }
            Desktop.getDesktop().open(report.file().toFile());
        } catch (IOException | UnsupportedOperationException e) {
            JOptionPane.showMessageDialog(this,
                    "无法打开报告文件：\n" + report.file() + "\n\n" + e.getMessage(),
                    "打开失败", JOptionPane.WARNING_MESSAGE);
        }
    }
}
