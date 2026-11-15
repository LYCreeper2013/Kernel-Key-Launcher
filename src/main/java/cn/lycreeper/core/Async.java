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
 * 后台任务与 Swing 事件线程的统一入口。
 *
 * <p>原代码到处是裸 {@code new Thread(...)}，没有名字、不是守护线程、无法取消；
 * 更要命的是有些地方直接<b>在事件线程上做磁盘 IO 和子进程调用</b>
 * （例如每次切换版本都会在 EDT 上跑 {@code java -version}），界面会整片假死。
 * 这里把这些规则收进一个地方：</p>
 * <ul>
 *   <li>{@link #run} / {@link #supply} —— 只跑在后台，异常不会静默丢失；</li>
 *   <li>{@link #onEdt} —— 只有它才允许碰 Swing 组件；</li>
 *   <li>{@link #supplyThen} —— 后台计算 + 回主线程消费结果 + 统一错误出口。</li>
 * </ul>
 *
 * <p>后台任务用 Java 21 的虚拟线程：这些都是阻塞式 IO（网络、解压、等进程），
 * 虚拟线程能用极低开销支撑大量并发下载，也让"起个线程"不再有成本顾虑。</p>
 */
public final class Async {

    private static final ExecutorService POOL = Executors.newVirtualThreadPerTaskExecutor();

    private static volatile Consumer<Throwable> errorHandler;

    private Async() {
    }

    /** 未捕获异常的统一出口（默认打到标准错误）。 */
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

    /** 后台执行，不让异常逃逸成无人处理的堆栈。 */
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

    /** 后台执行并返回 future；异常会带在 future 里。 */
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

    /** 在事件线程上执行（若已在事件线程则直接执行，避免无意义排队）。 */
    public static void onEdt(Runnable action) {
        if (SwingUtilities.isEventDispatchThread()) {
            action.run();
        } else {
            SwingUtilities.invokeLater(action);
        }
    }

    /** 延迟在事件线程上执行（用于防抖）。 */
    public static void laterOnEdt(int delayMillis, Runnable action) {
        javax.swing.Timer timer = new javax.swing.Timer(delayMillis, event -> action.run());
        timer.setRepeats(false);
        timer.start();
    }

    /**
     * 后台计算 → 回事件线程消费结果 → 出错走 {@code onError}（或全局处理器）。
     *
     * <p>这是面板里最常用的形式：不再需要手写 {@code new Thread} +
     * {@code SwingUtilities.invokeLater} 的组合，也不会出现"后台线程直接 setText"。</p>
     */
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

    /** 剥离 {@code CompletionException}/{@code ExecutionException} 外壳，拿到真实异常。 */
    public static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof java.util.concurrent.CompletionException
                || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    /** 供需要自定义线程名的场景使用的守护线程工厂。 */
    public static ThreadFactory daemonFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
