package cn.lycreeper.launch;

import java.io.IOException;

/**
 * 找不到满足版本要求的 Java 运行时。
 *
 * <p>单独做成一个异常类型，是为了让界面能识别这种"可以自动修复"的失败：
 * 弹窗询问用户是否由启动器自动下载并安装对应版本的 Java（与 HMCL 的行为一致），
 * 而不是只显示一行错误日志。</p>
 */
public class MissingJavaException extends IOException {

    private static final long serialVersionUID = 1L;

    private final int requiredMajor;

    public MissingJavaException(int requiredMajor, String message) {
        super(message);
        this.requiredMajor = requiredMajor;
    }

    /** 该版本需要的 Java 大版本号（8 / 17 / 21 ...）。 */
    public int requiredMajor() {
        return requiredMajor;
    }
}
