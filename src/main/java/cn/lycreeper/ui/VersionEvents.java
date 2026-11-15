package cn.lycreeper.ui;

import javax.swing.SwingUtilities;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 界面内的轻量事件总线。
 *
 * <p>各面板互相独立（启动页、下载页、版本管理对话框…），但"安装了一个新版本"
 * 或"改了设置"之后其它面板必须刷新。这里用最朴素的监听器集合实现，事件
 * 一律切回 Swing 事件线程派发，监听方不需要关心线程问题。</p>
 */
public final class VersionEvents {

    private static final CopyOnWriteArrayList<Runnable> VERSION_LISTENERS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<Runnable> SETTINGS_LISTENERS = new CopyOnWriteArrayList<>();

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

    public static void fireVersionsChanged() {
        dispatch(VERSION_LISTENERS);
    }

    public static void fireSettingsChanged() {
        dispatch(SETTINGS_LISTENERS);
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
