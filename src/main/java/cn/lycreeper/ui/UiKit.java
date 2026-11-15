package cn.lycreeper.ui;

import cn.lycreeper.core.Async;
import cn.lycreeper.net.Http;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.AbstractBorder;
import javax.swing.border.Border;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.plaf.basic.BasicComboBoxUI;
import javax.swing.plaf.basic.BasicProgressBarUI;
import javax.swing.plaf.basic.BasicScrollBarUI;
import javax.swing.plaf.basic.BasicSplitPaneDivider;
import javax.swing.plaf.basic.BasicSplitPaneUI;
import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;

/**
 * KKMCL 的统一视觉层，配色与圆角尺度参考 PCL2（Plain Craft Launcher）。
 *
 * <p>标题栏 {@code #4890F5}、主色 {@code #1370F3}、正文 {@code #343D4A}、
 * 浅灰页面背景 {@code #F2F5F9}，白色圆角卡片配细边框。</p>
 *
 * <p>只调整 Swing 的绘制与 UIManager 默认值，仍然使用 Metal Look &amp; Feel，
 * 不切换系统外观，避免不同平台上的行为漂移。</p>
 */
public final class UiKit {

    // ==================== 间距与尺寸 ====================

    /**
     * 统一间距阶梯：4 / 8 / 12 / 16 / 20。
     *
     * <p>项目里原先散落着 2、3、5、6、10、14、18 等任意数值，同一层级的
     * 间距在不同面板里对不齐。所有新代码都应从这几个常量里取值。</p>
     */
    public static final int GAP_XS = 4;
    public static final int GAP_SM = 8;
    public static final int GAP_MD = 12;
    public static final int GAP_LG = 16;
    public static final int GAP_XL = 20;

    /** 页面外边距：内容区四周统一留白。 */
    public static final int PAGE_PADDING = 12;

    /** 卡片内边距：标题与内容共用一套内缩。 */
    public static final int CARD_PADDING_X = 16;
    public static final int CARD_PADDING_Y = 14;

    /** 卡片圆角半径。 */
    public static final int CARD_ARC = 10;

    /**
     * 界面缩放系数（来自个性化设置）。
     *
     * <p>在类初始化时读取一次：所有字号常量、控件高度都由它派生，因此缩放
     * 对全窗口一致生效。修改后需要重启启动器——静态字段在类加载时就固定了。</p>
     */
    public static final double UI_SCALE = resolveUiScale();

    private static double resolveUiScale() {
        try {
            double scale = cn.lycreeper.core.LauncherConfig.get().getUiScale();
            return scale >= 0.8 && scale <= 1.4 ? scale : 1.0;
        } catch (RuntimeException e) {
            return 1.0;
        }
    }

    /** 按 UI 缩放换算的像素值，用于控件高度之类的尺寸常量。 */
    public static int scaled(int pixels) {
        return Math.max(1, (int) Math.round(pixels * UI_SCALE));
    }

    /** 输入控件统一高度，避免同一页面里 30/32/34 混用导致基线跳动。 */
    public static final int CONTROL_HEIGHT = scaled(32);

    /** 列表行高统一值。 */
    public static final int ROW_HEIGHT = scaled(32);

    // ==================== 主题调色板 ====================

    /** 默认强调色（石墨灰）。个性化设置里可改成任意颜色。 */
    public static final Color DEFAULT_ACCENT = new Color(0x374151);

    /**
     * 主题色实现为**可变的静态字段**而不是 {@code final} 常量。
     *
     * <p>原来的 {@code PRIMARY} 等都是编译期常量，个性化里改主题色必须重启才
     * 生效。现在 {@link #applyAccent(Color)} 会重算这一组颜色并刷新 UIManager，
     * 已存在的组件在下一次重绘时就能看到新配色。引用这些字段的地方不需要改动。</p>
     *
     * <p>注意：它们不再是编译期常量，因此不能出现在 {@code switch} 的 case 标签里。</p>
     */
    public static Color PRIMARY = DEFAULT_ACCENT;
    public static Color PRIMARY_DARK = new Color(0x1F2937);
    public static Color PRIMARY_LIGHT = new Color(0x9CA3AF);
    public static Color PRIMARY_PALE = new Color(0xF3F4F6);
    public static Color PRIMARY_SOFT = new Color(0xE5E7EB);

    // 中性色与语义色不随主题色变化，保持只读。
    public static final Color TEXT = new Color(0x111827);
    public static final Color TEXT_SECONDARY = new Color(0x6B7280);
    public static final Color MUTED = new Color(0x9CA3AF);
    public static final Color BG = new Color(0xF9FAFB);
    public static final Color CARD_BG = Color.WHITE;
    public static final Color SURFACE_SOFT = new Color(0xF3F4F6);
    public static final Color BORDER = new Color(0xE5E7EB);
    public static final Color BORDER_STRONG = new Color(0xD1D5DB);
    public static final Color SUCCESS = new Color(0x6B7280);
    public static final Color SUCCESS_DARK = new Color(0x4B5563);
    public static final Color DANGER = new Color(0x374151);
    public static final Color DANGER_DARK = new Color(0x1F2937);
    public static final Color WARNING = new Color(0x9CA3AF);
    public static final Color NEUTRAL = new Color(0xF3F4F6);
    public static final Color DARK = new Color(0x111827);

    // ==================== 字体 ====================

    /**
     * 界面字体族，按优先级在运行时探测。
     *
     * <p>原先固定使用「华文琥珀」——一种装饰性毛笔字体。它作为正文/日志字体时
     * 笔画粗细不均、小字号下可读性很差，而且并非所有系统都安装。这里改为挑选
     * 系统上第一套可用的无衬线中文界面字体，并且只认真正能显示中文的族，
     * 避免落到西文字体上导致中文变方块。</p>
     */
    public static final String FONT_FAMILY = pickUiFontFamily();

    /** 等宽字体族：日志与路径显示用，同样带中文回退。 */
    public static final String MONO_FAMILY = pickMonoFontFamily();

    /** 用户可读的解析结果说明，用于日志与设置页显示。 */
    public static String fontSummary() {
        return FONT_FAMILY + (FONT_FAMILY.equals(MONO_FAMILY) ? "" : " / " + MONO_FAMILY);
    }

    // 字号阶梯：11 / 12 / 13 / 15 / 19 / 23，正文固定 13px；全部按 UI_SCALE 缩放。
    public static final Font LABEL_FONT = font(Font.PLAIN, 13);
    public static final Font BOLD_FONT = font(Font.BOLD, 13);
    public static final Font SMALL_FONT = font(Font.PLAIN, 12);
    public static final Font SMALL_BOLD_FONT = font(Font.BOLD, 12);
    public static final Font TINY_FONT = font(Font.PLAIN, 11);
    public static final Font TITLE_FONT = font(Font.BOLD, 14);
    public static final Font HEADING_FONT = font(Font.BOLD, 19);
    public static final Font DISPLAY_FONT = font(Font.BOLD, 23);
    public static final Font MONO_FONT = monoFont(Font.PLAIN, 12);

    /** 统一的字体构造入口，避免各处再写 {@code new Font(FONT_FAMILY, ...)}。 */
    public static Font font(int style, int size) {
        return new Font(FONT_FAMILY, style, scaledFontSize(size));
    }

    /** 等宽字体构造入口。 */
    public static Font monoFont(int style, int size) {
        return new Font(MONO_FAMILY, style, scaledFontSize(size));
    }

    /**
     * 按 {@link #UI_SCALE} 换算字号。
     *
     * <p>向下取整到整数点，因为 Java 的字体渲染在非整数尺寸上会出现笔画粗细
     * 不均；缩放 1.1 时 13px 仍然是 13px，只有跨过整数边界才变化。</p>
     */
    private static int scaledFontSize(int size) {
        int scaledSize = (int) Math.round(size * UI_SCALE);
        return Math.max(9, Math.min(40, scaledSize));
    }

    /**
     * 挑选本机可用的中文界面字体。顺序参考各平台的现代无衬线中文字体，
     * 末尾的 {@code Dialog} 是 Java 逻辑字体，任何平台都一定存在且能显示中文。
     */
    private static String pickUiFontFamily() {
        String[] preferred = {
                "Microsoft YaHei UI",   // Windows 10/11 界面字体
                "Microsoft YaHei",
                "微软雅黑",
                "PingFang SC",          // macOS
                "HarmonyOS Sans SC",
                "Source Han Sans SC",
                "Noto Sans CJK SC",
                "WenQuanYi Micro Hei",  // Linux
                "Noto Sans SC",
                "DengXian",
                "SimHei",
                "黑体",
                "Dialog",               // 逻辑字体兜底
        };
        return firstAvailable(preferred, true);
    }

    /**
     * 挑选等宽字体族。**必须能显示中文，且必须是简体中文覆盖完整的字体。**
     *
     * <p>日志区里大量内容是中文（“正在搜索 Java…”“已选择 Java 21”“版本隔离已开启”等），
     * 所以等宽字体同样要过 CJK 检查。像 Cascadia Mono / Cascadia Code / Consolas
     * 这类编程字体只有拉丁字符集，canDisplay('启') 为 false，选中它们会让日志里的
     * 中文全变成方块。</p>
     *
     * <p>也不能选 MS Gothic 这类日文字体：它虽然能显示多数汉字，但缺少简体特有字
     * （实测缺“戏”“选”“读”等 25 个字），日志里照样会出现方块。</p>
     *
     * <p>另外：候选名若未安装，{@code new Font(name)} 会静默回退到 Dialog，
     * 此时 canDisplay 会因为回退字体而返回 true。所以必须先确认族名真的解析成功
     * （见 {@link #firstAvailable}），不能只靠 canDisplay 判断。</p>
     */
    private static String pickMonoFontFamily() {
        String[] preferred = {
                "华文琥珀",
                "Microsoft YaHei Mono",
                "Noto Sans Mono CJK SC",
                "Source Han Mono SC",
                "WenQuanYi Zen Hei Mono", // Linux
                "宋体",                  // SimSun：Windows 自带，严格等宽且简体覆盖完整
                "SimSun",
                "新宋体",
                "NSimSun",
                "Monospaced",            // 逻辑字体兜底：必然存在且能显示中文
        };
        return firstAvailable(preferred, true);
    }

    /**
     * 返回第一个已安装的候选族；{@code requireCjk} 为真时还要求该族能显示中文。
     * 全部落空时返回 Java 逻辑字体名。
     */
    private static String firstAvailable(String[] candidates, boolean requireCjk) {
        java.util.Set<String> installed = java.util.Set.of(
                GraphicsEnvironment.getLocalGraphicsEnvironment()
                        .getAvailableFontFamilyNames(Locale.CHINA));
        for (String candidate : candidates) {
            if (!installed.contains(candidate)) {
                continue;
            }
            Font probe = new Font(candidate, Font.PLAIN, 13);
            // Java 逻辑字体（Dialog / Monospaced / SansSerif）不带具体族名，
            // 它们在任何平台都存在且自带中文，跳过 canDisplay 检查即可。
            if (isLogicalFont(candidate)) {
                return candidate;
            }
            // 具体族名必须真的解析成功。若名字不在系统里，new Font 会静默回退到
            // Dialog，此时 canDisplay('启') 会因为回退字体而返回 true —— 那会让
            // 一个根本不存在的字体“通过”检查，正是等宽字体选错的根因。
            if (!probe.getFamily().equalsIgnoreCase(candidate)) {
                continue;
            }
            if (requireCjk && !coversSample(probe)) {
                continue;
            }
            return candidate;
        }
        return requireCjk ? "Dialog" : "Monospaced";
    }

    /**
     * 界面与日志里真实出现的一批中文用字，含简体特有字。
     * 只检查单个「启」字会让 MS Gothic 这类日文字体蒙混过关 ——
     * 它能显示「启」却缺「戏」「选」「读」等简体字。
     */
    private static final String CJK_SAMPLE =
            "启游戏日志正在搜索已选择版本隔离开成功失败错误下载安装"
          + "中文字体路径内存模组整合包崩溃报告校验修复删除备份存档快捷联机设置工具"
          + "网络连接超时重试镜像源网易微软正版登录离线玩家名头像皮肤推荐确定取消关闭";

    /** 字体是否覆盖了界面里用到的全部中文用字。 */
    private static boolean coversSample(Font font) {
        for (int i = 0; i < CJK_SAMPLE.length(); i++) {
            if (!font.canDisplay(CJK_SAMPLE.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Java 内置逻辑字体族名，任何平台都存在。 */
    private static boolean isLogicalFont(String name) {
        return "Dialog".equals(name) || "DialogInput".equals(name)
                || "SansSerif".equals(name) || "Serif".equals(name)
                || "Monospaced".equals(name);
    }

    private static boolean themeInstalled;

    private UiKit() {
    }

    /**
     * 按配置里的强调色初始化主题；在 {@link #installGlobalTheme()} 之前调用，
     * 保证第一次构建界面时就用对颜色。
     */
    public static synchronized void initAccentFromConfig() {
        String hex = null;
        try {
            hex = cn.lycreeper.core.LauncherConfig.get().getAccentColor();
        } catch (RuntimeException ignored) {
            // 配置不可读时用默认色
        }
        applyAccent(parseHex(hex));
    }

    /** 解析 {@code #RRGGBB}；非法或为空返回 {@code null}。 */
    public static Color parseHex(String hex) {
        if (hex == null) {
            return null;
        }
        String value = hex.trim();
        if (value.startsWith("#")) {
            value = value.substring(1);
        }
        if (value.length() != 6 || !value.matches("[0-9a-fA-F]{6}")) {
            return null;
        }
        try {
            return new Color(Integer.parseInt(value, 16));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 转成 {@code #RRGGBB} 大写字符串。 */
    public static String toHex(Color color) {
        return String.format("#%06X", color.getRGB() & 0xFFFFFF);
    }

    /**
     * 应用强调色，派生出深色/浅色/极浅底色的一组配色。
     *
     * <p>默认石墨灰使用手调的原始调色板（#374151 / #1F2937 / #9CA3AF /
     * #F3F4F6 / #E5E7EB），保证开箱外观与早期版本完全一致；只有用户选了
     * 别的颜色时才按比例派生，此时派生规则是：</p>
     * <ul>
     *   <li>{@code PRIMARY} —— 用户选的原色；</li>
     *   <li>{@code PRIMARY_DARK} —— 压暗 22%，用于标题与选中文字；</li>
     *   <li>{@code PRIMARY_LIGHT} —— 提亮 55%，用于细边框与箭头；</li>
     *   <li>{@code PRIMARY_PALE} —— 与白色混合 92%，用于列表选中底色；</li>
     *   <li>{@code PRIMARY_SOFT} —— 与白色混合 82%，用于输入框选区。</li>
     * </ul>
     *
     * <p>传 {@code null} 恢复默认石墨灰。</p>
     */
    public static synchronized void applyAccent(Color accent) {
        Color base = accent == null ? DEFAULT_ACCENT : accent;
        PRIMARY = base;
        if (base.equals(DEFAULT_ACCENT)) {
            PRIMARY_DARK = new Color(0x1F2937);
            PRIMARY_LIGHT = new Color(0x9CA3AF);
            PRIMARY_PALE = new Color(0xF3F4F6);
            PRIMARY_SOFT = new Color(0xE5E7EB);
        } else {
            PRIMARY_DARK = mix(base, Color.BLACK, 0.22f);
            PRIMARY_LIGHT = mix(base, Color.WHITE, 0.55f);
            PRIMARY_PALE = mix(base, Color.WHITE, 0.92f);
            PRIMARY_SOFT = mix(base, Color.WHITE, 0.82f);
        }

        // UIManager 里已经写入的默认色同步更新，否则新建的下拉框/输入框仍用旧色。
        if (themeInstalled) {
            refreshAccentDependentDefaults();
        }
    }

    /** 把随主题色变化的 UIManager 默认值重新写一遍。 */
    private static void refreshAccentDependentDefaults() {
        UIManager.put("Button.select", PRIMARY_PALE);
        UIManager.put("ComboBox.selectionBackground", PRIMARY_PALE);
        UIManager.put("TextField.caretForeground", PRIMARY_DARK);
        UIManager.put("TextField.selectionBackground", PRIMARY_SOFT);
        UIManager.put("PasswordField.caretForeground", PRIMARY_DARK);
        UIManager.put("TextArea.selectionBackground", PRIMARY_SOFT);
        UIManager.put("List.selectionBackground", PRIMARY_PALE);
        UIManager.put("Table.selectionBackground", PRIMARY_PALE);
        UIManager.put("ProgressBar.foreground", PRIMARY);
        UIManager.put("ProgressBar.background", PRIMARY_PALE);
        UIManager.put("Slider.thumbColor", PRIMARY);
        UIManager.put("Slider.trackColor", PRIMARY_SOFT);
        UIManager.put("Slider.focus", PRIMARY_PALE);
    }

    /** 安装全局字体、颜色和扁平控件，必须在创建窗口前调用（可重复调用）。 */
    public static synchronized void installGlobalTheme() {
        if (themeInstalled) {
            return;
        }
        themeInstalled = true;
        // 先按配置确定强调色，后面写入 UIManager 的派生色才是对的。
        initAccentFromConfig();

        UIManager.put("Label.font", LABEL_FONT);
        UIManager.put("Label.foreground", TEXT);
        UIManager.put("Label.disabledForeground", MUTED);
        UIManager.put("Panel.font", LABEL_FONT);
        UIManager.put("Panel.background", BG);
        UIManager.put("Button.font", LABEL_FONT);
        UIManager.put("Button.background", CARD_BG);
        UIManager.put("Button.foreground", TEXT);
        UIManager.put("Button.disabledText", MUTED);
        UIManager.put("Button.select", PRIMARY_PALE);
        UIManager.put("CheckBox.font", LABEL_FONT);
        UIManager.put("CheckBox.foreground", TEXT);
        UIManager.put("CheckBox.icon", new CheckGlyphIcon());
        UIManager.put("RadioButton.font", LABEL_FONT);
        UIManager.put("RadioButton.foreground", TEXT);
        UIManager.put("RadioButton.icon", new RadioGlyphIcon());
        UIManager.put("ComboBox.font", LABEL_FONT);
        UIManager.put("ComboBox.background", CARD_BG);
        UIManager.put("ComboBox.foreground", TEXT);
        UIManager.put("ComboBox.selectionBackground", PRIMARY_PALE);
        UIManager.put("ComboBox.selectionForeground", TEXT);
        UIManager.put("ComboBox.border", new EmptyBorder(2, 10, 2, 4));
        UIManager.put("ComboBoxUI", FlatComboBoxUI.class.getName());

        Border fieldBorder = new CompoundBorder(
                new RoundedBorder(UiKit.BORDER_STRONG, 7, 1),
                new EmptyBorder(4, 8, 4, 8));
        UIManager.put("TextField.font", LABEL_FONT);
        UIManager.put("TextField.background", CARD_BG);
        UIManager.put("TextField.foreground", TEXT);
        UIManager.put("TextField.caretForeground", PRIMARY_DARK);
        UIManager.put("TextField.selectionBackground", PRIMARY_SOFT);
        UIManager.put("TextField.selectionForeground", TEXT);
        UIManager.put("TextField.border", fieldBorder);
        UIManager.put("PasswordField.font", LABEL_FONT);
        UIManager.put("PasswordField.background", CARD_BG);
        UIManager.put("PasswordField.foreground", TEXT);
        UIManager.put("PasswordField.caretForeground", PRIMARY_DARK);
        UIManager.put("PasswordField.border", fieldBorder);
        UIManager.put("TextArea.font", MONO_FONT);
        UIManager.put("TextArea.background", CARD_BG);
        UIManager.put("TextArea.foreground", TEXT);
        UIManager.put("TextArea.selectionBackground", PRIMARY_SOFT);
        UIManager.put("TextPane.font", LABEL_FONT);
        UIManager.put("EditorPane.font", LABEL_FONT);
        UIManager.put("List.font", LABEL_FONT);
        UIManager.put("List.background", CARD_BG);
        UIManager.put("List.foreground", TEXT);
        UIManager.put("List.selectionBackground", PRIMARY_PALE);
        UIManager.put("List.selectionForeground", TEXT);
        UIManager.put("Table.font", LABEL_FONT);
        UIManager.put("Table.background", CARD_BG);
        UIManager.put("Table.foreground", TEXT);
        UIManager.put("Table.selectionBackground", PRIMARY_PALE);
        UIManager.put("Table.selectionForeground", TEXT);
        UIManager.put("Table.gridColor", BORDER);
        UIManager.put("TableHeader.font", SMALL_BOLD_FONT);
        UIManager.put("TableHeader.background", SURFACE_SOFT);
        UIManager.put("TableHeader.foreground", TEXT_SECONDARY);
        UIManager.put("ScrollPane.background", BG);
        UIManager.put("Viewport.background", CARD_BG);
        UIManager.put("ScrollBarUI", FlatScrollBarUI.class.getName());
        UIManager.put("ScrollBar.width", 10);
        UIManager.put("ProgressBarUI", FlatProgressBarUI.class.getName());
        UIManager.put("ProgressBar.background", UiKit.PRIMARY_PALE);
        UIManager.put("ProgressBar.foreground", PRIMARY);
        UIManager.put("ProgressBar.selectionBackground", TEXT);
        UIManager.put("ProgressBar.selectionForeground", Color.WHITE);
        UIManager.put("ProgressBar.font", SMALL_BOLD_FONT);
        UIManager.put("ProgressBar.border", new EmptyBorder(0, 0, 0, 0));
        UIManager.put("SplitPane.background", BG);
        UIManager.put("SplitPane.dividerSize", 12);
        UIManager.put("TabbedPane.font", LABEL_FONT);
        UIManager.put("TabbedPane.background", BG);
        UIManager.put("TabbedPane.foreground", TEXT_SECONDARY);
        UIManager.put("TabbedPane.selected", CARD_BG);
        UIManager.put("TabbedPane.focus", PRIMARY_PALE);
        UIManager.put("ToolTip.font", SMALL_FONT);
        UIManager.put("ToolTip.background", TEXT);
        UIManager.put("ToolTip.foreground", Color.WHITE);
        UIManager.put("ToolTip.border", new EmptyBorder(5, 8, 5, 8));
        UIManager.put("OptionPane.background", CARD_BG);
        UIManager.put("OptionPane.messageForeground", TEXT);
        UIManager.put("OptionPane.messageFont", LABEL_FONT);
        UIManager.put("OptionPane.buttonFont", LABEL_FONT);
        UIManager.put("Menu.font", LABEL_FONT);
        UIManager.put("MenuItem.font", LABEL_FONT);
        UIManager.put("Menu.background", CARD_BG);
        UIManager.put("MenuItem.background", CARD_BG);
        UIManager.put("MenuItem.selectionBackground", PRIMARY_PALE);
        UIManager.put("MenuItem.selectionForeground", TEXT);
        UIManager.put("TitledBorder.font", BOLD_FONT);
        UIManager.put("TitledBorder.titleColor", TEXT);
        UIManager.put("FileChooser.font", LABEL_FONT);
        UIManager.put("FileChooser.listFont", LABEL_FONT);
    }

    // ==================== 基础控件 ====================

    /**
     * 主按钮：有填充色、圆角与悬停反馈。
     *
     * <p>只有确实太浅、白字会看不清的底色才降级成描边按钮；深色底
     * （例如 {@link #DARK}）现在会真的填充成深色按钮。之前 {@code DARK}
     * 和 {@code NEUTRAL} 也会被静默改成描边按钮，导致 {@code button("关闭", DARK, WHITE)}
     * 这种调用读起来是深色按钮、画出来却是白底描边，调用点与结果不符。</p>
     */
    public static JButton button(String text, Color background, Color foreground) {
        if (background == null || isLight(background)) {
            return secondaryButton(text);
        }
        Color fg = (foreground == null || foreground.equals(Color.WHITE))
                ? contrastForeground(background) : foreground;
        return new RoundedButton(text, background, fg, mix(background, Color.BLACK, 0.12f),
                mix(background, Color.BLACK, 0.06f), 7, LABEL_FONT, 6, 16, 36);
    }

    /** 小号按钮；传入浅色时自动变成描边按钮，深色则填充。 */
    public static JButton smallButton(String text, Color background) {
        if (background == null || isLight(background)) {
            return smallSecondaryButton(text);
        }
        return new RoundedButton(text, background, contrastForeground(background),
                mix(background, Color.BLACK, 0.12f), mix(background, Color.BLACK, 0.06f),
                6, SMALL_FONT, 4, 12, CONTROL_HEIGHT);
    }

    public static JButton primaryButton(String text) {
        return new RoundedButton(text, PRIMARY, Color.WHITE, PRIMARY_DARK,
                UiKit.PRIMARY_DARK, 8, font(Font.BOLD, 14), 8, 20, 40);
    }

    public static JButton secondaryButton(String text) {
        return new RoundedButton(text, CARD_BG, TEXT, PRIMARY_PALE, BORDER_STRONG,
                7, LABEL_FONT, 6, 16, CONTROL_HEIGHT);
    }

    public static JButton smallSecondaryButton(String text) {
        return new RoundedButton(text, CARD_BG, TEXT_SECONDARY, PRIMARY_PALE,
                BORDER_STRONG, 6, SMALL_FONT, 4, 12, CONTROL_HEIGHT);
    }

    public static JButton ghostButton(String text) {
        return new RoundedButton(text, new Color(0, 0, 0, 0), PRIMARY, PRIMARY_PALE,
                null, 7, LABEL_FONT, 6, 14, CONTROL_HEIGHT);
    }

    /** 浅蓝底色的小胶囊按钮（用于预设、筛选等）。 */
    public static JButton chipButton(String text) {
        return new RoundedButton(text, PRIMARY_PALE, PRIMARY_DARK, PRIMARY_SOFT, null,
                6, SMALL_FONT, 4, 10, 28);
    }

    /**
     * 给普通按钮/折叠标题补一个淡入的悬停底色，不改变原有文字与图标布局。
     * 适合没有使用 {@link RoundedButton} 的标题栏、折叠卡片等控件。
     */
    public static void installHoverHighlight(AbstractButton button, Color hoverColor, int arc) {
        button.setOpaque(false);
        button.setContentAreaFilled(false);
        button.setBorderPainted(false);
        button.setFocusPainted(false);
        button.setRolloverEnabled(true);
        FloatAnimator animator = new FloatAnimator(button, 140);
        button.getModel().addChangeListener(e ->
                animator.animateTo(button.getModel().isRollover() ? 1f : 0f));
        button.setUI(new BasicButtonUI() {
            @Override
            public void paint(Graphics g, JComponent c) {
                float hover = animator.get();
                if (hover > 0.01f) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                            RenderingHints.VALUE_ANTIALIAS_ON);
                    Color transparent = new Color(hoverColor.getRed(),
                            hoverColor.getGreen(), hoverColor.getBlue(), 0);
                    g2.setColor(blend(transparent, hoverColor, hover));
                    g2.fillRoundRect(0, 0, c.getWidth(), c.getHeight(), arc, arc);
                    g2.dispose();
                }
                super.paint(g, c);
            }
        });
    }

    /** 带标题的圆角卡片（BoxLayout，直接 add 组件即可）。 */
    public static JPanel card(String title) {
        RoundedPanel card = new RoundedPanel(CARD_BG, CARD_ARC, BORDER, 1);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(CARD_PADDING_Y, CARD_PADDING_X, CARD_PADDING_Y, CARD_PADDING_X));
        if (title != null) {
            card.add(sectionHeader(title));
            card.add(Box.createVerticalStrut(GAP_SM));
        }
        return card;
    }

    public static JPanel card() {
        return card(null);
    }

    /** 页面大标题 + 说明文字，左对齐、占满可用宽度。 */
    public static JPanel pageHeader(String title, String subtitle) {
        return pageHeader(title, subtitle, TEXT);
    }

    /**
     * 带自定义标题颜色的页面大标题。
     *
     * <p>对话框顶部用主色标题、内容区用正文色标题，能一眼区分「这是哪个窗口」
     * 与「这是哪一段内容」。这个重载让六份手写页头收敛到同一处实现，
     * 标题色、字号、副标题样式和间距不会再各自漂移。</p>
     */
    public static JPanel pageHeader(String title, String subtitle, Color titleColor) {
        JPanel header = new JPanel();
        header.setOpaque(false);
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(HEADING_FONT);
        titleLabel.setForeground(titleColor == null ? TEXT : titleColor);
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel subtitleLabel = new JLabel(subtitle);
        subtitleLabel.setFont(SMALL_FONT);
        subtitleLabel.setForeground(MUTED);
        subtitleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        header.add(titleLabel);
        header.add(Box.createVerticalStrut(GAP_XS));
        header.add(subtitleLabel);
        header.add(Box.createVerticalStrut(GAP_MD));
        header.setAlignmentX(Component.LEFT_ALIGNMENT);
        header.setMaximumSize(new Dimension(Integer.MAX_VALUE, header.getPreferredSize().height));
        return header;
    }

    /** 标题行：左侧 3px 蓝色竖条 + 深色粗体标题。 */
    public static JPanel sectionHeader(String title) {
        JPanel header = new JPanel();
        header.setOpaque(false);
        header.setLayout(new BoxLayout(header, BoxLayout.X_AXIS));
        JComponent accent = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(PRIMARY);
                g2.fillRoundRect(0, 2, 3, getHeight() - 4, 3, 3);
                g2.dispose();
            }
        };
        accent.setPreferredSize(new Dimension(3, 16));
        accent.setMaximumSize(new Dimension(3, 16));
        accent.setMinimumSize(new Dimension(3, 16));
        JLabel label = new JLabel(title);
        label.setFont(TITLE_FONT);
        label.setForeground(TEXT);
        header.add(accent);
        header.add(Box.createHorizontalStrut(8));
        header.add(label);
        header.add(Box.createHorizontalGlue());
        header.setAlignmentX(Component.LEFT_ALIGNMENT);
        header.setMaximumSize(new Dimension(Integer.MAX_VALUE, 22));
        return header;
    }

    /**
     * 左侧导航式 {@link JTabbedPane}：选中项画成浅灰圆角块 + 左侧主色竖条。
     *
     * <p>下载页和设置页都用这种导航，集中到这里可以保证两处完全同一套尺寸：
     * 标签宽 108、高 38、内边距 9/16。选中态的前景色由调用方通过
     * {@code setForegroundAt} 维护。</p>
     */
    public static JTabbedPane leftNavTabs() {
        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(LABEL_FONT);
        tabs.setBackground(BG);
        tabs.setForeground(TEXT_SECONDARY);
        tabs.setTabPlacement(JTabbedPane.LEFT);
        tabs.setBorder(new EmptyBorder(GAP_SM, 6, GAP_SM, GAP_SM));
        tabs.setFocusable(false);
        tabs.setUI(new javax.swing.plaf.basic.BasicTabbedPaneUI() {
            @Override
            protected void paintTabBackground(Graphics g, int tabPlacement, int tabIndex,
                                              int x, int y, int w, int h, boolean isSelected) {
                if (!isSelected) {
                    return;
                }
                Graphics2D g2d = (Graphics2D) g.create();
                g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON);
                g2d.setColor(PRIMARY_PALE);
                g2d.fillRoundRect(x + 3, y + 3, w - 6, h - 6, 11, 11);
                g2d.setColor(PRIMARY);
                g2d.fillRoundRect(x + 3, y + h / 2 - 8, 3, 16, 3, 3);
                g2d.dispose();
            }

            @Override
            protected void paintTabBorder(Graphics g, int tabPlacement, int tabIndex,
                                          int x, int y, int w, int h, boolean isSelected) {
                // 不绘制默认边框
            }

            @Override
            protected void paintFocusIndicator(Graphics g, int tabPlacement, Rectangle[] rects,
                                               int tabIndex, Rectangle iconRect, Rectangle textRect,
                                               boolean isSelected) {
                // 不绘制焦点指示器
            }

            @Override
            protected void paintContentBorder(Graphics g, int tabPlacement, int selectedIndex) {
                // 内容区不画边框
            }

            @Override
            protected Insets getTabInsets(int tabPlacement, int tabIndex) {
                return new Insets(9, 16, 9, 16);
            }

            @Override
            protected Insets getContentBorderInsets(int tabPlacement) {
                return new Insets(0, GAP_MD, 0, 0);
            }

            @Override
            protected int calculateTabWidth(int tabPlacement, int tabIndex, FontMetrics metrics) {
                return 108;
            }

            @Override
            protected int calculateTabHeight(int tabPlacement, int tabIndex, int fontHeight) {
                return 38;
            }
        });
        return tabs;
    }

    /** 让左侧导航标签的选中项用深色文字、未选中项用次要色。 */
    public static void refreshTabForegrounds(JTabbedPane tabs) {
        if (tabs == null) {
            return;
        }
        int selected = tabs.getSelectedIndex();
        for (int i = 0; i < tabs.getTabCount(); i++) {
            tabs.setForegroundAt(i, i == selected ? PRIMARY_DARK : TEXT_SECONDARY);
        }
    }

    /** 只读日志区域。字号取个性化设置里的日志字号。 */
    public static JTextArea logArea() {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setFont(monoFont(Font.PLAIN, logFontSize()));
        area.setBackground(UiKit.PRIMARY_PALE);
        area.setForeground(TEXT);
        area.setCaretColor(PRIMARY_DARK);
        area.setSelectionColor(PRIMARY_SOFT);
        area.setBorder(new EmptyBorder(8, 10, 8, 10));
        area.setLineWrap(true);
        area.setWrapStyleWord(false);
        return area;
    }

    /** 日志字号（个性化设置）；读取失败回退 12。 */
    private static int logFontSize() {
        try {
            return cn.lycreeper.core.LauncherConfig.get().getLogFontSize();
        } catch (RuntimeException e) {
            return 12;
        }
    }

    public static void appendLog(JTextArea area, String message) {
        String timestamp = new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date());
        area.append("[" + timestamp + "] " + message + "\n");
        area.setCaretPosition(area.getDocument().getLength());
    }

    // ==================== 样式工具 ====================

    public static <T extends JTextField> T styleTextField(T field) {
        field.setFont(LABEL_FONT);
        field.setForeground(TEXT);
        field.setBackground(CARD_BG);
        field.setCaretColor(PRIMARY_DARK);
        field.setSelectionColor(PRIMARY_SOFT);
        field.setSelectedTextColor(TEXT);
        field.setBorder(new CompoundBorder(
                new RoundedBorder(BORDER_STRONG, 7, 1),
                new EmptyBorder(4, 8, 4, 8)));
        return field;
    }

    public static void styleComboBox(JComboBox<?> combo) {
        combo.setUI(new FlatComboBoxUI());
        combo.setFont(LABEL_FONT);
        combo.setForeground(TEXT);
        combo.setBackground(CARD_BG);
        combo.setBorder(new EmptyBorder(2, 10, 2, 4));
        combo.setMaximumRowCount(12);
        combo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean isSelected, boolean cellHasFocus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(
                        list, value, index, isSelected, cellHasFocus);
                label.setBorder(new EmptyBorder(4, 8, 4, 8));
                label.setFont(LABEL_FONT);
                label.setBackground(isSelected ? PRIMARY_PALE : CARD_BG);
                label.setForeground(TEXT);
                return label;
            }
        });
    }

    public static void styleSpinner(JSpinner spinner) {
        spinner.setFont(LABEL_FONT);
        spinner.setBackground(CARD_BG);
        spinner.setOpaque(false);
        spinner.setBorder(new EmptyBorder(1, 8, 1, 4));
        spinner.setUI(new FlatSpinnerUI());
        if (spinner.getEditor() instanceof JSpinner.DefaultEditor editor) {
            editor.getTextField().setFont(LABEL_FONT);
            editor.getTextField().setForeground(TEXT);
            editor.getTextField().setBorder(new EmptyBorder(3, 0, 3, 4));
            editor.getTextField().setOpaque(false);
        }
    }

    /** 扁平化滑块：自绘轨道、圆钮与刻度。 */
    public static void styleSlider(JSlider slider) {
        slider.setOpaque(false);
        slider.setFont(SMALL_FONT);
        slider.setForeground(TEXT_SECONDARY);
        slider.setUI(new FlatSliderUI(slider));
        slider.setBorder(new EmptyBorder(4, 2, 4, 2));
    }

    /**
     * 设置类页面里的标准「标签 + 控件」行。
     *
     * <p>标签固定宽度右对齐，控件从左缘起排，多行叠在一起时控件左边界完全对齐
     * ——这是设置页最容易做丑的地方：各处用 {@code FlowLayout} 各排各的，
     * 标签长短不一，控件就参差不齐。这里用一个 {@link GridBagLayout} 收口。</p>
     *
     * @param labelText 左侧标签文字，末尾自动补冒号；传 {@code null} 则不占位
     * @param controls  右侧依次排列的控件
     */
    public static JPanel settingRow(String labelText, JComponent... controls) {
        JPanel row = new JPanel(new GridBagLayout());
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridy = 0;
        gbc.anchor = GridBagConstraints.WEST;
        gbc.insets = new Insets(0, 0, 0, GAP_SM);

        if (labelText != null && !labelText.isBlank()) {
            JLabel label = new JLabel(labelText);
            label.setFont(LABEL_FONT);
            label.setForeground(TEXT_SECONDARY);
            label.setPreferredSize(new Dimension(96, CONTROL_HEIGHT));
            label.setVerticalAlignment(SwingConstants.CENTER);
            gbc.gridx = 0;
            gbc.fill = GridBagConstraints.NONE;
            row.add(label, gbc);
        }

        gbc.insets = new Insets(0, 0, 0, GAP_SM);
        for (int i = 0; i < controls.length; i++) {
            gbc.gridx = i + 1;
            gbc.weightx = (i == controls.length - 1) ? 1 : 0;
            gbc.fill = (i == controls.length - 1)
                    ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
            row.add(controls[i], gbc);
        }

        // 右侧补一个弹性空位，控件不会被拉伸到整行
        if (controls.length > 0) {
            gbc.gridx = controls.length + 1;
            gbc.weightx = 0;
            gbc.fill = GridBagConstraints.NONE;
            row.add(Box.createHorizontalStrut(0), gbc);
        }
        return row;
    }

    /** 卡片内的一条细分隔线，用于分组。 */
    public static JComponent thinDivider() {
        JComponent line = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                g.setColor(BORDER);
                g.fillRect(0, getHeight() / 2, getWidth(), 1);
            }
        };
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        line.setPreferredSize(new Dimension(0, 9));
        line.setMaximumSize(new Dimension(Integer.MAX_VALUE, 9));
        line.setMinimumSize(new Dimension(0, 9));
        return line;
    }

    /** 复选框统一外观：无背景、无焦点框、左对齐。 */
    public static <T extends JCheckBox> T styleCheckBox(T box) {
        box.setFont(LABEL_FONT);
        box.setForeground(TEXT);
        box.setOpaque(false);
        box.setFocusPainted(false);
        box.setBorderPainted(false);
        box.setAlignmentX(Component.LEFT_ALIGNMENT);
        box.setBorder(new EmptyBorder(3, 0, 3, 0));
        return box;
    }

    public static void styleScrollPane(JScrollPane scrollPane) {
        scrollPane.setBorder(new EmptyBorder(0, 0, 0, 0));
        scrollPane.setBackground(BG);
        scrollPane.getViewport().setBackground(CARD_BG);
        scrollPane.getVerticalScrollBar().setUI(new FlatScrollBarUI());
        scrollPane.getHorizontalScrollBar().setUI(new FlatScrollBarUI());
        scrollPane.getVerticalScrollBar().setPreferredSize(new Dimension(10, 0));
        scrollPane.getHorizontalScrollBar().setPreferredSize(new Dimension(0, 10));
        scrollPane.getVerticalScrollBar().setUnitIncrement(18);
        scrollPane.getHorizontalScrollBar().setUnitIncrement(18);
    }

    public static void styleSplitPane(JSplitPane splitPane) {
        splitPane.setUI(new BasicSplitPaneUI() {
            @Override
            public BasicSplitPaneDivider createDefaultDivider() {
                return new FlatSplitPaneDivider(this);
            }
        });
        splitPane.setBorder(null);
        splitPane.setDividerSize(14);
        splitPane.setBackground(BG);
        splitPane.setContinuousLayout(true);
    }

    // ==================== 小工具 ====================

    public static boolean isLight(Color color) {
        return luminance(color) > 0.82f;
    }

    public static float luminance(Color color) {
        return (0.299f * color.getRed() + 0.587f * color.getGreen() + 0.114f * color.getBlue()) / 255f;
    }

    public static Color contrastForeground(Color background) {
        return luminance(background) > 0.58f ? TEXT : Color.WHITE;
    }

    public static Color mix(Color a, Color b, float ratio) {
        float r = Math.max(0, Math.min(1, ratio));
        return new Color(
                Math.round(a.getRed() * (1 - r) + b.getRed() * r),
                Math.round(a.getGreen() * (1 - r) + b.getGreen() * r),
                Math.round(a.getBlue() * (1 - r) + b.getBlue() * r));
    }

    /** 同时插值 RGB 和透明度，用于悬停淡入/淡出（普通 {@link #mix} 不改透明度）。 */
    public static Color blend(Color from, Color to, float ratio) {
        float r = Math.max(0, Math.min(1, ratio));
        return new Color(
                Math.round(from.getRed() * (1 - r) + to.getRed() * r),
                Math.round(from.getGreen() * (1 - r) + to.getGreen() * r),
                Math.round(from.getBlue() * (1 - r) + to.getBlue() * r),
                Math.round(from.getAlpha() * (1 - r) + to.getAlpha() * r));
    }

    /**
     * 轻量属性动画器：把一个 0~1 的值平滑过渡到目标值。
     * 只在动画期间运行 Swing Timer，结束后自动停止，避免空转。
     */
    public static final class FloatAnimator {
        private static final int FRAME_DELAY = 16;

        private final JComponent target;
        private final int durationMs;
        private float value;
        private float startValue;
        private float targetValue;
        private long startNanos;
        private Timer timer;

        public FloatAnimator(JComponent target, int durationMs) {
            this.target = target;
            this.durationMs = Math.max(1, durationMs);
        }

        public float get() {
            return value;
        }

        public void setImmediate(float newValue) {
            if (timer != null) {
                timer.stop();
            }
            value = clamp(newValue);
            target.repaint();
        }

        public void animateTo(float newTarget) {
            newTarget = clamp(newTarget);
            if (Math.abs(value - newTarget) < 0.002f) {
                value = newTarget;
                return;
            }
            startValue = value;
            targetValue = newTarget;
            startNanos = System.nanoTime();
            if (timer == null) {
                timer = new Timer(FRAME_DELAY, e -> tick());
                timer.setCoalesce(true);
            }
            timer.start();
        }

        private void tick() {
            float progress = Math.min(1f,
                    (System.nanoTime() - startNanos) / 1_000_000f / durationMs);
            float eased = 1f - (1f - progress) * (1f - progress) * (1f - progress);
            value = startValue + (targetValue - startValue) * eased;
            target.repaint();
            if (progress >= 1f) {
                value = targetValue;
                timer.stop();
            }
        }

        private static float clamp(float value) {
            return Math.max(0f, Math.min(1f, value));
        }
    }

    /** 用系统文件管理器打开目录；目录不存在时先创建。 */
    public static void openDirectory(Component parent, Path dir) {
        try {
            Files.createDirectories(dir);
            if (!Desktop.isDesktopSupported()
                    || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                throw new IOException("当前系统不支持打开文件夹");
            }
            Desktop.getDesktop().open(dir.toFile());
        } catch (Exception e) {
            JOptionPane.showMessageDialog(parent,
                    "无法打开目录：\n" + dir + "\n\n" + e.getMessage(),
                    "打开失败", JOptionPane.WARNING_MESSAGE);
        }
    }

    /** 把字节数格式化成适合界面展示的大小。 */
    public static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double value = bytes / 1024.0;
        if (value < 1024) {
            return String.format(Locale.ROOT, "%.1f KB", value);
        }
        value /= 1024.0;
        if (value < 1024) {
            return String.format(Locale.ROOT, "%.1f MB", value);
        }
        return String.format(Locale.ROOT, "%.2f GB", value / 1024.0);
    }

    // ==================== 圆角绘制 ====================

    /** 圆角描边，可直接当 Swing Border 使用。 */
    public static final class RoundedBorder extends AbstractBorder {
        private final Color color;
        private final int radius;
        private final int thickness;
        private final Insets insets;

        public RoundedBorder(Color color, int radius) {
            this(color, radius, 1);
        }

        public RoundedBorder(Color color, int radius, int thickness) {
            this.color = color;
            this.radius = Math.max(0, radius);
            this.thickness = Math.max(1, thickness);
            int pad = this.thickness;
            this.insets = new Insets(pad, pad, pad, pad);
        }

        @Override
        public void paintBorder(Component c, Graphics g, int x, int y, int width, int height) {
            if (color == null || width <= 0 || height <= 0) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color);
            g2.setStroke(new BasicStroke(thickness));
            float inset = thickness / 2f;
            g2.draw(new RoundRectangle2D.Float(x + inset, y + inset,
                    width - thickness, height - thickness, radius, radius));
            g2.dispose();
        }

        @Override
        public Insets getBorderInsets(Component c) {
            return (Insets) insets.clone();
        }

        @Override
        public Insets getBorderInsets(Component c, Insets insets) {
            insets.set(this.insets.top, this.insets.left, this.insets.bottom, this.insets.right);
            return insets;
        }
    }

    /** 自绘的圆角面板，用于卡片和标题栏容器。 */
    public static class RoundedPanel extends JPanel {
        private Color fill;
        private final int arc;
        private final Color stroke;
        private final int strokeWidth;

        public RoundedPanel() {
            this(CARD_BG, 12, BORDER, 1);
        }

        public RoundedPanel(Color fill) {
            this(fill, 12, null, 0);
        }

        public RoundedPanel(Color fill, int arc) {
            this(fill, arc, null, 0);
        }

        public RoundedPanel(Color fill, int arc, Color stroke, int strokeWidth) {
            this.fill = fill;
            this.arc = arc;
            this.stroke = stroke;
            this.strokeWidth = Math.max(0, strokeWidth);
            setOpaque(false);
        }

        /** 运行时替换填充色（主题色预览用）。 */
        public void setAccent(Color newFill) {
            this.fill = newFill;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            if (fill != null && fill.getAlpha() > 0) {
                g2.setColor(fill);
                g2.fillRoundRect(0, 0, w, h, arc, arc);
            }
            if (stroke != null && strokeWidth > 0) {
                g2.setColor(stroke);
                g2.setStroke(new BasicStroke(strokeWidth));
                float inset = strokeWidth / 2f;
                g2.draw(new RoundRectangle2D.Float(inset, inset,
                        w - strokeWidth, h - strokeWidth, arc, arc));
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** 扁平圆角按钮，支持悬停/按下/禁用状态与可选描边。 */
    public static class RoundedButton extends JButton {
        private final Color normalFill;
        private final Color hoverFill;
        private final Color borderColor;
        private final int arc;
        /** 最小高度；0 表示完全按内边距计算。 */
        private final int minHeight;
        private final FloatAnimator hoverAnimator = new FloatAnimator(this, 150);
        private final FloatAnimator pressAnimator = new FloatAnimator(this, 90);

        public RoundedButton(String text, Color normalFill, Color foreground, Color hoverFill,
                             Color borderColor, int arc, Font font, int padV, int padH) {
            this(text, normalFill, foreground, hoverFill, borderColor, arc, font, padV, padH, 0);
        }

        /**
         * @param minHeight 最小高度。小号按钮需要传 {@link UiKit#CONTROL_HEIGHT}，
         *                  否则它只有 ~25px，和旁边的输入框（32px）对不齐，
         *                  同一行里的按钮看起来会比输入框矮一截。
         */
        public RoundedButton(String text, Color normalFill, Color foreground, Color hoverFill,
                             Color borderColor, int arc, Font font, int padV, int padH,
                             int minHeight) {
            super(text);
            this.normalFill = normalFill;
            this.hoverFill = hoverFill;
            this.borderColor = borderColor;
            this.arc = arc;
            this.minHeight = minHeight;
            setFont(font);
            setForeground(foreground);
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setRolloverEnabled(true);
            setCursor(new Cursor(Cursor.HAND_CURSOR));
            setIconTextGap(7);
            setBorder(new EmptyBorder(padV, padH, padV, padH));
            getModel().addChangeListener(e -> updateAnimationState());
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension size = super.getPreferredSize();
            if (minHeight > 0 && size.height < minHeight) {
                size.height = minHeight;
            }
            return size;
        }

        @Override
        public Dimension getMinimumSize() {
            Dimension size = super.getMinimumSize();
            if (minHeight > 0 && size.height < minHeight) {
                size.height = minHeight;
            }
            return size;
        }

        /**
         * BoxLayout 会把子组件压缩到 {@code getMaximumSize()} 与 preferred 之间的
         * 较小值。Swing 默认的 maximumSize 由 UI 委托计算，只包含边框与文字高度，
         * 不含这里设置的 minHeight，于是按钮在 BoxLayout 里会被压回 ~25px，
         * 和同一行 32px 的输入框对不齐。这里显式放开高度上限。
         */
        @Override
        public Dimension getMaximumSize() {
            Dimension size = super.getMaximumSize();
            if (minHeight > 0 && size.height < minHeight) {
                size.height = minHeight;
            }
            return size;
        }

        private void updateAnimationState() {
            if (!isEnabled()) {
                hoverAnimator.setImmediate(0f);
                pressAnimator.setImmediate(0f);
                return;
            }
            hoverAnimator.animateTo(getModel().isRollover() ? 1f : 0f);
            pressAnimator.animateTo(getModel().isPressed() ? 1f : 0f);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            float hover = hoverAnimator.get();
            float press = pressAnimator.get();
            Color fill = normalFill == null ? new Color(0, 0, 0, 0) : normalFill;
            if (!isEnabled()) {
                if (normalFill != null && normalFill.getAlpha() > 0) {
                    fill = mix(normalFill, CARD_BG, 0.62f);
                }
            } else {
                if (hoverFill != null && hover > 0f) {
                    fill = blend(fill, hoverFill, hover);
                }
                if (press > 0f) {
                    Color pressedFill = mix(hoverFill != null ? hoverFill : fill,
                            Color.BLACK, 0.08f);
                    fill = blend(fill, pressedFill, press);
                }
            }
            if (fill.getAlpha() > 0) {
                g2.setColor(fill);
                g2.fillRoundRect(0, 0, w, h, arc, arc);
            }
            if (borderColor != null) {
                g2.setColor(isEnabled() ? borderColor : mix(borderColor, CARD_BG, 0.55f));
                g2.setStroke(new BasicStroke(1.1f));
                g2.drawRoundRect(0, 0, w - 1, h - 1, arc, arc);
            }
            if (isFocusOwner() && isEnabled()) {
                g2.setColor(new Color(PRIMARY.getRed(), PRIMARY.getGreen(), PRIMARY.getBlue(), 90));
                g2.setStroke(new BasicStroke(1.4f));
                g2.drawRoundRect(2, 2, w - 5, h - 5, Math.max(2, arc - 2), Math.max(2, arc - 2));
            }
            g2.dispose();

            // 按下时文字/图标轻微下移 1px，松手后自动回弹。
            Graphics2D textGraphics = (Graphics2D) g.create();
            textGraphics.translate(0, press * 1.2f);
            super.paintComponent(textGraphics);
            textGraphics.dispose();
        }

        @Override
        public Color getForeground() {
            Color base = super.getForeground();
            if (base == null) {
                base = TEXT;
            }
            if (isEnabled()) {
                return base;
            }
            return mix(base, CARD_BG, 0.45f);
        }
    }

    // ==================== 勾选框 / 单选框图标 ====================

    /** PCL 风格的圆角勾选框：白底、灰边、选中蓝色对勾。 */
    public static final class CheckGlyphIcon implements Icon {
        @Override
        public int getIconWidth() {
            return 18;
        }

        @Override
        public int getIconHeight() {
            return 18;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            AbstractButton button = c instanceof AbstractButton ? (AbstractButton) c : null;
            boolean selected = button != null && button.isSelected();
            boolean enabled = button == null || button.isEnabled();
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int top = y + 1;
            g2.setColor(CARD_BG);
            g2.fillRoundRect(x + 1, top, 16, 16, 5, 5);
            Color border = !enabled ? mix(BORDER_STRONG, CARD_BG, 0.25f)
                    : (selected ? PRIMARY : BORDER_STRONG);
            g2.setColor(border);
            g2.setStroke(new BasicStroke(1.4f));
            g2.drawRoundRect(x + 1, top, 16, 16, 5, 5);
            if (selected) {
                g2.setColor(enabled ? PRIMARY : MUTED);
                g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                Path2D check = new Path2D.Float();
                check.moveTo(x + 4.5, top + 8.5);
                check.lineTo(x + 7.5, top + 11.5);
                check.lineTo(x + 13.5, top + 5.0);
                g2.draw(check);
            }
            g2.dispose();
        }
    }

    /** PCL 风格的圆角单选框：白底圆环、选中蓝色圆点。 */
    public static final class RadioGlyphIcon implements Icon {
        @Override
        public int getIconWidth() {
            return 18;
        }

        @Override
        public int getIconHeight() {
            return 18;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            AbstractButton button = c instanceof AbstractButton ? (AbstractButton) c : null;
            boolean selected = button != null && button.isSelected();
            boolean enabled = button == null || button.isEnabled();
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int top = y + 1;
            g2.setColor(CARD_BG);
            g2.fillOval(x + 1, top, 16, 16);
            Color border = !enabled ? mix(BORDER_STRONG, CARD_BG, 0.25f)
                    : (selected ? PRIMARY : BORDER_STRONG);
            g2.setColor(border);
            g2.setStroke(new BasicStroke(1.4f));
            g2.drawOval(x + 1, top, 16, 16);
            if (selected) {
                g2.setColor(enabled ? PRIMARY : MUTED);
                g2.fillOval(x + 5, top + 4, 8, 8);
            }
            g2.dispose();
        }
    }

    // ==================== 扁平控件 UI ====================

    /** 扁平圆角下拉框：自绘边框与箭头，焦点时变蓝。 */
    public static class FlatComboBoxUI extends BasicComboBoxUI {
        @Override
        protected JButton createArrowButton() {
            JButton arrow = new JButton() {
                @Override
                protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                            RenderingHints.VALUE_ANTIALIAS_ON);
                    int cx = getWidth() / 2;
                    int cy = getHeight() / 2;
                    g2.setColor(comboBox != null && comboBox.isFocusOwner()
                            ? PRIMARY : TEXT_SECONDARY);
                    g2.setStroke(new BasicStroke(1.7f, BasicStroke.CAP_ROUND,
                            BasicStroke.JOIN_ROUND));
                    Path2D chevron = new Path2D.Float();
                    chevron.moveTo(cx - 4, cy - 2);
                    chevron.lineTo(cx, cy + 2);
                    chevron.lineTo(cx + 4, cy - 2);
                    g2.draw(chevron);
                    g2.dispose();
                }
            };
            arrow.setOpaque(false);
            arrow.setContentAreaFilled(false);
            arrow.setBorderPainted(false);
            arrow.setFocusable(false);
            arrow.setCursor(new Cursor(Cursor.HAND_CURSOR));
            arrow.setPreferredSize(new Dimension(26, 24));
            return arrow;
        }

        @Override
        public void paint(Graphics g, JComponent c) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = c.getWidth();
            int h = c.getHeight();
            g2.setColor(comboBox.getBackground());
            g2.fillRoundRect(0, 0, w, h, 7, 7);
            boolean focused = comboBox.isFocusOwner();
            g2.setColor(focused ? PRIMARY : UiKit.PRIMARY_LIGHT);
            g2.setStroke(new BasicStroke(focused ? 1.4f : 1f));
            g2.drawRoundRect(0, 0, w - 1, h - 1, 7, 7);
            g2.dispose();
            super.paint(g, c);
        }

        @Override
        public void paintCurrentValueBackground(Graphics g, Rectangle bounds, boolean hasFocus) {
            // 背景由 paint() 统一绘制，避免盖住圆角。
        }
    }

    /** 细圆角滚动条，无箭头按钮。 */
    public static final class FlatScrollBarUI extends BasicScrollBarUI {
        @Override
        protected void configureScrollBarColors() {
            thumbColor = new Color(0x9CA3AF);
            trackColor = new Color(0, 0, 0, 0);
        }

        private JButton zeroButton() {
            JButton button = new JButton();
            Dimension zero = new Dimension(0, 0);
            button.setPreferredSize(zero);
            button.setMinimumSize(zero);
            button.setMaximumSize(zero);
            button.setOpaque(false);
            button.setBorder(null);
            button.setFocusable(false);
            return button;
        }

        @Override
        protected JButton createDecreaseButton(int orientation) {
            return zeroButton();
        }

        @Override
        protected JButton createIncreaseButton(int orientation) {
            return zeroButton();
        }

        @Override
        protected void paintTrack(Graphics g, JComponent c, Rectangle trackBounds) {
            // 透明轨道，只显示滑块。
        }

        @Override
        protected void paintThumb(Graphics g, JComponent c, Rectangle thumbBounds) {
            if (thumbBounds.isEmpty() || !scrollbar.isEnabled()) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(isThumbRollover() ? UiKit.PRIMARY_LIGHT : UiKit.PRIMARY_LIGHT);
            if (scrollbar.getOrientation() == JScrollBar.VERTICAL) {
                int width = 6;
                int x = thumbBounds.x + (thumbBounds.width - width) / 2;
                g2.fillRoundRect(x, thumbBounds.y + 2, width,
                        Math.max(12, thumbBounds.height - 4), 6, 6);
            } else {
                int height = 6;
                int y = thumbBounds.y + (thumbBounds.height - height) / 2;
                g2.fillRoundRect(thumbBounds.x + 2, y,
                        Math.max(12, thumbBounds.width - 4), height, 6, 6);
            }
            g2.dispose();
        }

        @Override
        public Dimension getPreferredSize(JComponent c) {
            return new Dimension(10, 10);
        }
    }

    /** 圆角进度条。 */
    public static final class FlatProgressBarUI extends BasicProgressBarUI {
        @Override
        protected void paintDeterminate(Graphics g, JComponent c) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = progressBar.getWidth();
            int h = progressBar.getHeight();
            int arc = Math.min(h, 12);
            g2.setColor(UiKit.PRIMARY_PALE);
            g2.fillRoundRect(0, 0, w, h, arc, arc);
            int amount = (int) Math.round(w * progressBar.getPercentComplete());
            if (amount > 0) {
                Shape oldClip = g2.getClip();
                g2.setClip(new RoundRectangle2D.Float(0, 0, w, h, arc, arc));
                g2.setPaint(new GradientPaint(0, 0, PRIMARY_LIGHT, w, 0, PRIMARY));
                g2.fillRoundRect(0, 0, Math.max(amount, arc), h, arc, arc);
                g2.setClip(oldClip);
            }
            g2.dispose();
            if (progressBar.isStringPainted()) {
                paintString(g, 0, 0, w, h, amount, progressBar.getInsets());
            }
        }

        @Override
        protected void paintIndeterminate(Graphics g, JComponent c) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = progressBar.getWidth();
            int h = progressBar.getHeight();
            int arc = Math.min(h, 12);
            g2.setColor(UiKit.PRIMARY_PALE);
            g2.fillRoundRect(0, 0, w, h, arc, arc);
            Rectangle box = getBox(new Rectangle());
            if (box != null) {
                g2.setColor(PRIMARY);
                g2.fillRoundRect(box.x, box.y, box.width, box.height, arc, arc);
            }
            g2.dispose();
            if (progressBar.isStringPainted()) {
                paintString(g, 0, 0, w, h, 0, progressBar.getInsets());
            }
        }

        @Override
        protected void paintString(Graphics g, int x, int y, int width, int height,
                                   int amountFull, Insets b) {
            String text = progressBar.getString();
            if (text == null || text.isEmpty()) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                    RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setFont(progressBar.getFont());
            FontMetrics fm = g2.getFontMetrics();
            int tx = x + (width - fm.stringWidth(text)) / 2;
            int ty = y + (height - fm.getHeight()) / 2 + fm.getAscent();
            boolean onFill = tx + fm.stringWidth(text) / 2 <= x + amountFull;
            g2.setColor(onFill ? Color.WHITE : TEXT_SECONDARY);
            g2.drawString(text, tx, ty);
            g2.dispose();
        }
    }

    /** 分栏拖动条：浅灰背景 + 三个小圆点。 */
    public static final class FlatSplitPaneDivider extends BasicSplitPaneDivider {
        public FlatSplitPaneDivider(BasicSplitPaneUI ui) {
            super(ui);
            setBorder(null);
            setBackground(BG);
        }

        @Override
        public void paint(Graphics g) {
            g.setColor(BG);
            g.fillRect(0, 0, getWidth(), getHeight());
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(UiKit.PRIMARY_LIGHT);
            int cx = getWidth() / 2;
            int cy = getHeight() / 2;
            for (int i = -1; i <= 1; i++) {
                g2.fillOval(cx - 1, cy + i * 6 - 1, 3, 3);
            }
            g2.dispose();
        }
    }

    /**
     * 扁平数值微调框：圆角白底、右侧上下箭头用矢量绘制，焦点时描边变主题色。
     *
     * <p>默认 Metal 的 spinner 是带立体凹槽的小方块，和整体扁平风格冲突；
     * 这里只替换按钮与边框的绘制，编辑框仍用标准文本框，输入行为不变。</p>
     */
    public static final class FlatSpinnerUI extends javax.swing.plaf.basic.BasicSpinnerUI {
        @Override
        protected Component createNextButton() {
            return createArrowButton(true);
        }

        @Override
        protected Component createPreviousButton() {
            return createArrowButton(false);
        }

        @Override
        public void paint(Graphics g, JComponent c) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = c.getWidth();
            int h = c.getHeight();
            int arc = 7;
            g2.setColor(CARD_BG);
            g2.fillRoundRect(0, 0, w, h, arc, arc);
            boolean focused = spinner != null && spinner.isFocusOwner();
            g2.setColor(focused ? PRIMARY : BORDER_STRONG);
            g2.setStroke(new BasicStroke(focused ? 1.4f : 1f));
            g2.drawRoundRect(0, 0, w - 1, h - 1, arc, arc);
            g2.dispose();
        }

        private JButton createArrowButton(boolean up) {
            JButton button = new JButton() {
                private final FloatAnimator hover = new FloatAnimator(this, 120);

                {
                    getModel().addChangeListener(e ->
                            hover.animateTo(getModel().isRollover() ? 1f : 0f));
                }

                @Override
                protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                            RenderingHints.VALUE_ANTIALIAS_ON);
                    float hoverValue = hover.get();
                    if (hoverValue > 0.01f) {
                        g2.setColor(blend(new Color(0, 0, 0, 0), PRIMARY_PALE, hoverValue));
                        int inset = 2;
                        int arc = 5;
                        if (up) {
                            g2.fillRoundRect(inset, inset, getWidth() - inset * 2,
                                    getHeight() - inset, arc, arc);
                        } else {
                            g2.fillRoundRect(inset, inset, getWidth() - inset * 2,
                                    getHeight() - inset, arc, arc);
                        }
                    }
                    int cx = getWidth() / 2;
                    int cy = getHeight() / 2;
                    g2.setColor(spinner != null && spinner.isFocusOwner() ? PRIMARY : TEXT_SECONDARY);
                    g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND,
                            BasicStroke.JOIN_ROUND));
                    Path2D chevron = new Path2D.Float();
                    if (up) {
                        chevron.moveTo(cx - 3.5f, cy + 1.8f);
                        chevron.lineTo(cx, cy - 1.8f);
                        chevron.lineTo(cx + 3.5f, cy + 1.8f);
                    } else {
                        chevron.moveTo(cx - 3.5f, cy - 1.8f);
                        chevron.lineTo(cx, cy + 1.8f);
                        chevron.lineTo(cx + 3.5f, cy - 1.8f);
                    }
                    g2.draw(chevron);
                    g2.dispose();
                }
            };
            button.setOpaque(false);
            button.setContentAreaFilled(false);
            button.setBorderPainted(false);
            button.setFocusable(false);
            button.setCursor(new Cursor(Cursor.HAND_CURSOR));
            button.setPreferredSize(new Dimension(20, 11));
            return button;
        }
    }

    /**
     * 扁平滑块：浅灰圆角轨道 + 已填充部分用主题色 + 白色圆钮带描边。
     *
     * <p>默认 Metal 滑块有立体沟槽和方形刻度，视觉很旧；这里完全自绘，
     * 只保留 {@code JSlider} 的数值与拖拽逻辑。</p>
     */
    public static final class FlatSliderUI extends javax.swing.plaf.basic.BasicSliderUI {
        private static final int TRACK_HEIGHT = 6;
        private static final int THUMB_RADIUS = 8;

        public FlatSliderUI(JSlider slider) {
            super(slider);
        }

        @Override
        public void paintTrack(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Rectangle track = trackRect;
            int y = track.y + (track.height - TRACK_HEIGHT) / 2;
            int arc = TRACK_HEIGHT;
            g2.setColor(PRIMARY_SOFT);
            g2.fillRoundRect(track.x, y, track.width, TRACK_HEIGHT, arc, arc);

            int filled = filledTrackWidth();
            if (filled > 0) {
                g2.setColor(PRIMARY);
                g2.fillRoundRect(track.x, y, Math.max(arc, filled), TRACK_HEIGHT, arc, arc);
            }
            g2.dispose();
        }

        private int filledTrackWidth() {
            if (slider.getOrientation() == JSlider.HORIZONTAL) {
                int min = slider.getMinimum();
                int max = slider.getMaximum();
                if (max <= min) {
                    return 0;
                }
                double ratio = (slider.getValue() - min) / (double) (max - min);
                return (int) Math.round(trackRect.width * ratio);
            }
            return 0;
        }

        @Override
        public void paintThumb(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Rectangle thumb = thumbRect;
            int diameter = THUMB_RADIUS * 2;
            int x = thumb.x + (thumb.width - diameter) / 2;
            int y = thumb.y + (thumb.height - diameter) / 2;

            // 轻微投影让圆钮浮起，但不要重到像 Material 的厚阴影
            g2.setColor(new Color(0, 0, 0, 22));
            g2.fillOval(x + 1, y + 2, diameter, diameter);

            g2.setColor(Color.WHITE);
            g2.fillOval(x, y, diameter, diameter);
            g2.setColor(slider.isEnabled() ? PRIMARY : MUTED);
            g2.setStroke(new BasicStroke(2f));
            g2.drawOval(x, y, diameter, diameter);
            g2.dispose();
        }

        @Override
        public void paintFocus(Graphics g) {
            // 不画焦点虚线框
        }

        @Override
        public void paintTicks(Graphics g) {
            if (!slider.getPaintTicks()) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(BORDER_STRONG);
            int min = slider.getMinorTickSpacing();
            int major = slider.getMajorTickSpacing();
            int spacing = min > 0 ? min : major;
            if (spacing <= 0) {
                g2.dispose();
                return;
            }
            int y = trackRect.y + trackRect.height + 6;
            for (int value = slider.getMinimum(); value <= slider.getMaximum(); value += spacing) {
                int x = xPositionForValue(value);
                boolean isMajor = major > 0 && (value - slider.getMinimum()) % major == 0;
                g2.setColor(isMajor ? PRIMARY_LIGHT : BORDER_STRONG);
                int height = isMajor ? 5 : 3;
                g2.fillRoundRect(x - 1, y, 2, height, 2, 2);
            }
            g2.dispose();
        }
    }

    /**
     * 主题色选择器：一排预设色块 + 自定义取色按钮。
     *
     * <p>色块本身是自绘的圆角方块，选中的那一格画一圈主题色描边与白色内圈，
     * 未选中的悬停时轻微放大。所有色块共用一个 {@link FloatAnimator} 记录
     * 悬停索引，避免每个色块各自起定时器。</p>
     */
    public static final class AccentPicker extends JPanel {

        /** 预设色：石墨灰（默认）、靛蓝、青绿、琥珀、玫红、紫色、深青、砖红。 */
        public static final Color[] PRESETS = {
                new Color(0x374151), new Color(0x4F46E5), new Color(0x059669),
                new Color(0xD97706), new Color(0xDB2777), new Color(0x7C3AED),
                new Color(0x0891B2), new Color(0xB91C1C),
        };

        private static final int SWATCH = 30;
        private static final int GAP = 10;

        private Color selected;
        private int hoverIndex = -1;
        private int selectedIndex;
        private java.util.function.Consumer<Color> listener;

        public AccentPicker() {
            setOpaque(false);
            setLayout(new FlowLayout(FlowLayout.LEFT, GAP, GAP));
            setAlignmentX(Component.LEFT_ALIGNMENT);

            for (int i = 0; i < PRESETS.length; i++) {
                final int index = i;
                JComponent swatch = new JComponent() {
                    private final FloatAnimator scale = new FloatAnimator(this, 120);

                    {
                        setPreferredSize(new Dimension(SWATCH, SWATCH));
                        setCursor(new Cursor(Cursor.HAND_CURSOR));
                        setToolTipText(toHex(PRESETS[index]));
                        addMouseListener(new java.awt.event.MouseAdapter() {
                            @Override
                            public void mouseEntered(java.awt.event.MouseEvent e) {
                                hoverIndex = index;
                                scale.animateTo(1f);
                                repaint();
                            }

                            @Override
                            public void mouseExited(java.awt.event.MouseEvent e) {
                                if (hoverIndex == index) {
                                    hoverIndex = -1;
                                }
                                scale.animateTo(0f);
                                repaint();
                            }

                            @Override
                            public void mouseClicked(java.awt.event.MouseEvent e) {
                                select(PRESETS[index]);
                            }
                        });
                    }

                    @Override
                    protected void paintComponent(Graphics g) {
                        Graphics2D g2 = (Graphics2D) g.create();
                        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                                RenderingHints.VALUE_ANTIALIAS_ON);
                        float grow = scale.get() * 1.5f;
                        int size = SWATCH - 4;
                        int x = (getWidth() - size) / 2 - Math.round(grow / 2);
                        int y = (getHeight() - size) / 2 - Math.round(grow / 2);
                        int drawSize = size + Math.round(grow);
                        int arc = 9;

                        // 阴影让色块从白卡片上"浮"起来一点
                        g2.setColor(new Color(0, 0, 0, 18));
                        g2.fillRoundRect(x + 1, y + 2, drawSize, drawSize, arc, arc);

                        g2.setColor(PRESETS[index]);
                        g2.fillRoundRect(x, y, drawSize, drawSize, arc, arc);

                        boolean isSelected = selected != null
                                && toHex(selected).equals(toHex(PRESETS[index]));
                        if (isSelected) {
                            g2.setColor(Color.WHITE);
                            g2.setStroke(new BasicStroke(2.4f));
                            g2.drawRoundRect(x + 3, y + 3, drawSize - 6, drawSize - 6,
                                    arc - 2, arc - 2);
                        }
                        g2.dispose();
                    }
                };
                add(swatch);
            }

            JButton custom = new JButton("自定义…");
            custom.setFont(SMALL_FONT);
            custom.setForeground(TEXT_SECONDARY);
            custom.setOpaque(false);
            custom.setContentAreaFilled(false);
            custom.setBorder(new CompoundBorder(
                    new RoundedBorder(BORDER_STRONG, 8, 1),
                    new EmptyBorder(6, 12, 6, 12)));
            custom.setCursor(new Cursor(Cursor.HAND_CURSOR));
            custom.setAlignmentY(Component.CENTER_ALIGNMENT);
            custom.addActionListener(e -> {
                Color initial = selected == null ? DEFAULT_ACCENT : selected;
                Color picked = JColorChooser.showDialog(this, "选择主题色", initial);
                if (picked != null) {
                    select(picked);
                }
            });
            add(custom);
        }

        /** 选中某个颜色并通知监听者。 */
        public void select(Color color) {
            if (color == null) {
                return;
            }
            selected = color;
            selectedIndex = indexOf(color);
            repaint();
            if (listener != null) {
                listener.accept(color);
            }
        }

        /** 只更新显示，不触发回调（用于初始化）。 */
        public void setSelectedSilently(Color color) {
            selected = color;
            selectedIndex = indexOf(color);
            repaint();
        }

        public Color getSelectedColor() {
            return selected;
        }

        private static int indexOf(Color color) {
            String hex = toHex(color);
            for (int i = 0; i < PRESETS.length; i++) {
                if (toHex(PRESETS[i]).equals(hex)) {
                    return i;
                }
            }
            return -1;
        }

        public void setOnColorChosen(java.util.function.Consumer<Color> listener) {
            this.listener = listener;
        }
    }

    // ==================== 标题栏导航 ====================

    public enum NavGlyph {
        PLAY, DOWNLOAD, BOOK, HEART, GEAR
    }    /** 标题栏胶囊导航按钮，选中状态由 client property "nav.selected" 控制。 */
    public static JButton navButton(String text, NavGlyph glyph) {
        return new NavButton(text, glyph);
    }

    /**
     * 导航按钮的悬停、按下与选中状态都带过渡动画；文字/图标透明度也会
     * 随选中进度渐变，而不是瞬间切换。
     */
    private static final class NavButton extends JButton {

        private final FloatAnimator hoverAnimator = new FloatAnimator(this, 150);
        private final FloatAnimator pressAnimator = new FloatAnimator(this, 90);
        private final FloatAnimator selectedAnimator = new FloatAnimator(this, 180);

        private NavButton(String text, NavGlyph glyph) {
            super(text, navIcon(glyph, 14));
            setFont(font(Font.PLAIN, 13));
            setForeground(Color.WHITE);
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setRolloverEnabled(true);
            setCursor(new Cursor(Cursor.HAND_CURSOR));
            setHorizontalAlignment(SwingConstants.CENTER);
            setVerticalAlignment(SwingConstants.CENTER);
            setIconTextGap(6);
            setBorder(new EmptyBorder(5, 13, 5, 13));
            setUI(new BasicButtonUI() {
                @Override
                public void paint(Graphics g, JComponent c) {
                    NavButton button = (NavButton) c;
                    float selected = button.selectedAnimator.get();
                    float hover = button.hoverAnimator.get();
                    float press = button.pressAnimator.get();
                    float alpha = Math.max(58f * selected,
                            (28f + 44f * selected) * hover) + 18f * press;
                    if (alpha > 0.5f) {
                        Graphics2D fillGraphics = (Graphics2D) g.create();
                        fillGraphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                                RenderingHints.VALUE_ANTIALIAS_ON);
                        fillGraphics.setColor(new Color(255, 255, 255,
                                Math.min(255, Math.round(alpha))));
                        fillGraphics.fillRoundRect(0, 0, c.getWidth(), c.getHeight(), 24, 24);
                        fillGraphics.dispose();
                    }

                    Graphics2D textGraphics = (Graphics2D) g.create();
                    textGraphics.translate(0, press * 1.2f);
                    super.paint(textGraphics, c);
                    textGraphics.dispose();
                }
            });
            getModel().addChangeListener(e -> {
                hoverAnimator.animateTo(getModel().isRollover() ? 1f : 0f);
                pressAnimator.animateTo(getModel().isPressed() ? 1f : 0f);
            });
            addPropertyChangeListener("nav.selected", e ->
                    selectedAnimator.animateTo(Boolean.TRUE.equals(e.getNewValue()) ? 1f : 0f));
        }

        @Override
        public Color getForeground() {
            if (selectedAnimator == null) {
                return Color.WHITE;
            }
            int alpha = Math.round(205 + 50 * selectedAnimator.get());
            return new Color(255, 255, 255, Math.min(255, alpha));
        }
    }

    public static Icon navIcon(NavGlyph glyph, int size) {
        return new NavIcon(glyph, size);
    }

    private static final class NavIcon implements Icon {
        private final NavGlyph glyph;
        private final int size;

        private NavIcon(NavGlyph glyph, int size) {
            this.glyph = glyph;
            this.size = size;
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.translate(x, y);
            float scale = size / 18f;
            g2.scale(scale, scale);
            Color iconColor = c == null ? Color.WHITE : c.getForeground();
            g2.setColor(iconColor == null ? Color.WHITE : iconColor);
            switch (glyph) {
                case PLAY -> {
                    Path2D play = new Path2D.Float();
                    play.moveTo(4.5, 2.5);
                    play.lineTo(15, 9);
                    play.lineTo(4.5, 15.5);
                    play.closePath();
                    g2.fill(play);
                }
                case DOWNLOAD -> {
                    g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND,
                            BasicStroke.JOIN_ROUND));
                    g2.drawLine(9, 2, 9, 12);
                    Path2D arrow = new Path2D.Float();
                    arrow.moveTo(4.5, 8);
                    arrow.lineTo(9, 12.5);
                    arrow.lineTo(13.5, 8);
                    g2.draw(arrow);
                    g2.drawLine(3, 15, 15, 15);
                }
                case BOOK -> {
                    g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND,
                            BasicStroke.JOIN_ROUND));
                    g2.draw(new RoundRectangle2D.Float(2.5f, 3f, 13f, 12f, 2.5f, 2.5f));
                    g2.drawLine(9, 4, 9, 14);
                    g2.drawLine(5, 6, 7, 6);
                    g2.drawLine(11, 6, 13, 6);
                }
                case HEART -> {
                    Path2D heart = new Path2D.Float();
                    heart.moveTo(9, 15.5);
                    heart.curveTo(8.4, 14.7, 2.5, 10.8, 2.5, 6.7);
                    heart.curveTo(2.5, 3.9, 4.8, 2.5, 6.7, 2.5);
                    heart.curveTo(8.0, 2.5, 8.8, 3.3, 9.0, 4.2);
                    heart.curveTo(9.2, 3.3, 10.0, 2.5, 11.3, 2.5);
                    heart.curveTo(13.2, 2.5, 15.5, 3.9, 15.5, 6.7);
                    heart.curveTo(15.5, 10.8, 9.6, 14.7, 9.0, 15.5);
                    heart.closePath();
                    g2.fill(heart);
                }
                case GEAR -> {
                    // 齿轮：外圈八个齿 + 中心圆孔，用 AB 二值描边保持清晰。
                    g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND,
                            BasicStroke.JOIN_ROUND));
                    g2.draw(new java.awt.geom.Ellipse2D.Float(3.2f, 3.2f, 11.6f, 11.6f));
                    g2.draw(new java.awt.geom.Ellipse2D.Float(6.8f, 6.8f, 4.4f, 4.4f));
                    for (int i = 0; i < 8; i++) {
                        double angle = Math.toRadians(i * 45);
                        float cos = (float) Math.cos(angle);
                        float sin = (float) Math.sin(angle);
                        g2.drawLine(Math.round(9 + cos * 5.8f), Math.round(9 + sin * 5.8f),
                                Math.round(9 + cos * 7.6f), Math.round(9 + sin * 7.6f));
                    }
                }
                default -> {
                }
            }
            g2.dispose();
        }
    }

    // ==================== 图片与标签 ====================

    /** 远程图标的成功缓存，key 为 URL + 尺寸 + 圆角。 */
    private static final java.util.Map<String, ImageIcon> ICON_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 已确认加载失败的 URL，避免列表滚动时反复重试。 */
    private static final java.util.Set<String> ICON_FAILED =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** 正在加载中的 key，保证同一张图只发一次请求。 */
    private static final java.util.Set<String> ICON_INFLIGHT =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 列表/卡片专用的异步图标：命中缓存立即返回，未命中先给占位图并在后台加载，
     * 加载完成后自动 {@code repaint()} 目标组件。
     *
     * <p>和 {@link #remoteImageIcon} 的区别是它可以在渲染器（每次重绘都会被调用）
     * 里安全使用：不会阻塞事件线程，也不会对同一个 URL 反复发起请求。失败结果
     * 同样会被记住，网络异常时列表不会变成"一直在转"。</p>
     *
     * @param repaintTarget 图标到达后需要重绘的组件，通常传 {@code list} 或卡片本身
     * @return 当前可立即使用的图标（缓存或占位图），不会返回 null（除非占位图缺失）
     */
    public static ImageIcon cachedRemoteIcon(String url, int size, int arc,
                                             String fallbackResource, JComponent repaintTarget) {
        ImageIcon fallback = imageIcon(fallbackResource, size, arc);
        if (url == null || url.isBlank() || size <= 0) {
            return fallback;
        }
        // 个性化设置里可以彻底关闭远程图标，此时只显示本地占位图。
        if (!remoteIconsEnabled()) {
            return fallback;
        }
        String key = url + "|" + size + "|" + arc;
        ImageIcon cached = ICON_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        if (ICON_FAILED.contains(key) || !ICON_INFLIGHT.add(key)) {
            return fallback;
        }
        Async.supplyThen(
                () -> loadRemoteIcon(url, size, arc),
                icon -> {
                    ICON_INFLIGHT.remove(key);
                    if (icon != null) {
                        ICON_CACHE.put(key, icon);
                        if (repaintTarget != null) {
                            repaintTarget.repaint();
                        }
                    } else {
                        ICON_FAILED.add(key);
                    }
                },
                error -> {
                    ICON_INFLIGHT.remove(key);
                    ICON_FAILED.add(key);
                });
        return fallback;
    }

    /** 远程图标总开关；配置读取失败时按允许处理。 */
    private static boolean remoteIconsEnabled() {
        try {
            return cn.lycreeper.core.LauncherConfig.get().isShowRemoteIcons();
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** 同步下载并缩放远程图标；失败返回 null（调用方自己决定占位图）。 */
    private static ImageIcon loadRemoteIcon(String url, int size, int arc) {        try {
            byte[] bytes = Http.getBytes(url, Duration.ofSeconds(20), Http.USER_AGENT);
            BufferedImage source = ImageIO.read(new ByteArrayInputStream(bytes));
            return scaleIcon(source, size, arc);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** 读取 classpath 图片并缩放到指定尺寸，可选圆角裁切。 */
    public static ImageIcon imageIcon(String resourcePath, int size, int arc) {
        if (size <= 0) {
            return null;
        }
        try (InputStream in = UiKit.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                return null;
            }
            BufferedImage source = ImageIO.read(in);
            return scaleIcon(source, size, arc);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * 读取 classpath 图片，按原始比例缩放到指定宽高以内（不拉伸）。
     *
     * <p>用于 Java 咖啡杯这类非正方形的项目图标；返回的 ImageIcon 带透明背景。</p>
     */
    public static ImageIcon fittedImageIcon(String resourcePath, int maxWidth, int maxHeight) {
        if (maxWidth <= 0 || maxHeight <= 0) {
            return null;
        }
        try (InputStream in = UiKit.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                return null;
            }
            BufferedImage source = ImageIO.read(in);
            if (source == null) {
                return null;
            }
            double scale = Math.min((double) maxWidth / source.getWidth(),
                    (double) maxHeight / source.getHeight());
            int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
            int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
            BufferedImage scaled = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2 = scaled.createGraphics();
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2.drawImage(source, 0, 0, width, height, null);
            g2.dispose();
            return new ImageIcon(scaled);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * 后台加载远程图标；URL 为空、网络失败或图片损坏时返回 fallback 资源。
     *
     * <p>本方法会阻塞，必须放在后台线程（例如 {@code Async.supplyThen}）里调用。</p>
     */
    public static ImageIcon remoteImageIcon(String url, int size, int arc, String fallbackResource) {
        ImageIcon fallback = imageIcon(fallbackResource, size, arc);
        if (url == null || url.isBlank() || size <= 0) {
            return fallback;
        }
        try {
            byte[] bytes = Http.getBytes(url, Duration.ofSeconds(20), Http.USER_AGENT);
            BufferedImage source = ImageIO.read(new ByteArrayInputStream(bytes));
            ImageIcon icon = scaleIcon(source, size, arc);
            return icon == null ? fallback : icon;
        } catch (Exception e) {
            return fallback;
        }
    }

    private static ImageIcon scaleIcon(BufferedImage source, int size, int arc) {
        if (source == null || size <= 0) {
            return null;
        }
        BufferedImage scaled = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = scaled.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        if (arc > 0) {
            g2.setClip(new RoundRectangle2D.Float(0, 0, size, size, arc, arc));
        }
        g2.drawImage(source, 0, 0, size, size, null);
        g2.dispose();
        return new ImageIcon(scaled);
    }

    /** 带浅色胶囊背景的小标签。 */
    public static class PillLabel extends JLabel {
        private Color fill;

        public PillLabel(String text, Color fill, Color foreground) {
            super(text);
            this.fill = fill;
            setForeground(foreground);
            setFont(SMALL_BOLD_FONT);
            setOpaque(false);
            setBorder(new EmptyBorder(2, 8, 2, 8));
        }

        public void setFill(Color fill) {
            this.fill = fill;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (fill != null) {
                g2.setColor(fill);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    public static JLabel pill(String text, Color foreground, Color fill) {
        return new PillLabel(text, fill, foreground);
    }

    // ==== APPEND_MARKER ====
}
