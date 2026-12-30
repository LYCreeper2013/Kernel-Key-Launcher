package cn.lycreeper.ui;

import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.launch.GameLauncher;
import cn.lycreeper.ui.panels.CoopPanel;
import cn.lycreeper.ui.panels.DownloadPanel;
import cn.lycreeper.ui.panels.KnowledgePanel;
import cn.lycreeper.ui.panels.LauncherPanel;
import cn.lycreeper.ui.panels.SettingsPanel;
import cn.lycreeper.ui.panels.ThanksPanel;
import cn.lycreeper.util.BackgroundMusicPlayer;

import javax.swing.*;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;

/** 主窗口：自绘标题栏 + 胶囊导航 + 内容区。 */
public class MainWindow extends JFrame {

    private static final String[] PAGE_KEYS = {"launch", "coop", "download", "magazine", "thanks", "settings"};
    private static final String[] PAGE_NAMES = {"启动", "联机", "下载", "杂志", "鸣谢", "设置"};
    private static final UiKit.NavGlyph[] PAGE_ICONS = {
            UiKit.NavGlyph.PLAY, UiKit.NavGlyph.CONNECT, UiKit.NavGlyph.DOWNLOAD,
            UiKit.NavGlyph.BOOK, UiKit.NavGlyph.HEART, UiKit.NavGlyph.GEAR
    };

    /** 标题栏高度，也是拖拽热区的高度 */
    private static final int TITLE_BAR_HEIGHT = 56;
    /** 无装饰窗口的缩放热区宽度（像素）。 */
    private static final int RESIZE_MARGIN = 6;
    /** 窗口圆角半径。 */
    private static final int WINDOW_ARC = 16;

    private static final int DIR_NORTH = 1;
    private static final int DIR_SOUTH = 2;
    private static final int DIR_WEST = 4;
    private static final int DIR_EAST = 8;

    private final CardLayout cardLayout = new CardLayout();
    private final JPanel contentPanel = new JPanel(cardLayout);
    private final List<JButton> navButtons = new ArrayList<>();
    /** 窗口根面板，背景图画在它上面 */
    private JPanel rootPanel;
    private JLayeredPane pageHost;
    private PageFadeOverlay pageOverlay;
    private int currentPage = -1;
    /** 当前正在播放的音乐路径，用来判断要不要重播 */
    private String playingMusic = "";
    /** 启动时是否已经处理过自动播放 */
    private boolean startupMusicHandled;

    // 自绘窗口的拖拽/缩放状态
    private int resizeDirection;
    private boolean resizing;
    private boolean moving;
    private Point pressOnScreen;
    private Rectangle pressBounds;

    public MainWindow() {
        // 先装好主题，再创建任何子组件。
        UiKit.installGlobalTheme();
        LauncherConfig config = LauncherConfig.get();

        // 去掉系统装饰，用右上角的圆形最小化/关闭按钮替代原生窗口控制。
        setUndecorated(true);
        setTitle("KKMCL - " + GameLauncher.LAUNCHER_VERSION);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(980, 640));
        setSize(config.getLauncherWidth(), config.getLauncherHeight());
        setLocationRelativeTo(null);
        getContentPane().setBackground(UiKit.BG);

        JPanel root = new JPanel(new BorderLayout()) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                // 缓存解析后的背景图：原来每次重绘都要 stat 文件、建目录，动画会抖
                if (paintBackgroundImage == null) {
                    paintBackgroundImage = BackgroundPainter.image(imagePath());
                }
                LauncherConfig cfg = LauncherConfig.get();
                BackgroundPainter.paint(g2, getWidth(), getHeight(),
                        paintBackgroundImage,
                        cfg.getBackgroundMode(), cfg.getBackgroundDim(), UiKit.BG);
                g2.dispose();
            }

            /** 缓存由 applyPersonalization() 统一失效，避免每帧读盘 */
            private java.awt.image.BufferedImage paintBackgroundImage;

            /** 配置里可能只存了 Kernel 下的文件名 */
            private java.nio.file.Path imagePath() {
                return cn.lycreeper.util.KernelAssets.resolve(
                        LauncherConfig.get().getBackgroundImage());
            }
        };
        root.setBackground(UiKit.BG);
        root.add(createTitleBar(), BorderLayout.NORTH);

        contentPanel.setOpaque(false);
        contentPanel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        LauncherPanel launcherPanel = new LauncherPanel();
        launcherPanel.setPageNavigator(this::navigateToPage);
        contentPanel.add(launcherPanel, PAGE_KEYS[0]);
        contentPanel.add(new CoopPanel(), PAGE_KEYS[1]);
        contentPanel.add(new DownloadPanel(), PAGE_KEYS[2]);
        contentPanel.add(new KnowledgePanel(), PAGE_KEYS[3]);
        contentPanel.add(new ThanksPanel(), PAGE_KEYS[4]);
        contentPanel.add(new SettingsPanel(), PAGE_KEYS[5]);

        // 页面切换时在 contentPanel 上方盖一层旧页面快照并淡出，
        // 形成 PCL 风格的交叉淡入淡出过渡。
        pageHost = new JLayeredPane() {
            @Override
            public void doLayout() {
                contentPanel.setBounds(0, 0, getWidth(), getHeight());
                if (pageOverlay != null) {
                    pageOverlay.setBounds(0, 0, getWidth(), getHeight());
                }
            }
        };
        pageHost.setOpaque(false);
        pageHost.add(contentPanel, Integer.valueOf(JLayeredPane.DEFAULT_LAYER));
        root.add(pageHost, BorderLayout.CENTER);

        setContentPane(root);
        rootPanel = root;
        installNavigationShortcuts();
        selectPage(0);
        applyPersonalization();

        // 设置里改了背景 / 透明度 / 音乐时立刻生效
        VersionEvents.onPersonalizationChanged(this::applyPersonalization);

        // 设置窗口圆角形状（无装饰窗口需手动设置 Shape）。
        setWindowShape();
        addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                setWindowShape();
            }
        });

        // 设置窗口图标（如果找不到就忽略）
        try {
            java.net.URL iconUrl = getClass().getResource("/KKMCL.ico");
            if (iconUrl != null) {
                java.awt.image.BufferedImage iconImg = javax.imageio.ImageIO.read(iconUrl);
                if (iconImg != null) {
                    // 窗口图标交给多分辨率图标承载，任务栏/标题栏缩放时不会糊
                    setIconImage(UiKit.hidpiIcon(iconImg, 48, 48).getImage());
                }
            }
        } catch (Exception e) {
            // 忽略
        }

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                persistWindowSize();
                BackgroundMusicPlayer.stop();
            }
        });

        installWindowChrome();
    }

    /** 为无装饰窗口设置圆角 Shape，使窗口四个角呈圆角。 */
    private void setWindowShape() {
        setShape(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(),
                WINDOW_ARC, WINDOW_ARC));
    }

    /**
     * 应用个性化设置：背景图、窗口透明度、背景音乐。
     *
     * <p>透明度需要系统支持 PERWINDOW_TRANSLUCENT，不支持就忽略，不去报错打扰用户。</p>
     */
    private void applyPersonalization() {
        LauncherConfig config = LauncherConfig.get();

        // 背景图变了要重新读盘
        BackgroundPainter.invalidate();
        if (rootPanel != null) {
            clearCachedBackground(rootPanel);
            UiKit.makePageBackgroundTransparent(rootPanel);
            rootPanel.repaint();
        }

        try {
            GraphicsDevice device = GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .getDefaultScreenDevice();
            boolean supported = device.isWindowTranslucencySupported(
                    GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT);
            setOpacity(supported ? (float) config.getWindowOpacity() : 1f);
        } catch (RuntimeException ignored) {
            // 老显卡/远程桌面下不支持，保持不透明
        }

        String music = config.getBackgroundMusic();
        java.nio.file.Path musicFile = cn.lycreeper.util.KernelAssets.resolve(music);
        String musicPath = musicFile == null ? "" : musicFile.toString();
        boolean startup = !startupMusicHandled;
        startupMusicHandled = true;
        if (startup && !config.isMusicAutoplay()) {
            return;
        }
        if (BackgroundMusicPlayer.isSupported(musicPath)) {
            if (!musicPath.equals(playingMusic)) {
                boolean started = BackgroundMusicPlayer.play(musicPath,
                        config.getMusicVolume(), config.isMusicLoop());
                playingMusic = started ? musicPath : "";
            } else {
                BackgroundMusicPlayer.setVolume(config.getMusicVolume());
            }
        } else if (!musicPath.isBlank() || !music.isBlank()) {
            playingMusic = "";
            BackgroundMusicPlayer.stop();
        }
    }

    /** 清掉 rootPanel 匿名类里缓存的背景图（换了背景图/配置后调用）。 */
    private void clearCachedBackground(JPanel root) {
        try {
            java.lang.reflect.Field field = root.getClass().getDeclaredField("paintBackgroundImage");
            field.setAccessible(true);
            field.set(root, null);
        } catch (ReflectiveOperationException ignored) {
            // 拿不到就靠 BackgroundPainter 自身缓存兜底
        }
    }

    /** 黑白灰扁平标题栏。 */
    private JPanel createTitleBar() {
        JPanel titleBar = new JPanel(new BorderLayout(12, 0)) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(UiKit.PRIMARY);
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setColor(new Color(255, 255, 255, 30));
                g2.drawLine(0, getHeight() - 1, getWidth(), getHeight() - 1);
                g2.dispose();
            }
        };
        titleBar.setOpaque(false);
        titleBar.setPreferredSize(new Dimension(0, TITLE_BAR_HEIGHT));
        titleBar.setBorder(BorderFactory.createEmptyBorder(0, 20, 0, 10));

        titleBar.add(createBrandPanel(), BorderLayout.WEST);
        titleBar.add(createNavPanel(), BorderLayout.CENTER);
        titleBar.add(createHeaderRight(), BorderLayout.EAST);
        return titleBar;
    }

    /** 标题栏右侧：只放窗口控制按钮 */
    private JPanel createHeaderRight() {
        JPanel row = new JPanel();
        row.setOpaque(false);
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));

        JButton minimize = createWindowButton(false);
        minimize.setAlignmentY(Component.CENTER_ALIGNMENT);
        row.add(minimize);

        row.add(Box.createHorizontalStrut(4));

        JButton close = createWindowButton(true);
        close.setAlignmentY(Component.CENTER_ALIGNMENT);
        row.add(close);
        return row;
    }

    private JButton createWindowButton(boolean close) {
        WindowControlButton button = new WindowControlButton(close);
        if (close) {
            button.setName("window-close");
            button.addActionListener(e ->
                    dispatchEvent(new WindowEvent(this, WindowEvent.WINDOW_CLOSING)));
        } else {
            button.setName("window-minimize");
            button.addActionListener(e -> setState(Frame.ICONIFIED));
        }
        return button;
    }

    /** 标题栏左侧的品牌区 */
    private JPanel createBrandPanel() {
        JPanel brand = new JPanel(new GridBagLayout());
        brand.setOpaque(false);

        JLabel title = new JLabel("KKMCL");
        title.setFont(UiKit.font(Font.BOLD, 18));
        title.setForeground(Color.WHITE);
        title.setToolTipText("KKMCL - " + GameLauncher.LAUNCHER_VERSION);

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.anchor = GridBagConstraints.WEST;
        brand.add(title, gbc);
        return brand;
    }

    private JPanel createNavPanel() {
        JPanel nav = new JPanel();
        nav.setOpaque(false);
        nav.setLayout(new BoxLayout(nav, BoxLayout.X_AXIS));
        nav.add(Box.createHorizontalStrut(30));

        for (int i = 0; i < PAGE_NAMES.length; i++) {
            final int index = i;
            JButton button = UiKit.navButton(PAGE_NAMES[i], PAGE_ICONS[i]);
            button.setName("nav-" + PAGE_KEYS[i]);
            button.setAlignmentY(Component.CENTER_ALIGNMENT);
            button.addActionListener(e -> selectPage(index));
            navButtons.add(button);
            nav.add(button);
            nav.add(Box.createHorizontalStrut(5));
        }
        nav.add(Box.createHorizontalGlue());
        return nav;
    }

    /** 按页面 key 跳转，给子面板用 */
    private void navigateToPage(String pageKey) {
        for (int i = 0; i < PAGE_KEYS.length; i++) {
            if (PAGE_KEYS[i].equals(pageKey)) {
                selectPage(i);
                return;
            }
        }
    }

    private void selectPage(int index) {
        if (index < 0 || index >= navButtons.size() || index == currentPage) {
            return;
        }
        // 个性化设置里可以关掉过渡动画，此时直接切换页面。
        boolean animate = LauncherConfig.get().isPageTransition();
        BufferedImage previousPage = animate && currentPage >= 0 ? capturePage() : null;
        cardLayout.show(contentPanel, PAGE_KEYS[index]);
        currentPage = index;

        for (int i = 0; i < navButtons.size(); i++) {
            JButton button = navButtons.get(i);
            // 按钮自己会过渡选中状态，这里不用改前景色
            button.putClientProperty("nav.selected", i == index);
        }

        if (previousPage != null) {
            playPageTransition(previousPage);
        }
    }

    /** 把当前可见页面画进离屏图片，作为淡出用的旧页面快照。 */
    private BufferedImage capturePage() {
        int width = contentPanel.getWidth();
        int height = contentPanel.getHeight();
        if (width <= 0 || height <= 0) {
            return null;
        }
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = image.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                RenderingHints.VALUE_ANTIALIAS_ON);
        contentPanel.printAll(g2);
        g2.dispose();
        return image;
    }

    private void playPageTransition(BufferedImage previousPage) {
        if (pageOverlay != null) {
            pageOverlay.stop();
            pageHost.remove(pageOverlay);
            pageOverlay = null;
        }
        PageFadeOverlay overlay = new PageFadeOverlay(previousPage);
        pageOverlay = overlay;
        pageHost.add(overlay, Integer.valueOf(JLayeredPane.POPUP_LAYER));
        pageHost.revalidate();
        pageHost.repaint();
        overlay.start(() -> {
            if (pageOverlay == overlay) {
                pageHost.remove(overlay);
                pageOverlay = null;
                pageHost.revalidate();
                pageHost.repaint();
            }
        });
    }

    /** 旧页面快照的淡出层；结束后自动移除，不参与鼠标交互。 */
    private static final class PageFadeOverlay extends JComponent {
        private static final int DURATION_MS = 170;
        private final BufferedImage image;
        private float alpha = 1f;
        private Timer timer;

        private PageFadeOverlay(BufferedImage image) {
            this.image = image;
            setOpaque(false);
            setFocusable(false);
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (image == null || alpha <= 0f) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.setComposite(AlphaComposite.SrcOver.derive(
                    Math.max(0f, Math.min(1f, alpha))));
            g2.drawImage(image, 0, 0, getWidth(), getHeight(), null);
            g2.dispose();
        }

        private void start(Runnable onFinished) {
            long startedAt = System.nanoTime();
            timer = new Timer(16, e -> {
                float progress = Math.min(1f,
                        (System.nanoTime() - startedAt) / 1_000_000f / DURATION_MS);
                float eased = 1f - (1f - progress) * (1f - progress) * (1f - progress);
                alpha = 1f - eased;
                repaint();
                if (progress >= 1f) {
                    timer.stop();
                    alpha = 0f;
                    onFinished.run();
                }
            });
            timer.setCoalesce(true);
            timer.start();
        }

        private void stop() {
            if (timer != null) {
                timer.stop();
            }
        }
    }

    private void installNavigationShortcuts() {
        InputMap inputMap = getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap actionMap = getRootPane().getActionMap();
        for (int i = 0; i < PAGE_KEYS.length; i++) {
            final int index = i;
            String actionKey = "nav-page-" + i;
            inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_1 + i, InputEvent.CTRL_DOWN_MASK),
                    actionKey);
            actionMap.put(actionKey, new AbstractAction() {
                @Override
                public void actionPerformed(java.awt.event.ActionEvent e) {
                    selectPage(index);
                }
            });
        }

        // Ctrl+, 是各平台通用的「打开设置」快捷键，在任意页面都生效。
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_COMMA,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()), "nav-settings");
        actionMap.put("nav-settings", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                navigateToPage("settings");
            }
        });
    }

    // ==================== 无装饰窗口的拖拽与缩放 ====================

    /**
     * 去掉系统标题栏后，自行处理标题栏拖动和窗口边缘缩放。
     * 使用全局 AWT 监听器，这样鼠标落在子组件上时也能识别窗口边缘。
     */
    private void installWindowChrome() {
        Toolkit.getDefaultToolkit().addAWTEventListener(this::handleWindowMouseEvent,
                AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK);
    }

    private void handleWindowMouseEvent(AWTEvent event) {
        if (!(event instanceof MouseEvent mouse) || !isShowing()) {
            return;
        }
        Component source = mouse.getComponent();
        Window owner = source instanceof Window window ? window
                : SwingUtilities.getWindowAncestor(source);
        if (owner != this) {
            return;
        }

        switch (mouse.getID()) {
            case MouseEvent.MOUSE_MOVED, MouseEvent.MOUSE_EXITED -> {
                if (!resizing && !moving) {
                    updateResizeCursor(mouse);
                }
            }
            case MouseEvent.MOUSE_PRESSED -> beginWindowAction(mouse);
            case MouseEvent.MOUSE_DRAGGED -> continueWindowAction(mouse);
            case MouseEvent.MOUSE_RELEASED -> endWindowAction();
            default -> {
            }
        }
    }

    private void beginWindowAction(MouseEvent mouse) {
        if (mouse.getButton() != MouseEvent.BUTTON1
                || (getExtendedState() & Frame.MAXIMIZED_BOTH) != 0
                || isInteractive(mouse.getComponent())) {
            return;
        }

        Point point = framePoint(mouse);
        int direction = resizeDirectionAt(point);
        if (direction != 0) {
            resizing = true;
            resizeDirection = direction;
            pressOnScreen = mouse.getLocationOnScreen();
            pressBounds = getBounds();
            return;
        }

        // 标题栏空白处按住就能拖窗口
        if (point.y <= TITLE_BAR_HEIGHT + 2) {
            moving = true;
            pressOnScreen = mouse.getLocationOnScreen();
            pressBounds = getBounds();
        }
    }

    private void continueWindowAction(MouseEvent mouse) {
        if (!resizing && !moving) {
            return;
        }
        Point now = mouse.getLocationOnScreen();
        if (resizing) {
            int dx = now.x - pressOnScreen.x;
            int dy = now.y - pressOnScreen.y;
            Rectangle bounds = new Rectangle(pressBounds);
            if ((resizeDirection & DIR_NORTH) != 0) {
                bounds.y += dy;
                bounds.height -= dy;
            }
            if ((resizeDirection & DIR_SOUTH) != 0) {
                bounds.height += dy;
            }
            if ((resizeDirection & DIR_WEST) != 0) {
                bounds.x += dx;
                bounds.width -= dx;
            }
            if ((resizeDirection & DIR_EAST) != 0) {
                bounds.width += dx;
            }

            Dimension minimum = getMinimumSize();
            if (bounds.width < minimum.width) {
                if ((resizeDirection & DIR_WEST) != 0) {
                    bounds.x = pressBounds.x + pressBounds.width - minimum.width;
                }
                bounds.width = minimum.width;
            }
            if (bounds.height < minimum.height) {
                if ((resizeDirection & DIR_NORTH) != 0) {
                    bounds.y = pressBounds.y + pressBounds.height - minimum.height;
                }
                bounds.height = minimum.height;
            }
            setBounds(bounds);
        } else {
            setLocation(pressBounds.x + now.x - pressOnScreen.x,
                    pressBounds.y + now.y - pressOnScreen.y);
        }
    }

    private void endWindowAction() {
        resizing = false;
        moving = false;
        currentCursorType = Cursor.DEFAULT_CURSOR;
        setCursor(Cursor.getDefaultCursor());
    }

    /** 当前窗口光标类型，避免每次鼠标移动都重复 setCursor（Windows 下较慢）。 */
    private int currentCursorType = Cursor.DEFAULT_CURSOR;

    private void updateResizeCursor(MouseEvent mouse) {
        int direction = resizeDirectionAt(framePoint(mouse));
        int type = direction == 0 ? Cursor.DEFAULT_CURSOR : cursorType(direction);
        if (type == currentCursorType) {
            return;
        }
        currentCursorType = type;
        setCursor(Cursor.getPredefinedCursor(type));
    }

    private Point framePoint(MouseEvent mouse) {
        Component source = mouse.getComponent();
        if (source == this) {
            return mouse.getPoint();
        }
        return SwingUtilities.convertPoint(source, mouse.getPoint(), this);
    }

    private int resizeDirectionAt(Point point) {
        if (!isResizable()
                || (getExtendedState() & Frame.MAXIMIZED_BOTH) != 0
                || point.x < 0 || point.y < 0
                || point.x >= getWidth() || point.y >= getHeight()) {
            return 0;
        }
        int direction = 0;
        if (point.x <= RESIZE_MARGIN) {
            direction |= DIR_WEST;
        }
        if (point.x >= getWidth() - RESIZE_MARGIN - 1) {
            direction |= DIR_EAST;
        }
        if (point.y <= RESIZE_MARGIN) {
            direction |= DIR_NORTH;
        }
        if (point.y >= getHeight() - RESIZE_MARGIN - 1) {
            direction |= DIR_SOUTH;
        }
        return direction;
    }

    private static int cursorType(int direction) {
        return switch (direction) {
            case DIR_NORTH -> Cursor.N_RESIZE_CURSOR;
            case DIR_SOUTH -> Cursor.S_RESIZE_CURSOR;
            case DIR_WEST -> Cursor.W_RESIZE_CURSOR;
            case DIR_EAST -> Cursor.E_RESIZE_CURSOR;
            case DIR_NORTH | DIR_WEST -> Cursor.NW_RESIZE_CURSOR;
            case DIR_NORTH | DIR_EAST -> Cursor.NE_RESIZE_CURSOR;
            case DIR_SOUTH | DIR_WEST -> Cursor.SW_RESIZE_CURSOR;
            case DIR_SOUTH | DIR_EAST -> Cursor.SE_RESIZE_CURSOR;
            default -> Cursor.DEFAULT_CURSOR;
        };
    }

    private static boolean isInteractive(Component component) {
        for (Component current = component; current != null; current = current.getParent()) {
            if (current instanceof AbstractButton
                    || current instanceof JComboBox<?>
                    || current instanceof JTextField
                    || current instanceof JTextArea
                    || current instanceof JTextPane
                    || current instanceof JEditorPane
                    || current instanceof JScrollBar
                    || current instanceof JList<?>
                    || current instanceof JTable
                    || current instanceof JSlider
                    || current instanceof JSpinner) {
                return true;
            }
        }
        return false;
    }

    /** 标题栏右上角的圆形窗口按钮，绘制最小化横线和关闭叉号。 */
    private static final class WindowControlButton extends JButton {

        private static final int SIZE = 34;
        private final boolean close;
        private final UiKit.FloatAnimator hoverAnimator = new UiKit.FloatAnimator(this, 140);
        private final UiKit.FloatAnimator pressAnimator = new UiKit.FloatAnimator(this, 90);

        private WindowControlButton(boolean close) {
            this.close = close;
            setPreferredSize(new Dimension(SIZE, SIZE));
            setMinimumSize(new Dimension(SIZE, SIZE));
            setMaximumSize(new Dimension(SIZE, SIZE));
            setFocusPainted(false);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText(close ? "关闭" : "最小化");
            getModel().addChangeListener(e -> {
                hoverAnimator.animateTo(getModel().isRollover() ? 1f : 0f);
                pressAnimator.animateTo(getModel().isPressed() ? 1f : 0f);
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL,
                    RenderingHints.VALUE_STROKE_PURE);

            float hover = hoverAnimator.get();
            float press = pressAnimator.get();
            int diameter = Math.min(getWidth(), getHeight()) - 2 - Math.round(press * 2f);
            int x = (getWidth() - diameter) / 2;
            int y = (getHeight() - diameter) / 2;

            Color background;
            if (close) {
                background = UiKit.blend(new Color(255, 255, 255, 36), UiKit.DANGER, hover);
                background = UiKit.blend(background, UiKit.DANGER_DARK, press * 0.7f);
            } else {
                int alpha = Math.round(36 + 36 * hover + 24 * press);
                background = new Color(255, 255, 255, Math.min(255, alpha));
            }
            g2.setColor(background);
            g2.fillOval(x, y, diameter, diameter);

            g2.setColor(Color.WHITE);
            g2.setStroke(new BasicStroke(1.8f,
                    BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int centerX = getWidth() / 2;
            int centerY = getHeight() / 2 + Math.round(press * 0.6f);
            if (close) {
                int radius = 5;
                g2.drawLine(centerX - radius, centerY - radius,
                        centerX + radius, centerY + radius);
                g2.drawLine(centerX - radius, centerY + radius,
                        centerX + radius, centerY - radius);
            } else {
                int radius = 6;
                g2.drawLine(centerX - radius, centerY + 1,
                        centerX + radius, centerY + 1);
            }
            g2.dispose();
        }
    }

    /** 把当前窗口大小写入配置（最大化状态不记录）。 */
    private void persistWindowSize() {
        try {
            if ((getExtendedState() & Frame.MAXIMIZED_BOTH) != 0) {
                return;
            }
            LauncherConfig config = LauncherConfig.get();
            config.setLauncherWidth(getWidth());
            config.setLauncherHeight(getHeight());
            config.save();
        } catch (RuntimeException ignored) {
            // 记录窗口大小失败不应影响退出
        }
    }
}
