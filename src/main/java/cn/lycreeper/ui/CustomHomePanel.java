package cn.lycreeper.ui;

import cn.lycreeper.core.Async;
import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.util.HeadService;
import cn.lycreeper.version.VersionManifest;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.border.MatteBorder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagLayout;
import java.awt.Image;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.net.URI;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * 自定义主页：把一个 XML 布局文件渲染成右栏面板。
 *
 * <p>支持的标签（别名写在括号里）：</p>
 * <ul>
 *   <li>布局：panel（column/vbox）、row（hbox）、card、center、space、divider</li>
 *   <li>文字：text（label）、heading、subtitle、code、quote、html、pill（badge）、kbd</li>
 *   <li>媒体：image、imageUrl、avatar、icon</li>
 *   <li>交互：button、link、action、input、checkbox、combo、progress、log</li>
 *   <li>数据：clock、memory、version</li>
 * </ul>
 *
 * <p>image 的相对路径按布局文件所在目录解析；log 会插入启动页原来的日志区；
 * checkbox / input 可以用 bind 绑定到启动器配置项。</p>
 */
public final class CustomHomePanel extends JPanel {

    /** 渲染时的上下文，省得每个方法都拖一长串参数 */
    private static final class Ctx {
        private final Path baseDir;
        private final Component log;
        private final Consumer<String> navigate;
        private final List<String> warnings = new ArrayList<>();
        private final List<Runnable> tickers = new ArrayList<>();

        private Ctx(Path baseDir, Component log, Consumer<String> navigate) {
            this.baseDir = baseDir;
            this.log = log;
            this.navigate = navigate;
        }
    }

    private CustomHomePanel() {
    }

    /** 兼容旧调用 */
    public static JPanel build(Path file, Component log, Consumer<String> warn) {
        return build(file, log, warn, null);
    }

    /**
     * 渲染布局文件。
     *
     * @param file     布局文件
     * @param log      可以嵌进来的日志组件，可为 null
     * @param warn     出错时的提示出口，可为 null
     * @param navigate 页面跳转回调（action 元素用），可为 null
     */
    public static JPanel build(Path file, Component log, Consumer<String> warn,
                               Consumer<String> navigate) {
        JPanel root = column();
        if (file == null || !java.nio.file.Files.isRegularFile(file)) {
            root.add(errorLabel("自定义主页文件不存在：" + file));
            return root;
        }
        Document document;
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setExpandEntityReferences(false);
            javax.xml.parsers.DocumentBuilder builder = factory.newDocumentBuilder();
            // 默认解析器会把错误直接打到标准错误，这里自己接管
            builder.setErrorHandler(new org.xml.sax.ErrorHandler() {
                @Override
                public void warning(org.xml.sax.SAXParseException e) {
                }

                @Override
                public void error(org.xml.sax.SAXParseException e) throws org.xml.sax.SAXException {
                    throw e;
                }

                @Override
                public void fatalError(org.xml.sax.SAXParseException e)
                        throws org.xml.sax.SAXException {
                    throw e;
                }
            });
            document = builder.parse(file.toFile());
        } catch (Exception e) {
            if (warn != null) {
                warn.accept("自定义主页解析失败: " + e.getMessage());
            }
            root.add(errorLabel("布局解析失败：" + e.getMessage()));
            return root;
        }

        Element rootElement = document.getDocumentElement();
        if (rootElement == null) {
            root.add(errorLabel("布局文件是空的"));
            return root;
        }

        Ctx ctx = new Ctx(file.toAbsolutePath().getParent(), log, navigate);
        for (Element child : children(rootElement)) {
            JComponent component = render(child, ctx);
            if (component != null) {
                root.add(component);
            }
        }

        if (!ctx.tickers.isEmpty()) {
            javax.swing.Timer timer = new javax.swing.Timer(1000,
                    e -> ctx.tickers.forEach(Runnable::run));
            timer.setCoalesce(true);
            timer.start();
        }
        if (!ctx.warnings.isEmpty() && warn != null) {
            warn.accept("自定义主页有 " + ctx.warnings.size() + " 处元素没渲染出来");
        }
        if (root.getComponentCount() == 0) {
            root.add(errorLabel("布局里没有可显示的元素"));
        }
        return root;
    }

    /** 生成一份示例布局，写回文件 */
    public static String template() {
        return cn.lycreeper.util.KernelAssets.sampleHomeText();
    }

    // ==================== 元素分发 ====================

    private static JComponent render(Element element, Ctx ctx) {
        String tag = element.getTagName().toLowerCase(Locale.ROOT);
        return switch (tag) {
            case "panel", "column", "vbox" -> box(element, ctx, BoxLayout.Y_AXIS);
            case "row", "hbox" -> box(element, ctx, BoxLayout.X_AXIS);
            case "card" -> card(element, ctx);
            case "center" -> center(element, ctx);
            case "space", "spacer" -> spacer(element);
            case "divider", "separator" -> divider();
            case "text", "label" -> text(element, 13, false);
            case "heading", "title" -> heading(element);
            case "subtitle", "muted" -> subtitle(element);
            case "code" -> code(element);
            case "quote", "blockquote" -> quote(element);
            case "html", "rich" -> html(element);
            case "pill", "badge", "tag" -> pill(element);
            case "kbd", "key" -> kbd(element);
            case "image", "img" -> image(element, ctx);
            case "imageurl", "remoteimage" -> remoteImage(element);
            case "avatar", "head", "skin" -> avatar(element);
            case "icon", "glyph" -> icon(element);
            case "button", "btn" -> button(element);
            case "link" -> link(element);
            case "action" -> action(element, ctx);
            case "input", "field" -> input(element);
            case "checkbox", "check", "toggle" -> checkbox(element);
            case "combo", "select", "dropdown" -> combo(element);
            case "progress", "bar" -> progress(element);
            case "log", "logs" -> logView(ctx);
            case "clock", "time" -> clock(ctx);
            case "memory", "mem" -> memory(ctx);
            case "version", "release" -> versionLabel(ctx);
            default -> {
                ctx.warnings.add("不认识的元素: " + tag);
                yield null;
            }
        };
    }

    // ==================== 容器 ====================

    private static JPanel column() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        return panel;
    }

    private static JComponent box(Element element, Ctx ctx, int axis) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, axis));
        panel.setOpaque(false);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        int pad = intAttr(element, "padding", 0);
        if (pad > 0) {
            panel.setBorder(new EmptyBorder(pad, pad, pad, pad));
        }
        if (axis == BoxLayout.Y_AXIS) {
            panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        }
        for (Element child : children(element)) {
            JComponent component = render(child, ctx);
            if (component == null) {
                continue;
            }
            if (axis == BoxLayout.X_AXIS) {
                component.setMaximumSize(component.getPreferredSize());
            }
            panel.add(component);
        }
        if (axis == BoxLayout.X_AXIS) {
            panel.add(Box.createHorizontalGlue());
            panel.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                    panel.getPreferredSize().height));
        }
        return panel;
    }

    private static JComponent card(Element element, Ctx ctx) {
        UiKit.RoundedPanel panel = new UiKit.RoundedPanel(UiKit.SURFACE_SOFT, 9,
                UiKit.BORDER, 1);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(new EmptyBorder(10, 12, 10, 12));
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        for (Element child : children(element)) {
            JComponent component = render(child, ctx);
            if (component != null) {
                panel.add(component);
            }
        }
        return panel;
    }

    private static JComponent center(Element element, Ctx ctx) {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setOpaque(false);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel inner = column();
        for (Element child : children(element)) {
            JComponent component = render(child, ctx);
            if (component != null) {
                inner.add(component);
            }
        }
        panel.add(inner);
        return panel;
    }

    private static JComponent spacer(Element element) {
        int width = intAttr(element, "width", 0);
        if (width > 0) {
            // 横向留白，给 row 用
            JComponent space = (JComponent) Box.createHorizontalStrut(width);
            space.setAlignmentY(Component.CENTER_ALIGNMENT);
            return space;
        }
        JComponent space = (JComponent) Box.createVerticalStrut(
                Math.max(0, intAttr(element, "height", 8)));
        space.setAlignmentX(Component.LEFT_ALIGNMENT);
        return space;
    }

    private static JComponent divider() {
        JPanel line = new JPanel();
        line.setOpaque(false);
        line.setLayout(new BorderLayout());
        line.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, UiKit.BORDER));
        line.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        return line;
    }

    // ==================== 文字 ====================

    private static JComponent text(Element element, int defaultSize, boolean boldDefault) {
        JLabel label = new JLabel(textOf(element));
        int size = intAttr(element, "size", defaultSize);
        boolean bold = boolAttr(element, "bold", boldDefault);
        label.setFont(UiKit.font(bold ? Font.BOLD : Font.PLAIN, size));
        label.setForeground(colorAttr(element, "color", UiKit.TEXT));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        if ("center".equalsIgnoreCase(element.getAttribute("align"))) {
            label.setHorizontalAlignment(SwingConstants.CENTER);
        }
        return label;
    }

    private static JComponent heading(Element element) {
        JLabel label = (JLabel) text(element, 18, true);
        return label;
    }

    private static JComponent subtitle(Element element) {
        JLabel label = new JLabel(textOf(element));
        label.setFont(UiKit.font(Font.PLAIN, intAttr(element, "size", 12)));
        label.setForeground(colorAttr(element, "color", UiKit.MUTED));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static JComponent code(Element element) {
        JLabel label = new JLabel(textOf(element));
        label.setFont(UiKit.monoFont(Font.PLAIN, intAttr(element, "size", 12)));
        label.setForeground(UiKit.TEXT_SECONDARY);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static JComponent quote(Element element) {
        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setOpaque(false);
        wrapper.setBorder(BorderFactory.createCompoundBorder(
                new MatteBorder(0, 3, 0, 0, UiKit.PRIMARY_LIGHT),
                new EmptyBorder(2, 10, 2, 0)));
        wrapper.setAlignmentX(Component.LEFT_ALIGNMENT);

        JTextArea area = new JTextArea(textOf(element));
        area.setEditable(false);
        area.setOpaque(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(UiKit.font(Font.PLAIN, intAttr(element, "size", 12)));
        area.setForeground(UiKit.TEXT_SECONDARY);
        wrapper.add(area, BorderLayout.CENTER);
        return wrapper;
    }

    private static JComponent html(Element element) {
        JLabel label = new JLabel("<html>" + textOf(element) + "</html>");
        label.setFont(UiKit.font(Font.PLAIN, intAttr(element, "size", 13)));
        label.setForeground(colorAttr(element, "color", UiKit.TEXT));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static JComponent pill(Element element) {
        Color color = colorAttr(element, "color", UiKit.PRIMARY_DARK);
        Color fill = colorAttr(element, "fill", UiKit.PRIMARY_PALE);
        JLabel label = UiKit.pill(textOf(element), color, fill);
        label.setFont(UiKit.font(Font.BOLD, intAttr(element, "size", 11)));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static JComponent kbd(Element element) {
        JLabel label = new JLabel(textOf(element));
        label.setFont(UiKit.monoFont(Font.PLAIN, intAttr(element, "size", 11)));
        label.setForeground(UiKit.TEXT);
        label.setBorder(BorderFactory.createCompoundBorder(
                new UiKit.RoundedBorder(UiKit.BORDER_STRONG, 5, 1),
                new EmptyBorder(2, 6, 2, 6)));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    // ==================== 媒体 ====================

    private static JComponent image(Element element, Ctx ctx) {
        String src = element.getAttribute("src");
        if (src == null || src.isBlank()) {
            ctx.warnings.add("image 缺 src");
            return null;
        }
        Path path;
        try {
            Path candidate = Path.of(src);
            path = candidate.isAbsolute() ? candidate : ctx.baseDir.resolve(candidate);
        } catch (RuntimeException e) {
            ctx.warnings.add("image 路径不对: " + src);
            return null;
        }
        BufferedImage loaded;
        try {
            loaded = ImageIO.read(path.toFile());
        } catch (Exception e) {
            ctx.warnings.add("image 读不出来: " + src);
            return null;
        }
        if (loaded == null) {
            ctx.warnings.add("image 不是图片: " + src);
            return null;
        }
        int width = intAttr(element, "width", loaded.getWidth());
        int height = intAttr(element, "height", loaded.getHeight());
        return imageLabel(loaded, width, height);
    }

    private static JComponent remoteImage(Element element) {
        String url = element.getAttribute("url");
        if (url == null || url.isBlank()) {
            url = element.getAttribute("src");
        }
        int size = intAttr(element, "size", 48);
        JLabel label = new JLabel();
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setIcon(UiKit.cachedRemoteIcon(url, size, intAttr(element, "arc", 8),
                "/pack.png", label));
        label.setMaximumSize(new Dimension(size, size));
        return label;
    }

    private static JComponent avatar(Element element) {
        String uuid = element.getAttribute("uuid");
        if (uuid == null || uuid.isBlank()) {
            uuid = element.getAttribute("name");
        }
        int size = intAttr(element, "size", 32);
        boolean overlay = boolAttr(element, "overlay", false);

        JLabel label = new JLabel();
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setMaximumSize(new Dimension(size, size));
        // 头像多取一倍源图，再由 UiKit 按屏幕缩放现算，高分屏下不发虚
        int fetchSize = Math.max(size * 2, 64);
        BufferedImage fallback = HeadService.getDefaultSteveHead(fetchSize);
        if (fallback != null) {
            label.setIcon(UiKit.hidpiIcon(fallback, size, size));
        }
        if (uuid != null && !uuid.isBlank()) {
            final String who = uuid.trim();
            HeadService.getHeadFrontAsync(who, fetchSize, overlay).thenAccept(head ->
                    SwingUtilities.invokeLater(() -> {
                        if (head != null) {
                            label.setIcon(UiKit.hidpiIcon(head, size, size));
                        }
                    }));
        }
        return label;
    }

    private static JComponent icon(Element element) {
        UiKit.NavGlyph glyph = parseGlyph(element.getAttribute("glyph"));
        JLabel label = new JLabel(UiKit.navIcon(glyph, intAttr(element, "size", 16)));
        label.setFont(UiKit.font(Font.PLAIN, 13));
        label.setForeground(colorAttr(element, "color", UiKit.TEXT_SECONDARY));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static UiKit.NavGlyph parseGlyph(String name) {
        String value = name == null ? "" : name.trim().toUpperCase(Locale.ROOT);
        return switch (value) {
            case "DOWNLOAD" -> UiKit.NavGlyph.DOWNLOAD;
            case "BOOK" -> UiKit.NavGlyph.BOOK;
            case "HEART" -> UiKit.NavGlyph.HEART;
            case "GEAR", "SETTINGS" -> UiKit.NavGlyph.GEAR;
            default -> UiKit.NavGlyph.PLAY;
        };
    }

    // ==================== 交互 ====================

    private static JComponent button(Element element) {
        String text = textOf(element);
        String href = element.getAttribute("href");
        JPanel row = rowWrapper();
        javax.swing.JButton button = href == null || href.isBlank()
                ? UiKit.smallSecondaryButton(text.isBlank() ? "按钮" : text)
                : UiKit.smallButton(text.isBlank() ? "按钮" : text, UiKit.PRIMARY);
        if (href != null && !href.isBlank()) {
            button.setToolTipText(href);
            button.addActionListener(e -> openLink(href));
        }
        if (boolAttr(element, "wide", false)) {
            row.add(button);
            row.add(Box.createHorizontalGlue());
        } else {
            row.add(button);
            row.add(Box.createHorizontalGlue());
        }
        return row;
    }

    private static JComponent link(Element element) {
        String href = element.getAttribute("href");
        JLabel label = new JLabel(textOf(element));
        label.setFont(UiKit.font(Font.PLAIN, intAttr(element, "size", 13)));
        label.setForeground(UiKit.PRIMARY_DARK);
        label.setCursor(new Cursor(Cursor.HAND_CURSOR));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setToolTipText(href);
        label.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (href != null && !href.isBlank()) {
                    openLink(href);
                }
            }
        });
        return label;
    }

    private static JComponent action(Element element, Ctx ctx) {
        String name = element.getAttribute("do");
        String text = textOf(element);
        if (text.isBlank()) {
            text = switch (name == null ? "" : name.toLowerCase(Locale.ROOT)) {
                case "settings" -> "打开设置";
                case "download" -> "打开下载";
                case "magazine" -> "打开杂志";
                case "thanks" -> "打开鸣谢";
                case "refresh" -> "刷新版本";
                case "folder" -> "打开 Kernel 文件夹";
                case "exit" -> "退出启动器";
                default -> "执行";
            };
        }
        JPanel row = rowWrapper();
        javax.swing.JButton button = UiKit.smallSecondaryButton(text);
        String actionName = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
        button.addActionListener(e -> runAction(actionName, ctx));
        row.add(button);
        row.add(Box.createHorizontalGlue());
        return row;
    }

    private static void runAction(String action, Ctx ctx) {
        switch (action) {
            case "settings", "download", "magazine", "thanks", "launch" -> {
                if (ctx.navigate != null) {
                    ctx.navigate.accept(action);
                }
            }
            case "refresh" -> VersionEvents.fireVersionsChanged();
            case "folder" -> openFolder(cn.lycreeper.util.KernelAssets.dir());
            case "exit" -> System.exit(0);
            default -> ctx.warnings.add("不认识的 action: " + action);
        }
    }

    private static JComponent input(Element element) {
        JTextField field = new JTextField(intAttr(element, "size", 16));
        UiKit.styleTextField(field);
        field.setText(element.getAttribute("value"));
        String hint = element.getAttribute("hint");
        if (hint != null && !hint.isBlank()) {
            field.setToolTipText(hint);
        }
        String bind = element.getAttribute("bind");
        if ("offlineUsername".equalsIgnoreCase(bind)) {
            field.setText(LauncherConfig.get().getOfflineUsername());
            field.addFocusListener(new FocusAdapter() {
                @Override
                public void focusLost(FocusEvent e) {
                    LauncherConfig.get().setOfflineUsername(field.getText().trim());
                    saveConfig();
                }
            });
        }
        field.setAlignmentX(Component.LEFT_ALIGNMENT);
        field.setMaximumSize(new Dimension(Integer.MAX_VALUE, UiKit.CONTROL_HEIGHT));
        return field;
    }

    private static JComponent checkbox(Element element) {
        JCheckBox box = new JCheckBox(textOf(element));
        UiKit.styleCheckBox(box);
        String bind = element.getAttribute("bind");
        if (bind != null && !bind.isBlank()) {
            box.setSelected(readBoolean(bind));
        } else {
            box.setSelected(boolAttr(element, "checked", false));
        }
        box.addActionListener(e -> {
            if (bind != null && !bind.isBlank()) {
                writeBoolean(bind, box.isSelected());
                saveConfig();
            }
        });
        return box;
    }

    private static JComponent combo(Element element) {
        String items = element.getAttribute("items");
        List<String> values = new ArrayList<>();
        for (String part : items.split(",")) {
            if (!part.trim().isEmpty()) {
                values.add(part.trim());
            }
        }
        JComboBox<String> box = new JComboBox<>(values.toArray(new String[0]));
        UiKit.styleComboBox(box);
        String selected = element.getAttribute("selected");
        if (!selected.isBlank()) {
            box.setSelectedItem(selected);
        }
        box.setAlignmentX(Component.LEFT_ALIGNMENT);
        box.setMaximumSize(new Dimension(240, UiKit.CONTROL_HEIGHT));
        JPanel row = rowWrapper();
        row.add(box);
        row.add(Box.createHorizontalGlue());
        return row;
    }

    private static JComponent progress(Element element) {
        int max = Math.max(1, intAttr(element, "max", 100));
        int value = Math.max(0, Math.min(max, intAttr(element, "value", 0)));
        JProgressBar bar = new JProgressBar(0, max);
        bar.setValue(value);
        bar.setStringPainted(boolAttr(element, "label", true));
        bar.setUI(new UiKit.FlatProgressBarUI());
        bar.setForeground(UiKit.PRIMARY);
        bar.setBackground(UiKit.PRIMARY_PALE);
        bar.setFont(UiKit.SMALL_FONT);
        bar.setPreferredSize(new Dimension(200, 18));
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 18));
        bar.setAlignmentX(Component.LEFT_ALIGNMENT);
        return bar;
    }

    private static JComponent logView(Ctx ctx) {
        if (ctx.log == null) {
            return errorLabel("没有可嵌入的日志区");
        }
        JPanel holder = new JPanel(new BorderLayout());
        holder.setOpaque(false);
        holder.setAlignmentX(Component.LEFT_ALIGNMENT);
        holder.setBorder(new EmptyBorder(4, 0, 4, 0));
        holder.add(ctx.log, BorderLayout.CENTER);
        holder.setPreferredSize(new Dimension(0, 320));
        holder.setMaximumSize(new Dimension(Integer.MAX_VALUE, 320));
        return holder;
    }

    // ==================== 动态数据 ====================

    private static JComponent clock(Ctx ctx) {
        JLabel label = new JLabel();
        label.setFont(UiKit.monoFont(Font.PLAIN, 20));
        label.setForeground(UiKit.TEXT);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        Runnable update = () -> label.setText(
                LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")));
        update.run();
        ctx.tickers.add(update);
        return label;
    }

    private static JComponent memory(Ctx ctx) {
        JLabel label = new JLabel();
        label.setFont(UiKit.monoFont(Font.PLAIN, 12));
        label.setForeground(UiKit.TEXT_SECONDARY);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        Runnable update = () -> {
            Runtime runtime = Runtime.getRuntime();
            long used = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024);
            long max = runtime.maxMemory() / (1024 * 1024);
            label.setText("内存 " + used + " / " + max + " MB");
        };
        update.run();
        ctx.tickers.add(update);
        return label;
    }

    private static JComponent versionLabel(Ctx ctx) {
        JLabel label = new JLabel("最新正式版：读取中…");
        label.setFont(UiKit.font(Font.PLAIN, 12));
        label.setForeground(UiKit.TEXT_SECONDARY);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        Async.supplyThen(
                () -> {
                    try {
                        String release = VersionManifest.fetch().latestRelease();
                        return release == null || release.isBlank() ? "未知" : release;
                    } catch (Exception e) {
                        return "读取失败";
                    }
                },
                release -> label.setText("最新正式版：" + release),
                error -> label.setText("最新正式版：读取失败"));
        return label;
    }

    // ==================== 配置绑定 ====================

    private static boolean readBoolean(String key) {
        LauncherConfig config = LauncherConfig.get();
        return switch (key) {
            case "versionIsolation" -> config.isVersionIsolation();
            case "showGameLog" -> config.isShowGameLog();
            case "closeAfterLaunch" -> config.isCloseAfterLaunch();
            case "verifyDownloads" -> config.isVerifyDownloads();
            case "pageTransition" -> config.isPageTransition();
            case "showRemoteIcons" -> config.isShowRemoteIcons();
            case "musicLoop" -> config.isMusicLoop();
            case "musicAutoplay" -> config.isMusicAutoplay();
            case "customHomeEnabled" -> config.isCustomHomeEnabled();
            default -> false;
        };
    }

    private static void writeBoolean(String key, boolean value) {
        LauncherConfig config = LauncherConfig.get();
        switch (key) {
            case "versionIsolation" -> config.setVersionIsolation(value);
            case "showGameLog" -> config.setShowGameLog(value);
            case "closeAfterLaunch" -> config.setCloseAfterLaunch(value);
            case "verifyDownloads" -> config.setVerifyDownloads(value);
            case "pageTransition" -> config.setPageTransition(value);
            case "showRemoteIcons" -> config.setShowRemoteIcons(value);
            case "musicLoop" -> config.setMusicLoop(value);
            case "musicAutoplay" -> config.setMusicAutoplay(value);
            default -> {
            }
        }
    }

    private static void saveConfig() {
        try {
            LauncherConfig.get().save();
        } catch (RuntimeException ignored) {
            // 存不了不影响显示
        }
    }

    // ==================== 工具 ====================

    private static JPanel rowWrapper() {
        JPanel row = new JPanel();
        row.setOpaque(false);
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
        return row;
    }

    private static JComponent imageLabel(BufferedImage source, int width, int height) {
        // 交给 UiKit 做多分辨率缩略图：高分屏绘制时会重新按设备像素取样
        ImageIcon icon = UiKit.hidpiIcon(source, Math.max(1, width), Math.max(1, height));
        JLabel label = new JLabel(icon);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setMaximumSize(new Dimension(Math.max(1, width), Math.max(1, height)));
        return label;
    }

    private static void openLink(String url) {
        try {
            Desktop desktop = Desktop.getDesktop();
            if (desktop.isSupported(Desktop.Action.BROWSE)) {
                desktop.browse(URI.create(url));
            }
        } catch (Exception ignored) {
            // 打不开浏览器就算了，按钮上还有 tooltip
        }
    }

    private static void openFolder(Path dir) {
        try {
            Desktop desktop = Desktop.getDesktop();
            if (desktop.isSupported(Desktop.Action.OPEN)) {
                desktop.open(dir.toFile());
            }
        } catch (Exception ignored) {
            // 同上
        }
    }

    private static List<Element> children(Element parent) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node instanceof Element element) {
                result.add(element);
            }
        }
        return result;
    }

    private static String textOf(Element element) {
        String attr = element.getAttribute("text");
        if (attr != null && !attr.isBlank()) {
            return attr;
        }
        String label = element.getAttribute("value");
        if (label != null && !label.isBlank()) {
            return label;
        }
        return element.getTextContent() == null ? "" : element.getTextContent().trim();
    }

    private static int intAttr(Element element, String name, int fallback) {
        try {
            String value = element.getAttribute(name);
            return value == null || value.isBlank() ? fallback : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean boolAttr(Element element, String name, boolean fallback) {
        String value = element.getAttribute(name);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return "true".equalsIgnoreCase(value) || "1".equals(value) || "yes".equalsIgnoreCase(value);
    }

    private static Color colorAttr(Element element, String name, Color fallback) {
        Color parsed = UiKit.parseHex(element.getAttribute(name));
        return parsed == null ? fallback : parsed;
    }

    private static JComponent errorLabel(String message) {
        JLabel label = new JLabel("<html>" + message + "</html>");
        label.setFont(UiKit.SMALL_FONT);
        label.setForeground(UiKit.DANGER);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setBorder(new EmptyBorder(6, 0, 6, 0));
        return label;
    }
}