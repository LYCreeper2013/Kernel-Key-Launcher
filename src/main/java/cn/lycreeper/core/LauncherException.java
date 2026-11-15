package cn.lycreeper.core;

/**
 * 启动器内部的统一受检异常，用来替代到处铺开的
 * {@code new RuntimeException("xxx失败: " + e.getMessage(), e)} 包装。
 *
 * <p>它携带一条面向用户的、可直接显示在 UI 上的中文消息；底层原因保留在
 * {@link #getCause()} 里，便于写日志排查。</p>
 */
public class LauncherException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public LauncherException(String message) {
        super(message);
    }

    public LauncherException(String message, Throwable cause) {
        super(message, cause);
    }

    /** 为消息加上上下文前缀，便于定位是哪一步失败的。 */
    public static LauncherException of(String context, Throwable cause) {
        if (cause instanceof LauncherException le) {
            return le;
        }
        String detail = cause == null ? "未知错误" : describe(cause);
        return new LauncherException(context + "失败: " + detail, cause);
    }

    /** 把异常转成一句对用户友好的说明。 */
    public static String describe(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        String msg = t.getMessage();
        if (msg == null || msg.isBlank()) {
            return t.getClass().getSimpleName();
        }
        return msg;
    }
}
