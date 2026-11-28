package cn.lycreeper.core;

import javax.swing.SwingUtilities;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * 后台任务和 Swing 事件线程的统一入口。
 */
public final class Async {

    private static final ExecutorService POOL = Executors.newVirtualThreadPerTaskExecutor();

    private static volatile Consumer<Throwable> errorHandler;

    private Async() {
    }

    /** 异常处理回调，默认打到标准错误 */
    public static void setErrorHandler(Consumer<Throwable> handler) {
        errorHandler = handler;
    }

    public static void reportError(Throwable error) {
        Consumer<Throwable> handler = errorHandler;
        if (handler != null) {
            handler.accept(error);
        } else {
            System.err.println("[KKMCL] 后台任务异常: " + LauncherException.describe(error));
            error.printStackTrace(System.err);
        }
    }

    /** 后台执行，异常交给全局处理器 */
    public static void run(Runnable task) {
        POOL.execute(() -> {
            try {
                task.run();
            } catch (TaskMonitor.CancelledException e) {
                // 用户主动取消，不算错误
            } catch (Throwable t) {
                reportError(t);
            }
        });
    }

    /** 后台计算并返回 future，异常放在 future 里 */
    public static <T> CompletableFuture<T> supply(Callable<T> task) {
        CompletableFuture<T> future = new CompletableFuture<>();
        POOL.execute(() -> {
            try {
                future.complete(task.call());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        return future;
    }

    /** 在事件线程上执行，已在的话直接跑 */
    public static void onEdt(Runnable action) {
        if (SwingUtilities.isEventDispatchThread()) {
            action.run();
        } else {
            SwingUtilities.invokeLater(action);
        }
    }

    /** 延迟在事件线程上执行，防抖用 */
    public static void laterOnEdt(int delayMillis, Runnable action) {
        javax.swing.Timer timer = new javax.swing.Timer(delayMillis, event -> action.run());
        timer.setRepeats(false);
        timer.start();
    }

    /** 后台算完回到事件线程，出错交给 onError */
    public static <T> void supplyThen(Callable<T> task, Consumer<T> onSuccess, Consumer<Throwable> onError) {
        supply(task).whenComplete((result, error) -> onEdt(() -> {
            if (error != null) {
                Throwable cause = unwrap(error);
                if (onError != null) {
                    onError.accept(cause);
                } else {
                    reportError(cause);
                }
            } else if (onSuccess != null) {
                onSuccess.accept(result);
            }
        }));
    }

    /** 剥掉 CompletionException 之类的包装，拿到真实异常 */
    public static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof java.util.concurrent.CompletionException
                || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    /** 守护线程工厂，线程名带前缀 */
    public static ThreadFactory daemonFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
