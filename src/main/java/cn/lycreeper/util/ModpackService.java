package cn.lycreeper.util;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.swing.SwingUtilities;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.core.TaskMonitor;
import cn.lycreeper.version.LoaderInstaller;
import cn.lycreeper.version.LoaderType;
import cn.lycreeper.version.VersionInstaller;

public class ModpackService {
    private static final String MODRINTH_API = "https://api.modrinth.com/v2";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final HttpClient httpClient;
    private final String gameDir;

    public ModpackService(String gameDir) {
        this.gameDir = gameDir;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    // ========== 数据模型 ==========

    public static class ModpackInfo {
        public String id;
        public String slug;
        public String title;
        public String description;
        public String author;
        public int downloads;
        public int follows;
        public String iconUrl;
        public List<String> versions = new ArrayList<>();
        public List<String> gameVersions = new ArrayList<>();
        public List<String> loaders = new ArrayList<>();
        public String datePublished;
        public String dateUpdated;
        public String source;
        /** 麦块开放 API 提供的中文标题 */
        public String titleZh = "";
        /** 麦块开放 API 提供的中文简介 */
        public String descriptionZh = "";

        /** 界面上显示的名称：有中文标题就用中文 */
        public String getDisplayTitle() {
            return titleZh == null || titleZh.isBlank() ? title : titleZh;
        }

        /** 中文标题与原名不同时，把原名作为副标题 */
        public String getAltTitle() {
            if (titleZh == null || titleZh.isBlank()) {
                return "";
            }
            return titleZh.equalsIgnoreCase(title) ? "" : title;
        }

        public String getDisplayDescription() {
            return descriptionZh == null || descriptionZh.isBlank() ? description : descriptionZh;
        }

        public String getShortDescription() {
            String source = getDisplayDescription();
            if (source == null || source.isEmpty()) return "暂无描述";
            String shortDesc = source.length() > 100 ? source.substring(0, 100) + "..." : source;
            return shortDesc.replace("\n", " ");
        }

        public String getFormattedDownloads() {
            return String.format("%,d", downloads);
        }
    }

    public static class ModpackVersion {
        public String id;
        public String name;
        public String versionNumber;
        /** release / beta / alpha */
        public String versionType = "release";
        public List<String> gameVersions = new ArrayList<>();
        public List<String> loaders = new ArrayList<>();
        public List<ModpackFile> files = new ArrayList<>();
        public String datePublished;
        public List<Dependency> dependencies = new ArrayList<>();
    }

    public static class ModpackFile {
        public String url;
        public String filename;
        public long size;
        public String sha1;
        public boolean primary;
    }

    public static class Dependency {
        public String projectId;
        public String versionId;
        public String dependencyType;
    }

    public static class DownloadProgress {
        public long bytesReceived;
        public long totalBytes;
        public double percentage;
        public String fileName;
        public String status;

        public String getProgressText() {
            if (totalBytes > 0) {
                return String.format("%.1f%% (%s/%s)", percentage, formatSize(bytesReceived), formatSize(totalBytes));
            }
            return formatSize(bytesReceived) + " 已下载";
        }

        private String formatSize(long bytes) {
            if (bytes < 1024) return bytes + " B";
            if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
            if (bytes < 1024 * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024));
            return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
        }
    }

    // ========== 搜索整合包 ==========

    public CompletableFuture<List<ModpackInfo>> searchModpacksAsync(String query, int limit, int offset) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Map<String, String> params = new HashMap<>();
                params.put("query", query);
                params.put("limit", String.valueOf(limit));
                params.put("offset", String.valueOf(offset));
                params.put("facets", "[[\"project_type:modpack\"]]");

                String url = buildUrl(MODRINTH_API + "/search", params);
                String response = get(url);

                JsonObject json = JsonParser.parseString(response).getAsJsonObject();
                JsonArray hits = json.getAsJsonArray("hits");

                List<ModpackInfo> results = new ArrayList<>();
                for (JsonElement element : hits) {
                    results.add(parseModpackInfo(element.getAsJsonObject()));
                }
                return results;
            } catch (Exception e) {
                throw new RuntimeException("搜索整合包失败: " + e.getMessage(), e);
            }
        });
    }

    public CompletableFuture<List<ModpackInfo>> getPopularModpacksAsync(int limit) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Map<String, String> params = new HashMap<>();
                params.put("query", "");
                params.put("limit", String.valueOf(limit));
                params.put("facets", "[[\"project_type:modpack\"]]");
                params.put("index", "downloads");

                String url = buildUrl(MODRINTH_API + "/search", params);
                String response = get(url);

                JsonObject json = JsonParser.parseString(response).getAsJsonObject();
                JsonArray hits = json.getAsJsonArray("hits");

                List<ModpackInfo> results = new ArrayList<>();
                for (JsonElement element : hits) {
                    results.add(parseModpackInfo(element.getAsJsonObject()));
                }
                return results;
            } catch (Exception e) {
                throw new RuntimeException("获取热门整合包失败: " + e.getMessage(), e);
            }
        });
    }

    public CompletableFuture<List<ModpackVersion>> getVersionsAsync(String slug) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                String url = MODRINTH_API + "/project/" + slug + "/version";
                String response = get(url);

                JsonArray array = JsonParser.parseString(response).getAsJsonArray();
                List<ModpackVersion> versions = new ArrayList<>();

                for (JsonElement elem : array) {
                    versions.add(parseModpackVersion(elem.getAsJsonObject()));
                }
                return versions;
            } catch (Exception e) {
                throw new RuntimeException("获取版本列表失败: " + e.getMessage(), e);
            }
        });
    }

    public CompletableFuture<ModpackVersion> getVersionAsync(String slug, String versionId) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                String url = MODRINTH_API + "/project/" + slug + "/version/" + versionId;
                String response = get(url);
                return parseModpackVersion(JsonParser.parseString(response).getAsJsonObject());
            } catch (Exception e) {
                throw new RuntimeException("获取版本失败: " + e.getMessage(), e);
            }
        });
    }

    public CompletableFuture<ModpackVersion> getLatestCompatibleVersionAsync(String slug, String gameVersion, String loader) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                String url = MODRINTH_API + "/project/" + slug + "/version";
                String response = get(url);
                JsonArray array = JsonParser.parseString(response).getAsJsonArray();

                ModpackVersion bestMatch = null;
                int bestScore = -1;

                for (JsonElement elem : array) {
                    JsonObject obj = elem.getAsJsonObject();
                    ModpackVersion version = parseModpackVersion(obj);

                    if (version.files == null || version.files.isEmpty()) continue;
                    boolean hasValidFile = false;
                    for (ModpackFile file : version.files) {
                        if (file.url != null && !file.url.isEmpty()) {
                            hasValidFile = true;
                            break;
                        }
                    }
                    if (!hasValidFile) continue;

                    int score = 0;
                    if (gameVersion != null && version.gameVersions.contains(gameVersion)) score += 10;
                    if (loader != null && version.loaders.contains(loader)) score += 5;
                    if (gameVersion == null && loader == null) score = 1;

                    if (score > bestScore) {
                        bestScore = score;
                        bestMatch = version;
                    }
                }

                return bestMatch;
            } catch (Exception e) {
                throw new RuntimeException("获取版本失败: " + e.getMessage(), e);
            }
        });
    }

    // ========== 下载和安装整合包 ==========

    /**
     * 整合包文件下载线程池。
     *
     * <p>整合包动辄上百个依赖，逐个下载时网络往返占了大头，
     * 这里用固定大小的池并发拉取，并发度不宜过高：
     * CDN 对同一 IP 的并发连接有限制，6 个左右既能压满带宽又不至于被限速。</p>
     */
    private static final int MODPACK_DOWNLOAD_THREADS = 6;

    private static final ExecutorService MODPACK_DOWNLOAD_POOL =
            Executors.newFixedThreadPool(MODPACK_DOWNLOAD_THREADS, new ThreadFactory() {
                private final AtomicInteger counter = new AtomicInteger();

                @Override
                public Thread newThread(Runnable runnable) {
                    Thread thread = new Thread(runnable,
                            "kkmcl-modpack-" + counter.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                }
            });

    /** 下载线程池的大小，界面提示用 */
    public static int downloadThreadCount() {
        return MODPACK_DOWNLOAD_THREADS;
    }

    /**
     * 安装编排线程池。
     *
     * <p>与下载池分开的原因：编排流程里会等待下载完成，
     * 若两者共用同一个固定大小的池，等待中的任务会占着线程不放，
     * 下载任务排不上队，最终互相等待。这里用虚拟线程，
     * 等待期间不霸占平台线程。</p>
     */
    private static final ExecutorService MODPACK_INSTALL_POOL =
            Executors.newVirtualThreadPerTaskExecutor();

    /**
     * 带重试的下载。
     *
     * <p>运行在整合包专用线程池上，而不是默认的 ForkJoinPool：
     * 后者并行度等于 CPU 核数，几个大文件就能把线程占满，
     * 后续任务只能排队。</p>
     */
    private CompletableFuture<Path> downloadFileWithRetry(String url, Path savePath,
                                                          Consumer<DownloadProgress> progressCallback,
                                                          int maxRetries) {
        return downloadFileWithRetry(url, savePath, progressCallback, maxRetries, null);
    }

    private CompletableFuture<Path> downloadFileWithRetry(String url, Path savePath,
                                                          Consumer<DownloadProgress> progressCallback,
                                                          int maxRetries,
                                                          CompletableFuture<Path> inFlight) {
        CompletableFuture<Path> future = new CompletableFuture<>();
        MODPACK_DOWNLOAD_POOL.execute(() -> {
            Exception lastException = null;

            for (int retry = 0; retry < maxRetries; retry++) {
                try {
                    if (retry > 0) {
                        Thread.sleep(2000 * retry);
                    }

                    Files.createDirectories(savePath.getParent());

                    HttpRequest request = HttpRequest.newBuilder()
                            .uri(URI.create(url))
                            .header("User-Agent", "KKMCL/1.0.0")
                            .timeout(Duration.ofSeconds(60))
                            .GET()
                            .build();

                    HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());

                    if (response.statusCode() != 200) {
                        throw new IOException("HTTP " + response.statusCode());
                    }

                    long totalBytes = response.headers().firstValueAsLong("content-length").orElse(-1);

                    try (InputStream in = response.body();
                         FileOutputStream out = new FileOutputStream(savePath.toFile())) {

                        byte[] buffer = new byte[8192];
                        int bytesRead;
                        long received = 0;

                        while ((bytesRead = in.read(buffer)) != -1) {
                            out.write(buffer, 0, bytesRead);
                            received += bytesRead;

                            if (progressCallback != null && totalBytes > 0) {
                                final long receivedFinal = received;
                                final long totalFinal = totalBytes;
                                SwingUtilities.invokeLater(() -> {
                                    DownloadProgress progress = new DownloadProgress();
                                    progress.bytesReceived = receivedFinal;
                                    progress.totalBytes = totalFinal;
                                    progress.fileName = savePath.getFileName().toString();
                                    progress.percentage = (receivedFinal * 100.0) / totalFinal;
                                    progress.status = "下载中...";
                                    progressCallback.accept(progress);
                                });
                            }
                        }
                    }

                    if (Files.size(savePath) == 0) {
                        throw new IOException("下载的文件为空");
                    }

                    future.complete(savePath);
                    return;

                } catch (Exception e) {
                    lastException = e;
                    try {
                        Files.deleteIfExists(savePath);
                    } catch (IOException ignored) {}
                }
            }

            String reason = lastException == null ? "未知原因" : lastException.getMessage();
            future.completeExceptionally(
                    new RuntimeException("下载失败，已重试 " + maxRetries + " 次: " + reason, lastException));
        });
        return future;
    }

    /**
     * 并发下载一批文件，全部结束后返回统计。
     *
     * <p>提交顺序不影响结果；单个文件失败只记失败，不中断其它任务。
     * 已存在的文件直接跳过，不重复下载。</p>
     *
     * @param items       待下载项（url 与目标路径）
     * @param logCallback 日志回调
     * @param onProgress  每完成一个文件回调一次（已完成数，总数）
     */
    private DownloadBatchResult downloadAll(List<DownloadItem> items,
                                            Consumer<String> logCallback,
                                            java.util.function.BiConsumer<Integer, Integer> onProgress) {
        DownloadBatchResult result = new DownloadBatchResult();
        if (items == null || items.isEmpty()) {
            return result;
        }

        // 先分出「已存在」与「要下载」两批，进度分母要先定下来，
        // 否则回调可能早于计数器赋值，进度会算错
        List<DownloadItem> pending = new ArrayList<>();
        for (DownloadItem item : items) {
            if (item.destPath != null && Files.isRegularFile(item.destPath)) {
                result.skipped++;
            } else {
                pending.add(item);
            }
        }
        result.toDownload = pending.size();

        if (pending.isEmpty()) {
            logCallback.accept("所有文件已存在，跳过下载");
            return result;
        }

        List<CompletableFuture<Path>> futures = new ArrayList<>();
        // 并发完成顺序不定，进度只往前走，避免进度条回跳
        final int alreadyDone = result.skipped;
        AtomicInteger lastReported = new AtomicInteger(alreadyDone);
        if (onProgress != null && alreadyDone > 0) {
            // 有跳过项时先把起点报上去，否则进度会从 0 直接跳到后面
            onProgress.accept(alreadyDone, result.total());
        }

        for (DownloadItem item : pending) {
            futures.add(downloadFileWithRetry(item.url, item.destPath, null, 2)
                    .handle((path, error) -> {
                        if (error == null) {
                            result.success.incrementAndGet();
                            logCallback.accept("[完成] " + item.name);
                        } else {
                            result.failed.incrementAndGet();
                            logCallback.accept("[失败] " + item.name + " - " + describeError(error));
                        }
                        if (onProgress != null) {
                            // 完成数 + 跳过数 才是真正的进度，否则有跳过项时永远到不了 100%
                            int finished = result.finished(alreadyDone);
                            if (finished > lastReported.getAndSet(finished)) {
                                onProgress.accept(finished, result.total());
                            }
                        }
                        return path;
                    }));
        }

        logCallback.accept("并发下载 " + futures.size() + " 个文件（"
                + MODPACK_DOWNLOAD_THREADS + " 个线程）");
        try {
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        } catch (Exception ignored) {
            // 单个任务的异常已经在 handle 里吃掉，这里只防御性包一层
        }
        return result;
    }

    /** 单个待下载文件 */
    private static final class DownloadItem {
        private final String url;
        private final Path destPath;
        private final String name;

        private DownloadItem(String url, Path destPath, String name) {
            this.url = url;
            this.destPath = destPath;
            this.name = name;
        }
    }

    /** 批量下载的统计结果 */
    private static final class DownloadBatchResult {
        private final AtomicInteger success = new AtomicInteger();
        private final AtomicInteger failed = new AtomicInteger();
        private volatile int skipped;
        /** 实际提交下载的文件数 */
        private volatile int toDownload;

        /** 已完成数（成功 + 失败 + 跳过） */
        private int finished(int skippedCount) {
            return success.get() + failed.get() + skippedCount;
        }

        /** 进度分母：待下载数 + 已跳过数 */
        private int total() {
            return toDownload + skipped;
        }

        private String summary() {
            return "成功 " + success.get() + ", 跳过 " + skipped + ", 失败 " + failed.get();
        }
    }

    /** 把异常信息压成一行，便于写日志 */
    private static String describeError(Throwable error) {
        Throwable cause = error;
        if (error instanceof java.util.concurrent.CompletionException && error.getCause() != null) {
            cause = error.getCause();
        }
        String message = cause.getMessage();
        return message == null || message.isBlank() ? cause.getClass().getSimpleName() : message;
    }

    /**
     * 异步安装整合包。
     *
     * <p>整个流程跑在编排池上，其中的下载步骤交给下载池并发执行，
     * 调用方拿到的 future 在全部完成后才结束，界面不必阻塞等待。</p>
     */
    public CompletableFuture<Void> installModpackAsync(String slug, String versionId,
                                                       Consumer<String> logCallback,
                                                       Consumer<Integer> progressCallback) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                logCallback.accept("开始安装整合包...");
                progressCallback.accept(0);

                ModpackVersion version;
                if (versionId != null && !versionId.isEmpty()) {
                    logCallback.accept("获取指定版本信息: " + versionId);
                    version = getVersionAsync(slug, versionId).get();
                } else {
                    logCallback.accept("获取最新版本信息...");
                    version = getLatestCompatibleVersionAsync(slug, null, null).get();
                }

                if (version == null) {
                    throw new RuntimeException("未找到可用的版本");
                }
                if (version.files == null || version.files.isEmpty()) {
                    throw new RuntimeException("版本没有可下载的文件");
                }

                ModpackFile file = null;
                for (ModpackFile f : version.files) {
                    if (f.primary) {
                        file = f;
                        break;
                    }
                }
                if (file == null && !version.files.isEmpty()) {
                    file = version.files.get(0);
                }
                if (file == null || file.url == null || file.url.isEmpty()) {
                    throw new RuntimeException("未找到有效的下载链接");
                }

                logCallback.accept("版本: " + version.versionNumber);
                if (file.filename != null) {
                    logCallback.accept("文件名: " + file.filename);
                }
                progressCallback.accept(5);

                String mcVersion = getMcVersionFromModpack(version);
                LoaderType loader = loaderTypeFromModpack(version);
                logCallback.accept("Minecraft 版本: " + mcVersion);
                logCallback.accept("模组加载器: " + loader.displayName());
                progressCallback.accept(8);

                // 版本目录名要交给 LoaderInstaller 当 customName，继承链才对
                String versionName = sanitizeVersionName(slug + "-" + version.versionNumber);
                logCallback.accept("目标版本名称: " + versionName);

                // 1. 安装游戏本体与加载器（内部会补齐库与资源）
                logCallback.accept("正在安装游戏本体与加载器...");
                String installedName = installGameAndLoader(mcVersion, loader, versionName, logCallback,
                        fraction -> {
                            if (fraction != null && fraction >= 0) {
                                progressCallback.accept(8 + (int) Math.round(fraction * 52));
                            }
                        });
                // 开着版本隔离时 mods 和 overrides 要落到该版本目录
                // 游戏目录；关闭时仍然落到公共根目录。
                Path packGameDir = LauncherConfig.get().resolveLaunchGameDir(installedName);
                logCallback.accept("整合包游戏目录: " + packGameDir);
                progressCallback.accept(60);

                Path tempDir = Paths.get(gameDir, "modpacks", "temp_" + System.currentTimeMillis());
                Files.createDirectories(tempDir);

                String fileName = file.filename;
                if (fileName == null || fileName.isEmpty()) {
                    fileName = slug + "_" + version.versionNumber + ".mrpack";
                }
                if (!fileName.endsWith(".mrpack") && !fileName.endsWith(".zip")) {
                    fileName = fileName + ".mrpack";
                }
                Path zipPath = tempDir.resolve(fileName);

                logCallback.accept("下载整合包: " + fileName);

                final Consumer<DownloadProgress> progress = p -> {
                    if (p.percentage > 0) {
                        int percent = 60 + (int) (p.percentage * 0.10);
                        progressCallback.accept(Math.min(percent, 70));
                    }
                };

                downloadFileWithRetry(file.url, zipPath, progress, 3).get();

                if (Files.size(zipPath) == 0) {
                    throw new RuntimeException("下载的文件为空，请检查网络连接后重试");
                }

                logCallback.accept("下载完成，文件大小: " + formatFileSize(Files.size(zipPath)));
                progressCallback.accept(72);

                logCallback.accept("解压整合包...");
                Path modpackDir = tempDir.resolve("extracted");
                Files.createDirectories(modpackDir);
                extractMrpack(zipPath, modpackDir, logCallback);

                progressCallback.accept(76);

                logCallback.accept("解析整合包配置...");
                parseAndInstallDependencies(modpackDir, packGameDir, logCallback, progressCallback);

                progressCallback.accept(90);

                logCallback.accept("应用 overrides 覆盖文件...");
                copyOverrides(modpackDir, packGameDir, logCallback);

                progressCallback.accept(95);

                logCallback.accept("写入整合包版本信息...");
                annotateVersionJson(installedName, modpackDir, slug, version.versionNumber, logCallback);

                progressCallback.accept(97);

                logCallback.accept("清理临时文件...");
                deleteDirectory(tempDir.toFile());

                progressCallback.accept(100);
                logCallback.accept("整合包安装完成！");
                logCallback.accept("请在「启动」标签页中选择版本: " + installedName);

                return null;

            } catch (Exception e) {
                e.printStackTrace();
                throw new RuntimeException("安装失败: " + e.getMessage(), e);
            }
        }, MODPACK_INSTALL_POOL);
    }

    public CompletableFuture<Void> installModpackAsync(String slug,
                                                       Consumer<String> logCallback,
                                                       Consumer<Integer> progressCallback) {
        return installModpackAsync(slug, null, logCallback, progressCallback);
    }

    private String getMcVersionFromModpack(ModpackVersion version) {
        if (version.gameVersions != null && !version.gameVersions.isEmpty()) {
            return version.gameVersions.get(0);
        }
        return "1.20.1";
    }

    /** 从整合包元数据猜加载器，NeoForge 要排在 Forge 前面判 */
    private LoaderType loaderTypeFromModpack(ModpackVersion version) {
        if (version.loaders != null) {
            for (String loader : version.loaders) {
                if (loader == null) {
                    continue;
                }
                String lower = loader.toLowerCase(Locale.ROOT);
                if (lower.contains("neoforge")) return LoaderType.NEOFORGE;
                if (lower.contains("forge")) return LoaderType.FORGE;
                if (lower.contains("fabric")) return LoaderType.FABRIC;
                if (lower.contains("quilt")) return LoaderType.QUILT;
            }
        }
        return LoaderType.VANILLA;
    }

    /** 装整合包需要的本体和加载器，返回能启动的版本名 */
    private String installGameAndLoader(String mcVersion, LoaderType loader, String versionName,
                                        Consumer<String> logCallback, Consumer<Double> progressMapper) {
        Path root = Paths.get(gameDir);
        TaskMonitor monitor = TaskMonitor.of(logCallback, progressMapper);

        if (loader == LoaderType.VANILLA) {
            logCallback.accept("安装原版 Minecraft " + mcVersion + " ...");
            try {
                new VersionInstaller(root).ensureVanilla(mcVersion, monitor);
                return mcVersion;
            } catch (IOException e) {
                throw new RuntimeException("安装原版 Minecraft 失败: " + e.getMessage(), e);
            }
        }

        logCallback.accept("安装 " + loader.displayName() + " ...");
        LoaderInstaller installer = new LoaderInstaller(root);
        try {
            LoaderInstaller.LoaderVersion loaderVersion = pickLoaderVersion(installer, loader, mcVersion);
            logCallback.accept("使用 " + loader.displayName() + " " + loaderVersion.version());
            LoaderInstaller.InstallResult result = installer.install(loader, mcVersion,
                    loaderVersion.version(), versionName, LauncherConfig.get().getJavaPath(), monitor);
            return result.versionId();
        } catch (IOException e) {
            logCallback.accept("[警告] 加载器安装失败: " + e.getMessage());
            logCallback.accept("[警告] 将回退为原版安装，整合包里的模组可能无法加载");
            try {
                new VersionInstaller(root).ensureVanilla(mcVersion, monitor);
                return mcVersion;
            } catch (IOException fallbackError) {
                throw new RuntimeException("安装失败: " + fallbackError.getMessage(), fallbackError);
            }
        }
    }

    /** 从加载器的版本列表里挑一个最稳的：推荐版 > 稳定版 > 最新版。 */
    private LoaderInstaller.LoaderVersion pickLoaderVersion(LoaderInstaller installer, LoaderType loader,
                                                            String mcVersion) throws IOException {
        List<LoaderInstaller.LoaderVersion> versions =
                installer.availableVersions(loader, mcVersion, TaskMonitor.NULL);
        if (versions.isEmpty()) {
            throw new IOException(loader.displayName() + " 没有支持 Minecraft " + mcVersion + " 的版本");
        }
        for (LoaderInstaller.LoaderVersion version : versions) {
            if (version.recommended()) {
                return version;
            }
        }
        for (LoaderInstaller.LoaderVersion version : versions) {
            if (version.stable()) {
                return version;
            }
        }
        return versions.get(0);
    }

    /** 把整合包版本号清洗成合法的目录名（不能有空格与 Windows 非法字符）。 */
    private static String sanitizeVersionName(String raw) {
        String name = raw == null ? "" : raw.trim().replaceAll("[\\\\/:*?\"<>|\\s]+", "-");
        name = name.replaceAll("-{2,}", "-");
        if (name.length() > 64) {
            name = name.substring(0, 64);
        }
        return name.isEmpty() ? "modpack-" + System.currentTimeMillis() : name;
    }

    private void extractMrpack(Path zipPath, Path destDir, Consumer<String> logCallback) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipPath.toFile()))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                Path entryPath = destDir.resolve(entry.getName());

                if (entry.isDirectory()) {
                    Files.createDirectories(entryPath);
                } else {
                    Files.createDirectories(entryPath.getParent());
                    try (FileOutputStream fos = new FileOutputStream(entryPath.toFile())) {
                        byte[] buffer = new byte[8192];
                        int len;
                        while ((len = zis.read(buffer)) > 0) {
                            fos.write(buffer, 0, len);
                        }
                    }
                }
                zis.closeEntry();
            }
        }
        logCallback.accept("解压完成");
    }

    /**
     * 解析并安装依赖（修复版 - MOD安装到游戏根目录）
     */
    private void parseAndInstallDependencies(Path modpackDir, Path gameRootDir,
                                             Consumer<String> logCallback,
                                             Consumer<Integer> progressCallback) throws IOException {
        Path indexFile = modpackDir.resolve("modrinth.index.json");

        // 调试：打印解压后的目录结构
        logCallback.accept("=== 解压目录内容 ===");
        try (var stream = Files.list(modpackDir)) {
            for (Path p : (Iterable<Path>) stream::iterator) {
                String type = Files.isDirectory(p) ? "[DIR]" : "[FILE]";
                logCallback.accept(type + " " + p.getFileName());
            }
        }

        // 使用游戏根目录，而不是版本目录
        Path modsDir = gameRootDir.resolve("mods");
        Path configDir = gameRootDir.resolve("config");
        Path scriptsDir = gameRootDir.resolve("scripts");

        // 创建必要的目录
        Files.createDirectories(modsDir);
        Files.createDirectories(configDir);
        Files.createDirectories(scriptsDir);

        if (!Files.exists(indexFile)) {
            logCallback.accept("未找到 modrinth.index.json，尝试传统格式...");
            // 修改：传入游戏根目录
            handleTraditionalFormat(modpackDir, gameRootDir, logCallback, progressCallback);
            return;
        }

        String content = Files.readString(indexFile, StandardCharsets.UTF_8);
        logCallback.accept("找到 modrinth.index.json，大小: " + content.length() + " 字节");

        JsonObject json = JsonParser.parseString(content).getAsJsonObject();

        if (!json.has("files")) {
            logCallback.accept("index.json 中没有 files 字段");
            return;
        }

        JsonArray files = json.getAsJsonArray("files");

        // 第二遍并发下载后的统计在下面汇总，这里不用预先声明计数器
        logCallback.accept("需要处理 " + files.size() + " 个文件");
        logCallback.accept("MOD安装目录: " + modsDir.toString());
        logCallback.accept("Config安装目录: " + configDir.toString());

        // 第一遍只做分类与目录准备，把要下的文件收集起来，不做 IO 等待
        List<DownloadItem> downloads = new ArrayList<>();
        int localCopied = 0;

        for (JsonElement fileElem : files) {
            JsonObject fileObj;
            try {
                fileObj = fileElem.getAsJsonObject();
            } catch (Exception e) {
                continue;
            }

            String path = fileObj.has("path") ? fileObj.get("path").getAsString() : "";

            // 检查文件类型
            boolean isMod = path.startsWith("mods/") || path.contains("/mods/");
            boolean isConfig = path.startsWith("config/") || path.contains("/config/");
            boolean isScript = path.startsWith("scripts/") || path.contains("/scripts/");

            if (!isMod && !isConfig && !isScript) {
                continue;
            }

            String fileName = path.substring(path.lastIndexOf('/') + 1);

            Path destPath;
            if (isMod && (fileName.endsWith(".jar") || fileName.endsWith(".litemod"))) {
                // MOD文件安装到游戏根目录的mods文件夹
                String relativePath = path.startsWith("mods/") ?
                        path.substring("mods/".length()) : path;
                destPath = modsDir.resolve(relativePath);
                Files.createDirectories(destPath.getParent());
            } else if (isConfig) {
                String relativePath = path.startsWith("config/") ?
                        path.substring("config/".length()) : path;
                destPath = configDir.resolve(relativePath);
                Files.createDirectories(destPath.getParent());
            } else if (isScript) {
                String relativePath = path.startsWith("scripts/") ?
                        path.substring("scripts/".length()) : path;
                destPath = scriptsDir.resolve(relativePath);
                Files.createDirectories(destPath.getParent());
            } else {
                continue;
            }

            String downloadUrl = extractDownloadUrl(fileObj, logCallback, fileName);

            if (downloadUrl != null && !downloadUrl.isEmpty()) {
                downloads.add(new DownloadItem(downloadUrl, destPath, fileName));
            } else {
                // 没有下载链接的，尝试从解压出来的目录里复制
                Path localFile = modpackDir.resolve(path);
                if (Files.exists(localFile)) {
                    try {
                        Files.createDirectories(destPath.getParent());
                        Files.copy(localFile, destPath, StandardCopyOption.REPLACE_EXISTING);
                        localCopied++;
                    } catch (Exception e) {
                        logCallback.accept("[失败] 复制失败: " + fileName + " - " + e.getMessage());
                    }
                } else {
                    logCallback.accept("跳过 (无有效下载链接): " + fileName);
                }
            }
        }

        // 第二遍并发下载，进度按完成数推进
        final int totalDownloads = Math.max(downloads.size(), 1);
        DownloadBatchResult batch = downloadAll(downloads, logCallback, (finished, ignored) -> {
            int percent = 76 + (int) Math.round(finished * 13.0 / totalDownloads);
            progressCallback.accept(Math.min(percent, 89));
        });

        int successCount = batch.success.get() + localCopied;
        int skipCount = batch.skipped;
        int failCount = batch.failed.get();

        logCallback.accept("依赖处理完成: " + batch.summary()
                + (localCopied > 0 ? "（另有 " + localCopied + " 个从本地复制）" : ""));
    }

    /**
     * 处理传统格式的整合包（直接包含 mods 文件夹）- 修复版
     */
    private void handleTraditionalFormat(Path modpackDir, Path gameRootDir,
                                         Consumer<String> logCallback,
                                         Consumer<Integer> progressCallback) throws IOException {
        logCallback.accept("尝试传统格式处理...");

        // 检查是否有 mods 目录，复制到游戏根目录
        Path directMods = modpackDir.resolve("mods");
        if (Files.exists(directMods)) {
            logCallback.accept("发现传统格式 mods 目录，复制到游戏根目录");
            Path targetMods = gameRootDir.resolve("mods");
            copyDirectory(directMods, targetMods);
        }

        // 检查是否有 config 目录
        Path directConfig = modpackDir.resolve("config");
        if (Files.exists(directConfig)) {
            logCallback.accept("复制 config 目录到游戏根目录");
            Path targetConfig = gameRootDir.resolve("config");
            copyDirectory(directConfig, targetConfig);
        }

        // 检查是否有 scripts 目录
        Path directScripts = modpackDir.resolve("scripts");
        if (Files.exists(directScripts)) {
            logCallback.accept("复制 scripts 目录到游戏根目录");
            Path targetScripts = gameRootDir.resolve("scripts");
            copyDirectory(directScripts, targetScripts);
        }

        // 检查是否有 overrides 目录（覆盖文件）
        Path overridesDir = modpackDir.resolve("overrides");
        if (Files.exists(overridesDir)) {
            logCallback.accept("复制 overrides 目录到游戏根目录");
            copyDirectory(overridesDir, gameRootDir);
        }

        // 检查根目录下是否有直接的jar文件（某些整合包直接把mod放在根目录）
        try (var stream = Files.newDirectoryStream(modpackDir, "*.jar")) {
            boolean hasJars = false;
            for (Path jarPath : stream) {
                if (!hasJars) {
                    logCallback.accept("发现根目录下的jar文件，复制到mods目录");
                    hasJars = true;
                }
                Path targetMod = gameRootDir.resolve("mods").resolve(jarPath.getFileName());
                Files.createDirectories(targetMod.getParent());
                Files.copy(jarPath, targetMod, StandardCopyOption.REPLACE_EXISTING);
                logCallback.accept("  复制: " + jarPath.getFileName());
            }
        }
    }

    private String extractDownloadUrl(JsonObject fileObj, Consumer<String> logCallback, String fileName) {
        if (fileObj.has("downloads")) {
            JsonElement downloadsElem = fileObj.get("downloads");

            if (downloadsElem.isJsonPrimitive() && downloadsElem.getAsJsonPrimitive().isString()) {
                return downloadsElem.getAsString();
            }

            if (downloadsElem.isJsonObject()) {
                JsonObject downloads = downloadsElem.getAsJsonObject();
                if (downloads.has("url") && downloads.get("url").isJsonPrimitive()) {
                    return downloads.get("url").getAsString();
                }
                if (downloads.has("downloadUrl") && downloads.get("downloadUrl").isJsonPrimitive()) {
                    return downloads.get("downloadUrl").getAsString();
                }
            }

            if (downloadsElem.isJsonArray()) {
                JsonArray downloadsArray = downloadsElem.getAsJsonArray();
                if (downloadsArray.size() > 0) {
                    JsonElement first = downloadsArray.get(0);
                    if (first.isJsonPrimitive() && first.getAsJsonPrimitive().isString()) {
                        return first.getAsString();
                    }
                    if (first.isJsonObject()) {
                        JsonObject firstObj = first.getAsJsonObject();
                        if (firstObj.has("url") && firstObj.get("url").isJsonPrimitive()) {
                            return firstObj.get("url").getAsString();
                        }
                    }
                }
            }
        }

        if (fileObj.has("url") && fileObj.get("url").isJsonPrimitive()) {
            return fileObj.get("url").getAsString();
        }

        return null;
    }

    /**
     * 把 overrides / client-overrides 里的内容覆盖到目标游戏目录。
     *
     * 关闭版本隔离时目标是公共根目录；开启时是
     * versions/<版本名>，与启动时实际传给游戏的 gameDir 保持一致。
     */
    private void copyOverrides(Path modpackDir, Path gameRootDir, Consumer<String> logCallback) throws IOException {
        Path overridesDir = modpackDir.resolve("overrides");
        if (Files.isDirectory(overridesDir)) {
            int[] count = {0};
            copyDirectoryCounting(overridesDir, gameRootDir, count);
            logCallback.accept("overrides 已覆盖到游戏目录（" + count[0] + " 个文件）");
        } else {
            logCallback.accept("未找到 overrides 目录，跳过");
        }

        Path clientOverridesDir = modpackDir.resolve("client-overrides");
        if (Files.isDirectory(clientOverridesDir)) {
            int[] count = {0};
            copyDirectoryCounting(clientOverridesDir, gameRootDir, count);
            logCallback.accept("client-overrides 已覆盖到游戏目录（" + count[0] + " 个文件）");
        }
    }

    /** 复制目录并统计复制了多少个文件。 */
    private void copyDirectoryCounting(Path source, Path target, int[] counter) throws IOException {
        if (!Files.exists(target)) {
            Files.createDirectories(target);
        }
        try (var stream = Files.walk(source)) {
            for (Path sourcePath : (Iterable<Path>) stream::iterator) {
                Path relativePath = source.relativize(sourcePath);
                Path targetPath = target.resolve(relativePath);
                if (Files.isDirectory(sourcePath)) {
                    if (!Files.exists(targetPath)) {
                        Files.createDirectories(targetPath);
                    }
                } else {
                    Files.createDirectories(targetPath.getParent());
                    Files.copy(sourcePath, targetPath, StandardCopyOption.REPLACE_EXISTING);
                    counter[0]++;
                }
            }
        }
    }

    /** 往加载器生成的版本 JSON 上挂一份整合包信息 */
    private void annotateVersionJson(String versionName, Path modpackDir, String slug,
                                     String packVersion, Consumer<String> logCallback) throws IOException {
        Path jsonPath = LauncherPaths.versionDir(Paths.get(gameDir), versionName).resolve(versionName + ".json");
        if (!Files.isRegularFile(jsonPath)) {
            logCallback.accept("[警告] 找不到版本配置 " + jsonPath + "，跳过整合包信息写入");
            return;
        }

        JsonObject versionJson;
        try {
            versionJson = JsonParser.parseString(Files.readString(jsonPath, StandardCharsets.UTF_8))
                    .getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("版本配置解析失败: " + jsonPath, e);
        }

        String packTitle = slug;
        Path indexFile = modpackDir.resolve("modrinth.index.json");
        if (Files.exists(indexFile)) {
            try {
                JsonObject index = JsonParser.parseString(Files.readString(indexFile, StandardCharsets.UTF_8))
                        .getAsJsonObject();
                if (index.has("name") && !index.get("name").isJsonNull()) {
                    packTitle = index.get("name").getAsString();
                }
            } catch (RuntimeException e) {
                logCallback.accept("读取 modrinth.index.json 失败: " + e.getMessage());
            }
        }

        JsonObject modpackInfo = new JsonObject();
        modpackInfo.addProperty("name", packTitle);
        modpackInfo.addProperty("version", packVersion);
        modpackInfo.addProperty("source", "modrinth");
        versionJson.add("modpack", modpackInfo);

        Files.writeString(jsonPath, GSON.toJson(versionJson), StandardCharsets.UTF_8);
        logCallback.accept("已写入整合包版本信息: " + versionName);
    }

    private void copyDirectory(Path source, Path target) throws IOException {
        if (!Files.exists(target)) {
            Files.createDirectories(target);
        }

        try (var stream = Files.walk(source)) {
            for (Path sourcePath : (Iterable<Path>) stream::iterator) {
                Path relativePath = source.relativize(sourcePath);
                Path targetPath = target.resolve(relativePath);

                if (Files.isDirectory(sourcePath)) {
                    if (!Files.exists(targetPath)) {
                        Files.createDirectories(targetPath);
                    }
                } else {
                    Files.createDirectories(targetPath.getParent());
                    Files.copy(sourcePath, targetPath, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private void deleteDirectory(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    deleteDirectory(file);
                } else {
                    file.delete();
                }
            }
        }
        dir.delete();
    }

    private String formatFileSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024 * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024));
        return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }

    private String get(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("User-Agent", "KKMCL/1.0.0")
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new RuntimeException("HTTP " + response.statusCode() + ": " + response.body());
        }
        return response.body();
    }

    private String buildUrl(String base, Map<String, String> params) {
        if (params == null || params.isEmpty()) return base;
        StringBuilder sb = new StringBuilder(base);
        boolean first = true;
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                sb.append(first ? "?" : "&");
                first = false;
                try {
                    sb.append(entry.getKey()).append("=").append(URLEncoder.encode(entry.getValue(), "UTF-8"));
                } catch (Exception e) {
                    sb.append(entry.getKey()).append("=").append(entry.getValue());
                }
            }
        }
        return sb.toString();
    }

    private ModpackInfo parseModpackInfo(JsonObject obj) {
        ModpackInfo info = new ModpackInfo();
        info.id = getString(obj, "id");
        info.slug = getString(obj, "slug");
        info.title = getString(obj, "title");
        info.description = getString(obj, "description");
        info.downloads = getInt(obj, "downloads");
        info.follows = getInt(obj, "follows");
        info.iconUrl = getString(obj, "icon_url");
        info.datePublished = getString(obj, "date_published");
        info.dateUpdated = getString(obj, "date_modified");
        info.source = "modrinth";

        if (obj.has("author")) {
            info.author = getString(obj, "author");
        } else if (obj.has("team")) {
            info.author = getString(obj, "team");
        }

        info.gameVersions = getStringList(obj, "game_versions");
        info.loaders = getStringList(obj, "loaders");

        return info;
    }

    private ModpackVersion parseModpackVersion(JsonObject obj) {
        ModpackVersion version = new ModpackVersion();
        version.id = getString(obj, "id");
        version.name = getString(obj, "name");
        version.versionNumber = getString(obj, "version_number");
        String type = getString(obj, "version_type");
        version.versionType = type == null || type.isBlank() ? "release" : type;
        version.datePublished = getString(obj, "date_published");
        version.gameVersions = getStringList(obj, "game_versions");
        version.loaders = getStringList(obj, "loaders");

        if (obj.has("files")) {
            JsonArray filesArray = obj.getAsJsonArray("files");
            for (JsonElement fileElem : filesArray) {
                JsonObject fileObj = fileElem.getAsJsonObject();
                ModpackFile file = new ModpackFile();
                file.url = getString(fileObj, "url");
                file.filename = getString(fileObj, "filename");
                file.size = getLong(fileObj, "size");
                file.primary = getBoolean(fileObj, "primary");
                version.files.add(file);
            }
        }

        return version;
    }

    private String getString(JsonObject obj, String key) {
        return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : null;
    }

    private int getInt(JsonObject obj, String key) {
        return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsInt() : 0;
    }

    private long getLong(JsonObject obj, String key) {
        return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsLong() : 0L;
    }

    private boolean getBoolean(JsonObject obj, String key) {
        return obj.has(key) && !obj.get(key).isJsonNull() && obj.get(key).getAsBoolean();
    }

    private List<String> getStringList(JsonObject obj, String key) {
        List<String> list = new ArrayList<>();
        if (obj.has(key) && obj.get(key).isJsonArray()) {
            JsonArray array = obj.getAsJsonArray(key);
            for (JsonElement elem : array) {
                if (elem.isJsonPrimitive()) {
                    list.add(elem.getAsString());
                }
            }
        }
        return list;
    }
}