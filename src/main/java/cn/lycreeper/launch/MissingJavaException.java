package cn.lycreeper.launch;

import java.io.IOException;

/**
 * 找不到版本要求的 Java，界面靠它提示自动下载。
 */
public class MissingJavaException extends IOException {

    private static final long serialVersionUID = 1L;

    private final int requiredMajor;

    public MissingJavaException(int requiredMajor, String message) {
        super(message);
        this.requiredMajor = requiredMajor;
    }

    /** 需要的大版本号，8、17、21 这种 */
    public int requiredMajor() {
        return requiredMajor;
    }
}
