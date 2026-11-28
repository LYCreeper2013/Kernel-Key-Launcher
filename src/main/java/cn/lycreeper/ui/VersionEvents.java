package cn.lycreeper.ui;

import javax.swing.SwingUtilities;
import java.util.concurrent.CopyOnWriteArrayList;

/** 界面里的小事件总线，各面板靠它互相通知刷新 */
public final class VersionEvents {

    private static final CopyOnWriteArrayList<Runnable> VERSION_LISTENERS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<Runnable> SETTINGS_LISTENERS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<Runnable> THEME_LISTENERS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<Runnable> PERSONALIZATION_LISTENERS = new CopyOnWriteArrayList<>();

    private VersionEvents() {
    }

    /** 已安装版本列表发生变化（安装 / 删除 / 修复）。 */
    public static void onVersionsChanged(Runnable listener) {
        VERSION_LISTENERS.add(listener);
    }

    /** 设置发生变化（游戏目录、镜像源等）。 */
    public static void onSettingsChanged(Runnable listener) {
        SETTINGS_LISTENERS.add(listener);
    }

    /**
     * 主题色发生变化。
     *
     * 与「设置变化」分开：设置变化会重新扫描 Java 与已安装版本（较重），
     * 而换主题色只需要各面板把自己缓存的颜色别名刷新一遍。
     */
    public static void onThemeChanged(Runnable listener) {
        THEME_LISTENERS.add(listener);
    }

    /** 背景图、背景音乐、窗口透明度、自定义主页这些改了 */
    public static void onPersonalizationChanged(Runnable listener) {
        PERSONALIZATION_LISTENERS.add(listener);
    }

    public static void fireVersionsChanged() {
        dispatch(VERSION_LISTENERS);
    }

    public static void fireSettingsChanged() {
        dispatch(SETTINGS_LISTENERS);
    }

    public static void fireThemeChanged() {
        dispatch(THEME_LISTENERS);
    }

    public static void firePersonalizationChanged() {
        dispatch(PERSONALIZATION_LISTENERS);
    }

    private static void dispatch(CopyOnWriteArrayList<Runnable> listeners) {
        for (Runnable listener : listeners) {
            SwingUtilities.invokeLater(() -> {
                try {
                    listener.run();
                } catch (RuntimeException e) {
                    System.err.println("[KKMCL] 界面事件监听器异常: " + e);
                    e.printStackTrace(System.err);
                }
            });
        }
    }
}
