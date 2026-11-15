package cn.lycreeper.core;

import java.util.function.Consumer;

/**
 * 一次长耗时任务（安装、下载、启动）向界面反馈进度与日志的通道。
 *
 * <p>替代原先散落的 {@code Consumer<String> logCallback} +
 * {@code Consumer<Integer> progressCallback} 双回调组合：</p>
 * <ul>
 *   <li>进度统一为 {@code 0.0 ~ 1.0} 的分数，负数表示"不确定进度"；</li>
 *   <li>内建取消标志，长时间下载/安装可以中断；</li>
 *   <li>实现方负责切回 Swing 事件线程，业务代码不需要关心线程问题。</li>
 * </ul>
 */
public interface TaskMonitor {

    /** 什么都不做的监视器，便于测试与可选参数。 */
    TaskMonitor NULL = new TaskMonitor() {
        @Override
        public void log(String message) {
            System.out.println(message);
        }

        @Override
        public void progress(double fraction) {
        }
    };

    /** 追加一行日志。 */
    void log(String message);

    /**
     * 汇报进度。
     *
     * @param fraction {@code 0.0 ~ 1.0}；传负数表示进度未知（进度条显示滚动动画）
     */
    void progress(double fraction);

    /** 汇报当前正在做什么（比日志更"临时"，可显示在状态栏）。 */
    default void status(String message) {
        log(message);
    }

    /** 任务是否已被请求取消。实现方需要保证线程可见性。 */
    default boolean isCancelled() {
        return false;
    }

    /** 在取消时抛出，用于中断流程。 */
    default void checkCancelled() {
        if (isCancelled()) {
            throw new CancelledException();
        }
    }

    /**
     * 派生出子任务的监视器：日志/状态直接透传，进度被线性映射到
     * {@code [from, to]} 区间，取消状态与父任务共享。
     *
     * <p>这样安装流程就能把"下载库占 25%~55%"这类区间表达出来，
     * 而不用手工在每个子步骤里做乘加换算。</p>
     */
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

    /** 在每条日志前加统一前缀，便于区分子任务。 */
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

    /** 把一个日志回调 + 百分比回调包装成监视器（兼容旧代码）。 */
    static Cancellable of(Consumer<String> logSink, Consumer<Double> progressSink) {
        return new Cancellable(logSink, progressSink);
    }

    /** 只有日志、没有进度的监视器。 */
    static Cancellable ofLog(Consumer<String> logSink) {
        return new Cancellable(logSink, null);
    }

    /** 可取消的监视器实现。 */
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

    /** 任务被取消。 */
    class CancelledException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public CancelledException() {
            super("操作已取消");
        }
    }
}
