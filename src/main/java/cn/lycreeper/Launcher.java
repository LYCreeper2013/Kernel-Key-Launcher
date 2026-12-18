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
        // 字体抗锯齿
        System.setProperty("awt.useSystemAAFontSettings", "on");
        System.setProperty("swing.aatext", "true");

        // 非静默吞
        Async.setErrorHandler(error -> {
            System.err.println("[KKMCL] 后台任务异常: " + error);
            error.printStackTrace(System.err);
        });

        SwingUtilities.invokeLater(() -> {
            UiKit.installGlobalTheme();
            //铺 Kernel 文件夹
            cn.lycreeper.util.KernelAssets.ensure();
            cn.lycreeper.util.KernelAssets.migrateConfig();
            new MainWindow().setVisible(true);
        });
    }
}
