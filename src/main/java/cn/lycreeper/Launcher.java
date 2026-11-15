package cn.lycreeper;

import cn.lycreeper.core.Async;
import cn.lycreeper.ui.MainWindow;
import cn.lycreeper.ui.UiKit;
import javax.swing.SwingUtilities;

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

        // 后台任务异常兜底：不要让异常静默消失
        Async.setErrorHandler(error -> {
            System.err.println("[KKMCL] 后台任务异常: " + error);
            error.printStackTrace(System.err);
        });

        SwingUtilities.invokeLater(() -> {
            UiKit.installGlobalTheme();
            new MainWindow().setVisible(true);
        });
    }
}
