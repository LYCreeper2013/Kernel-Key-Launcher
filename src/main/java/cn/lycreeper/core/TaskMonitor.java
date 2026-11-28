package cn.lycreeper.core;

import java.util.function.Consumer;

/**
 * 长耗时任务向界面反馈进度和日志的通道。
 */
public interface TaskMonitor {

    /** 空监视器，测试和可选参数用 */
    TaskMonitor NULL = new TaskMonitor() {
        @Override
        public void log(String message) {
            System.out.println(message);
        }

        @Override
        public void progress(double fraction) {
        }
    };

    /** 追加一行日志 */
    void log(String message);

    /**
     * 汇报进度
     *
     * @param fraction 0.0 ~ 1.0，负数表示进度未知
     */
    void progress(double fraction);

    /** 当前在做什么，显示在状态栏 */
    default void status(String message) {
        log(message);
    }

    /** 是否已经被取消 */
    default boolean isCancelled() {
        return false;
    }

    /** 已取消就抛异常打断流程 */
    default void checkCancelled() {
        if (isCancelled()) {
            throw new CancelledException();
        }
    }

    /** 子监视器，进度映射到 from~to 区间，取消状态跟父级共享 */
    default TaskMonitor scoped(double from, double to) {
        TaskMonitor parent = this;
        return new TaskMonitor() {
            @Override
            public void log(String message) {
                parent.log(message);
            }

            @Override
            public void progress(double fraction) {
                if (fraction < 0) {
                    parent.progress(-1);
                } else {
                    parent.progress(from + (to - from) * Math.max(0, Math.min(1, fraction)));
                }
            }

            @Override
            public void status(String message) {
                parent.status(message);
            }

            @Override
            public boolean isCancelled() {
                return parent.isCancelled();
            }
        };
    }

    /** 给每条日志加前缀 */
    default TaskMonitor prefixed(String prefix) {
        TaskMonitor parent = this;
        return new TaskMonitor() {
            @Override
            public void log(String message) {
                parent.log(prefix + message);
            }

            @Override
            public void progress(double fraction) {
                parent.progress(fraction);
            }

            @Override
            public void status(String message) {
                parent.status(prefix + message);
            }

            @Override
            public boolean isCancelled() {
                return parent.isCancelled();
            }
        };
    }

    /** 把两个回调包装成监视器，兼容旧代码 */
    static Cancellable of(Consumer<String> logSink, Consumer<Double> progressSink) {
        return new Cancellable(logSink, progressSink);
    }

    /** 只有日志的监视器 */
    static Cancellable ofLog(Consumer<String> logSink) {
        return new Cancellable(logSink, null);
    }

    /** 可取消的监视器实现 */
    final class Cancellable implements TaskMonitor {

        private final Consumer<String> logSink;
        private final Consumer<Double> progressSink;
        private volatile boolean cancelled;

        public Cancellable(Consumer<String> logSink, Consumer<Double> progressSink) {
            this.logSink = logSink;
            this.progressSink = progressSink;
        }

        @Override
        public void log(String message) {
            if (logSink != null) {
                logSink.accept(message);
            }
        }

        @Override
        public void progress(double fraction) {
            if (progressSink != null) {
                progressSink.accept(fraction);
            }
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        public void cancel() {
            this.cancelled = true;
        }

        public void reset() {
            this.cancelled = false;
        }
    }

    /** 任务被取消 */
    class CancelledException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public CancelledException() {
            super("操作已取消");
        }
    }
}
