package cn.lycreeper.net;

import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.core.TaskMonitor;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * 启动器唯一的 HTTP 出入口，共享连接池，带重试和镜像回退。
 */
public final class Http {

    /** Modrinth 要求 UA 里带项目地址，不然可能 403 */
    public static final String USER_AGENT =
            "KKMCL/1.1.0 (Minecraft Launcher; +https://github.com/LYCreeper2013/Kernel-Key-Minecraft-Launcher-Version)";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(20);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofSeconds(180);
    private static final int MAX_ATTEMPTS = 3;
    private static final long RETRY_BASE_DELAY_MS = 600L;
    private static final int BUFFER_SIZE = 1 << 16;
    /** 进度上报间隔（纳秒），别每读 64KB 就刷一次 UI */
    private static final long PROGRESS_THROTTLE_NS = 80_000_000L;

    /** 下载卡住多久算超时，超过就关流重试 */
    private static final long STALL_TIMEOUT_MS = 15_000L;

    /** 官方前缀 → 镜像前缀，只替换前缀 */
    private static final String[][] MIRROR_MAP = {
            {"https://launchermeta.mojang.com", "https://bmclapi2.bangbang93.com"},
            {"https://launcher.mojang.com", "https://bmclapi2.bangbang93.com"},
            {"https://piston-meta.mojang.com", "https://bmclapi2.bangbang93.com"},
            {"https://piston-data.mojang.com", "https://bmclapi2.bangbang93.com"},
            {"https://libraries.minecraft.net", "https://bmclapi2.bangbang93.com/maven"},
            {"https://resources.download.minecraft.net", "https://bmclapi2.bangbang93.com/assets"},
            {"https://maven.minecraftforge.net", "https://bmclapi2.bangbang93.com/maven"},
            {"https://maven.fabricmc.net", "https://bmclapi2.bangbang93.com/maven"},
            {"https://meta.fabricmc.net", "https://bmclapi2.bangbang93.com/fabric-meta"},
            {"https://files.minecraftforge.net", "https://bmclapi2.bangbang93.com/forge"},
    };

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private Http() {
    }

    public static HttpClient client() {
        return CLIENT;
    }

    // ==================== 镜像 ====================

    /** 按配置把官方 URL 换成镜像，没开镜像就原样返回 */
    public static String mirrorUrl(String url) {
        if (url == null || !LauncherConfig.get().isMirrorEnabled()) {
            return url;
        }
        String mirrored = mirrorUrlForced(url);
        return mirrored == null ? url : mirrored;
    }

    /** 不管配置直接给镜像地址，没映射返回 null */
    public static String mirrorUrlForced(String url) {
        if (url == null) {
            return null;
        }
        for (String[] pair : MIRROR_MAP) {
            if (url.startsWith(pair[0])) {
                return pair[1] + url.substring(pair[0].length());
            }
        }
        return null;
    }

    // ==================== 文本 / JSON ====================

    public static String getString(String url) throws IOException {
        return getString(url, REQUEST_TIMEOUT);
    }

    public static String getString(String url, Duration timeout) throws IOException {
        return getString(url, timeout, USER_AGENT);
    }

    /** 用指定的 User-Agent 取文本 */
    public static String getString(String url, Duration timeout, String userAgent) throws IOException {
        return withRetry(url, () -> {
            HttpResponse<String> response = send(builder(url, timeout, userAgent).GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            ensureSuccess(response.statusCode(), url);
            return response.body();
        });
    }

    public static JsonObject getJson(String url) throws IOException {
        String body = getString(url);
        try {
            return JsonParser.parseString(body).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("返回内容不是合法 JSON: " + url, e);
        }
    }

    public static byte[] getBytes(String url) throws IOException {
        return getBytes(url, REQUEST_TIMEOUT, USER_AGENT);
    }

    /** 用自定义 User-Agent 取字节，minecraft.net 头图用 */
    public static byte[] getBytes(String url, Duration timeout, String userAgent) throws IOException {
        return withRetry(url, () -> {
            HttpResponse<byte[]> response = send(builder(url, timeout, userAgent).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            ensureSuccess(response.statusCode(), url);
            return response.body();
        });
    }

    /** 表单 POST，OAuth 用 */
    public static String postForm(String url, String formBody) throws IOException {
        return post(url, "application/x-www-form-urlencoded", formBody);
    }

    /** JSON POST */
    public static String postJson(String url, String jsonBody) throws IOException {
        return post(url, "application/json", jsonBody);
    }

    public static String post(String url, String contentType, String body) throws IOException {
        // POST 不自动重试，认证请求重试容易触发风控
        HttpResponse<String> response = send(
                builder(url, REQUEST_TIMEOUT)
                        .header("Content-Type", contentType)
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return response.body();
    }

    /** POST 后连响应一起返回，方便读 OAuth 错误码 */
    public static HttpResponse<String> postForResponse(String url, String contentType, String body) throws IOException {
        return send(builder(url, REQUEST_TIMEOUT)
                        .header("Content-Type", contentType)
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    // ==================== 下载 ====================

    /** 单个待下载文件 */
    public record DownloadRequest(String url, Path target, String sha1, long size) {

        public static DownloadRequest of(String url, Path target) {
            return new DownloadRequest(url, target, null, 0L);
        }

        public static DownloadRequest of(String url, Path target, String sha1, long size) {
            return new DownloadRequest(url, target, sha1, size);
        }
    }

    /** 简单下载，不校验 */
    public static void download(String url, Path target, TaskMonitor monitor) throws IOException {
        download(url, target, null, 0L, monitor, -1, -1);
    }

    /**
     * 下载并校验。
     *
     * @param sha1 期望 sha1，可为 null
     * @param size 期望大小，0 表示不校验
     * @param monitor 进度回调
     * @param from 进度起点
     * @param to 进度终点
     */
    public static void download(String url, Path target, String sha1, long size,
                                TaskMonitor monitor, double from, double to) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        boolean verify = LauncherConfig.get().isVerifyDownloads() && sha1 != null && !sha1.isBlank();
        if (Files.isRegularFile(target)) {
            if (verify) {
                if (sha1Matches(target, sha1)) {
                    report(monitor, from, to, 1, 1, size);
                    return;
                }
            } else if (size <= 0 || fileSize(target) == size) {
                report(monitor, from, to, 1, 1, size);
                return;
            }
        }

        String primary = mirrorUrl(url);
        String backup = mirrorUrlForced(url);
        try {
            fetchToFile(primary, target, size, monitor, from, to);
        } catch (IOException first) {
            if (backup != null && !backup.equals(primary)) {
                // 官方源失败就自动切镜像，用户不用改设置
                monitor.log("下载失败（" + describe(first) + "），改用镜像源重试 ...");
                fetchToFile(backup, target, size, monitor, from, to);
            } else if (!primary.equals(url)) {
                monitor.log("从镜像源下载失败（" + describe(first) + "），回退官方源重试...");
                fetchToFile(url, target, size, monitor, from, to);
            } else {
                throw first;
            }
        }

        if (verify && !sha1Matches(target, sha1)) {
            Files.deleteIfExists(target);
            throw new IOException("文件校验失败（sha1 不匹配）: " + target.getFileName());
        }
    }

    /**
     * 并发下载一批小文件，进度只报已完成文件数
     *
     * @param failFast true 表示一个失败就停
     * @return 失败的文件数
     */
    public static int downloadAll(List<DownloadRequest> requests, boolean failFast, TaskMonitor monitor)
            throws IOException {
        if (requests == null || requests.isEmpty()) {
            return 0;
        }
        int total = requests.size();
        int threads = Math.max(1, Math.min(LauncherConfig.get().getDownloadThreads(), total));
        ExecutorService pool = Executors.newFixedThreadPool(threads, daemonFactory("kkmcl-download"));
        AtomicInteger finished = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        AtomicReference<IOException> firstError = new AtomicReference<>();
        try {
            List<Future<?>> futures = new ArrayList<>(total);
            for (DownloadRequest request : requests) {
                futures.add(pool.submit(() -> {
                    if (monitor.isCancelled() || (failFast && firstError.get() != null)) {
                        return;
                    }
                    try {
                        download(request.url(), request.target(), request.sha1(), request.size(),
                                TaskMonitor.NULL, -1, -1);
                    } catch (IOException e) {
                        failed.incrementAndGet();
                        firstError.compareAndSet(null, e);
                        monitor.log("下载失败: " + request.target().getFileName() + " - " + describe(e));
                    }
                    int done = finished.incrementAndGet();
                    monitor.progress((double) done / total);
                }));
            }
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("下载被中断", e);
                } catch (java.util.concurrent.ExecutionException e) {
                    firstError.compareAndSet(null, new IOException(describe(e.getCause()), e.getCause()));
                }
            }
        } finally {
            pool.shutdownNow();
        }

        monitor.checkCancelled();

        IOException error = firstError.get();
        if (error != null && failFast) {
            throw error;
        }
        if (error != null) {
            monitor.log("共有 " + failed.get() + " 个文件下载失败（已跳过）");
        }
        return failed.get();
    }

    private static void fetchToFile(String url, Path target, long expectedSize, TaskMonitor monitor,
                                    double from, double to) throws IOException {
        // 同一个源只再试一次，剩下的交给切镜像
        withRetry(url, 2, () -> {
            fetchToFileOnce(url, target, expectedSize, monitor, from, to);
            return null;
        });
    }

    private static void fetchToFileOnce(String url, Path target, long expectedSize, TaskMonitor monitor,
                                        double from, double to) throws IOException {
        HttpRequest request = builder(url, DOWNLOAD_TIMEOUT).GET().build();
        HttpResponse<InputStream> response;
        response = send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != 200) {
            closeQuietly(response.body());
            throw new HttpStatusException(response.statusCode(), url);
        }

        long total = response.headers().firstValueAsLong("content-length").orElse(expectedSize);
        Path part = target.resolveSibling(target.getFileName() + ".part");
        InputStream in = response.body();
        java.util.concurrent.atomic.AtomicLong lastActivity =
                new java.util.concurrent.atomic.AtomicLong(System.nanoTime());
        Thread watchdog = stallWatchdog(in, lastActivity);
        boolean success = false;
        try (in;
             OutputStream out = Files.newOutputStream(part,
                     StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            long read = 0;
            long lastReport = 0;
            int n;
            while ((n = in.read(buffer)) != -1) {
                lastActivity.set(System.nanoTime());
                monitor.checkCancelled();
                out.write(buffer, 0, n);
                read += n;
                long now = System.nanoTime();
                if (now - lastReport >= PROGRESS_THROTTLE_NS) {
                    lastReport = now;
                    report(monitor, from, to, read, total, expectedSize);
                }
            }
            out.flush();
            success = true;
        } finally {
            watchdog.interrupt();
            if (!success) {
                // 取消或失败别留半截文件
                try {
                    Files.deleteIfExists(part);
                } catch (IOException ignored) {
                    // 忽略
                }
            }
        }

        try {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        }
        report(monitor, from, to, 1, 1, expectedSize);
    }

    /** 卡住超过 STALL_TIMEOUT_MS 就关流，叫醒 read() */
    private static Thread stallWatchdog(InputStream in, java.util.concurrent.atomic.AtomicLong lastActivity) {
        Thread watchdog = new Thread(() -> {
            try {
                while (true) {
                    Thread.sleep(1_000L);
                    if (System.nanoTime() - lastActivity.get() >= STALL_TIMEOUT_MS * 1_000_000L) {
                        closeQuietly(in);
                        return;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "kkmcl-download-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        return watchdog;
    }

    // ==================== 校验 ====================

    public static boolean sha1Matches(Path file, String expectedSha1) {
        if (expectedSha1 == null || expectedSha1.isBlank() || !Files.isRegularFile(file)) {
            return false;
        }
        try {
            return sha1(file).equalsIgnoreCase(expectedSha1.trim());
        } catch (IOException e) {
            return false;
        }
    }

    public static String sha1(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("当前 JVM 不支持 SHA-1", e);
        }
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            int n;
            while ((n = in.read(buffer)) != -1) {
                digest.update(buffer, 0, n);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static long fileSize(Path path) {
        try {
            return Files.size(path);
        } catch (IOException e) {
            return -1;
        }
    }

    // ==================== 内部工具 ====================

    private static HttpRequest.Builder builder(String url, Duration timeout) {
        return builder(url, timeout, USER_AGENT);
    }

    private static HttpRequest.Builder builder(String url, Duration timeout, String userAgent) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("非法 URL: " + url, e);
        }
        String ua = userAgent == null || userAgent.isBlank() ? USER_AGENT : userAgent;
        return HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("User-Agent", ua)
                .header("Accept-Encoding", "identity");
    }

    private static <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException {
        try {
            return CLIENT.send(request, handler);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("请求被中断: " + request.uri(), e);
        }
    }

    private static void ensureSuccess(int status, String url) throws IOException {
        if (status < 200 || status >= 300) {
            throw new HttpStatusException(status, url);
        }
    }

    private static <T> T withRetry(String url, IoSupplier<T> action) throws IOException {
        return withRetry(url, MAX_ATTEMPTS, action);
    }

    private static <T> T withRetry(String url, int maxAttempts, IoSupplier<T> action) throws IOException {
        IOException last = null;
        for (int attempt = 1; attempt <= Math.max(1, maxAttempts); attempt++) {
            try {
                return action.get();
            } catch (IOException e) {
                last = e;
                if (attempt == maxAttempts || !isRetryable(e)) {
                    break;
                }
                sleepQuietly(RETRY_BASE_DELAY_MS * attempt);
            }
        }
        throw last == null ? new IOException("请求失败: " + url) : last;
    }

    private static boolean isRetryable(IOException e) {
        if (e instanceof HttpStatusException status) {
            // 4xx 是请求本身的问题，重试没用
            return status.status() < 400 || status.status() >= 500;
        }
        return true;
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void report(TaskMonitor monitor, double from, double to, long read, long total,
                               long expectedSize) {
        if (monitor == null || from < 0) {
            return;
        }
        long denom = total > 0 ? total : expectedSize;
        if (denom <= 0) {
            monitor.progress(-1);
            return;
        }
        double ratio = Math.min(1.0, (double) read / denom);
        monitor.progress(from + (to - from) * ratio);
    }

    private static String describe(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        String message = t.getMessage();
        return message == null || message.isBlank() ? t.getClass().getSimpleName() : message;
    }

    private static ThreadFactory daemonFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    private static void closeQuietly(InputStream stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (IOException ignored) {
                // 忽略
            }
        }
    }

    @FunctionalInterface
    private interface IoSupplier<T> {
        T get() throws IOException;
    }

    /** 非 2xx 响应 */
    public static class HttpStatusException extends IOException {

        private static final long serialVersionUID = 1L;

        private final int status;

        public HttpStatusException(int status, String url) {
            super("HTTP " + status + " - " + url);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    /** 自定义重试策略的入口 */
    public static <T> T retrying(String url, Supplier<T> action) throws IOException {
        return withRetry(url, action::get);
    }
}
