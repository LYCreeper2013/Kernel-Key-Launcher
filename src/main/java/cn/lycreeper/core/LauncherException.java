package cn.lycreeper.core;

/**
 * 启动器自己的异常，带一条能直接显示给用户的中文消息。
 */
public class LauncherException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public LauncherException(String message) {
        super(message);
    }

    public LauncherException(String message, Throwable cause) {
        super(message, cause);
    }

    /** 包一层，标出是哪一步失败的 */
    public static LauncherException of(String context, Throwable cause) {
        if (cause instanceof LauncherException le) {
            return le;
        }
        String detail = cause == null ? "未知错误" : describe(cause);
        return new LauncherException(context + "失败: " + detail, cause);
    }

    /** 取一句能给用户看的说明 */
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
