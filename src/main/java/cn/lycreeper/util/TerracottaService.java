package cn.lycreeper.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 陶瓦进程与本地 HTTP 接口。
 *
 * <p>启动参数和 HMCL 一致：{@code terracotta --hmcl <端口文件>}，
 * 陶瓦会往这个文件里写 {@code {"port": 12345}}，比解析 stdout 靠谱。</p>
 *
 * <p>建房 / 加入都要带 {@code player} 和可选的 {@code public_nodes}
 * （中转节点列表来自 {@code terracotta.glavo.site/nodes}）。</p>
 */
public final class TerracottaService {

    private static final String NODE_LIST_URL = "https://terracotta.glavo.site/nodes";
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static volatile List<String> cachedNodes;

    private Process process;
    private int port;
    private boolean ownsProcess;
    private Consumer<String> logSink;

    public void setLogSink(Consumer<String> sink) {
        this.logSink = sink;
    }

    private void log(String message) {
        if (logSink != null) {
            logSink.accept(message);
        }
    }

    public int port() {
        return port;
    }

    public boolean isRunning() {
        return port > 0;
    }

    public String webUrl() {
        return port > 0 ? "http://127.0.0.1:" + port + "/" : "";
    }

    // ==================== 启动 ====================

    /**
     * 启动陶瓦并等它把端口写出来。
     *
     * @param executable 主程序
     * @param timeoutMs  最多等多久
     * @return 拿到端口返回 true
     */
    public boolean launch(Path executable, long timeoutMs) {
        stop();
        if (executable == null || !Files.isRegularFile(executable)) {
            log("找不到陶瓦主程序");
            return false;
        }
        Path portFile;
        try {
            Path temp = Files.createTempDirectory("kkmcl-terracotta-");
            portFile = temp.resolve("http");
        } catch (IOException e) {
            log("建临时目录失败：" + e.getMessage());
            return false;
        }

        ProcessBuilder builder = new ProcessBuilder(
                executable.toAbsolutePath().toString(), "--hmcl", portFile.toString());
        builder.directory(executable.toAbsolutePath().getParent().toFile());
        builder.redirectErrorStream(true);
        try {
            process = builder.start();
        } catch (IOException e) {
            log("启动失败：" + e.getMessage());
            return false;
        }
        ownsProcess = true;
        startPump(process);

        long deadline = System.currentTimeMillis() + timeoutMs;
        long exitedAt = -1;
        while (System.currentTimeMillis() < deadline) {
            Optional<Integer> parsed = readPort(portFile);
            if (parsed.isPresent()) {
                port = parsed.get();
                // 已经有陶瓦在跑时，这个进程写完端口就退了，不算我们启动的
                try {
                    if (process.waitFor(800, TimeUnit.MILLISECONDS)) {
                        ownsProcess = false;
                        log("已有陶瓦在运行，连到它的端口 " + port);
                    } else {
                        log("本地端口 " + port);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return true;
            }
            if (!process.isAlive()) {
                if (exitedAt < 0) {
                    exitedAt = System.currentTimeMillis();
                } else if (System.currentTimeMillis() - exitedAt >= 10_000) {
                    log("陶瓦启动后退出了，退出码 " + process.exitValue());
                    stop();
                    return false;
                }
            }
            try {
                TimeUnit.MILLISECONDS.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        log("等了 " + (timeoutMs / 1000) + " 秒还没拿到端口");
        stop();
        return false;
    }

    private static Optional<Integer> readPort(Path portFile) {
        if (!Files.isRegularFile(portFile)) {
            return Optional.empty();
        }
        try {
            String text = Files.readString(portFile, StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                return Optional.empty();
            }
            JsonObject json = JsonParser.parseString(text).getAsJsonObject();
            if (json.has("port")) {
                int value = json.get("port").getAsInt();
                return value > 0 ? Optional.of(value) : Optional.empty();
            }
        } catch (Exception ignored) {
            // 文件可能正写到一半，下次再读
        }
        return Optional.empty();
    }

    private void startPump(Process target) {
        Thread thread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    target.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    log(line);
                }
            } catch (IOException ignored) {
                // 进程结束
            }
        }, "terracotta-output");
        thread.setDaemon(true);
        thread.start();
    }

    /** 停掉自己启动的进程（含 easytier 子进程） */
    public synchronized void stop() {
        Process target = process;
        boolean owned = ownsProcess;
        process = null;
        port = 0;
        ownsProcess = false;
        if (!owned) {
            if (target != null) {
                log("这个陶瓦是别的程序启动的，只断开连接");
            }
            return;
        }
        if (target == null) {
            return;
        }
        try {
            target.descendants().forEach(ProcessHandle::destroy);
            target.destroy();
            if (!target.waitFor(3, TimeUnit.SECONDS)) {
                target.descendants().forEach(ProcessHandle::destroyForcibly);
                target.destroyForcibly();
            }
            log("陶瓦已关闭");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ==================== 接口 ====================

    public JsonObject state() {
        String body = get("/state");
        if (body == null) {
            return null;
        }
        try {
            return JsonParser.parseString(body).getAsJsonObject();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 创建房间：/state/scanning?player=&public_nodes=… */
    public boolean scanning(String player, List<String> nodes) {
        return get(buildUrl("/state/scanning", queries(player, nodes))) != null;
    }

    /** 加入房间：/state/guesting?room=&player=&public_nodes=… */
    public boolean guesting(String room, String player, List<String> nodes) {
        List<String[]> query = queries(player, nodes);
        query.add(0, new String[]{"room", room});
        return get(buildUrl("/state/guesting", query)) != null;
    }

    /** 回到空闲：/state/ide */
    public boolean setWaiting() {
        return get("/state/ide") != null;
    }

    /** 拉运行日志：/log?fetch=true */
    public String fetchLog() {
        return get("/log?fetch=true");
    }

    private List<String[]> queries(String player, List<String> nodes) {
        List<String[]> query = new ArrayList<>();
        if (player != null && !player.isBlank()) {
            query.add(new String[]{"player", player});
        }
        if (nodes != null) {
            for (String node : nodes) {
                query.add(new String[]{"public_nodes", node});
            }
        }
        return query;
    }

    private static String buildUrl(String path, List<String[]> query) {
        if (query.isEmpty()) {
            return path;
        }
        StringBuilder sb = new StringBuilder(path).append('?');
        for (int i = 0; i < query.size(); i++) {
            if (i > 0) {
                sb.append('&');
            }
            sb.append(encode(query.get(i)[0])).append('=').append(encode(query.get(i)[1]));
        }
        return sb.toString();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private String get(String path) {
        if (port <= 0) {
            return null;
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create("http://127.0.0.1:" + port + path))
                        .timeout(Duration.ofMillis(2000))
                        .GET()
                        .build();
                HttpResponse<String> response = CLIENT.send(request,
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (response.statusCode() == 200) {
                    return response.body();
                }
                if (response.statusCode() == 400) {
                    return null;
                }
            } catch (IOException | InterruptedException | RuntimeException e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
        return null;
    }

    // ==================== 公共节点 ====================

    /**
     * 取中转节点列表，失败返回空列表（陶瓦会用默认节点）。
     *
     * <p>节点格式：{@code [{"url": "tcp://...", "region": "CN"}]}；
     * region 为空表示通用，非空时要和本机区域一致。</p>
     */
    public static List<String> publicNodes() {
        List<String> cached = cachedNodes;
        if (cached != null) {
            return cached;
        }
        List<String> result = new ArrayList<>();
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(NODE_LIST_URL))
                    .timeout(Duration.ofSeconds(20))
                    .header("User-Agent", cn.lycreeper.net.Http.USER_AGENT)
                    .GET()
                    .build();
            HttpResponse<String> response = CLIENT.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 200) {
                JsonElement root = JsonParser.parseString(response.body());
                if (root.isJsonArray()) {
                    JsonArray array = root.getAsJsonArray();
                    Set<String> nodes = new LinkedHashSet<>();
                    for (JsonElement element : array) {
                        if (!element.isJsonObject()) {
                            continue;
                        }
                        JsonObject node = element.getAsJsonObject();
                        String url = node.has("url") ? node.get("url").getAsString() : "";
                        String region = node.has("region") && !node.get("region").isJsonNull()
                                ? node.get("region").getAsString() : "";
                        if (url.isBlank()) {
                            continue;
                        }
                        if (region.isBlank()
                                || region.equalsIgnoreCase(currentRegion())) {
                            nodes.add(url);
                        }
                    }
                    result.addAll(nodes);
                }
            }
        } catch (IOException | InterruptedException | RuntimeException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            result.clear();
        }
        cachedNodes = List.copyOf(result);
        return cachedNodes;
    }

    private static String currentRegion() {
        return TerracottaMetadata.isChineseRegion() ? "CN" : "GLOBAL";
    }

    /** 清掉节点缓存（比如换网络后重试） */
    public static void clearNodeCache() {
        cachedNodes = null;
    }

    /** 平台标签，日志里用 */
    public static String platform() {
        return System.getProperty("os.name", "")
                + " " + System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
    }
}