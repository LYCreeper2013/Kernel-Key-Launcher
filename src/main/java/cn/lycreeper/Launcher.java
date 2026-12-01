package cn.lycreeper;

import cn.lycreeper.core.Async;
import cn.lycreeper.ui.MainWindow;
import cn.lycreeper.ui.UiKit;
import javax.swing.SwingUtilities;

/**
 * @author LYCreeper
 * @version 1.3.0
 */

public class Launcher {
    public static void main(String[] args) {
        System.out.println("JDK 版本: " + System.getProperty("java.version"));
        System.out.println("██╗   ██╗  ██╗   ██╗  ███╗   ███╗    ██████╗   ██╗      ");
        System.out.println("██║ ██╔╝   ██║ ██╔╝   ████╗ ████║  ██╔═════╝   ██║      ");
        System.out.println("█████╔╝    █████╔╝    ██╔████╔██║  ██║         ██║      ");
        System.out.println("██╔═██╗    ██╔═██╗    ██║╚██╔╝██║  ██║         ██║      ");
        System.out.println("██║   ██╗  ██║  ██╗   ██║ ╚═╝ ██║   ╚██████╗   ███████╗ ");
        System.out.println("╚═╝   ╚═╝  ╚═╝   ╚═╝  ╚═╝     ╚═╝    ╚═════╝   ╚══════╝ ");

        // 字体抗锯齿：Swing 在高分屏上更接近原生应用的观感。
        System.setProperty("awt.useSystemAAFontSettings", "on");
        System.setProperty("swing.aatext", "true");

        // 后台任务出错别静默吞掉
        Async.setErrorHandler(error -> {
            System.err.println("[KKMCL] 后台任务异常: " + error);
            error.printStackTrace(System.err);
        });

        SwingUtilities.invokeLater(() -> {
            UiKit.installGlobalTheme();
            // 先在 exe 同级铺好 Kernel 文件夹（背景图 / 音乐 / 主页布局都放这）
            cn.lycreeper.util.KernelAssets.ensure();
            // 老配置里存的绝对路径搬进 Kernel，之后统一存文件名
            cn.lycreeper.util.KernelAssets.migrateConfig();
            new MainWindow().setVisible(true);
        });
    }
}
