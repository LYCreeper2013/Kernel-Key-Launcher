package cn.lycreeper.version;

import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.core.TaskMonitor;
import cn.lycreeper.net.Http;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 原版 Minecraft 版本的下载与修复。
 *
 * <p>相比原实现补齐了这些关键点：</p>
 * <ul>
 *   <li><b>真的下载全部资源</b>：原 {@code VersionDownloader.downloadEssentialAssets}
 *       只下 {@code minecraft/lang/} 下的语言文件，游戏起来后没有贴图/声音/字体；</li>
 *   <li><b>资源索引用版本自带的 {@code assetIndex.url}</b>，而不是
 *       {@code VersionManager} 里那张手写哈希表（那张表里没有的版本会被回退成
 *       legacy 索引，索引内容完全不对）；</li>
 *   <li>库与资源<b>并发下载</b>并做 sha1 校验；</li>
 *   <li>支持 1.6 及以前版本的 {@code virtual} / {@code map_to_resources} 资源布局。</li>
 * </ul>
 */
public final class VersionInstaller {

    private final Path gameDir;
    private final VersionResolver resolver;

    public VersionInstaller(Path gameDir) {
        this.gameDir = gameDir;
        this.resolver = new VersionResolver(gameDir);
    }

    /** 安装/修复结果统计。 */
    public record Report(String versionId, int librariesDownloaded, int assetsDownloaded, int failures) {

        public String summary() {
            return "版本 " + versionId + "：库 " + librariesDownloaded
                    + " 个、资源 " + assetsDownloaded + " 个；失败 " + failures + " 个";
        }
    }

    /** 资源下载结果。 */
    public record AssetReport(int downloaded, int failures) {
    }

    // ==================== 原版 ====================

    /** 只保证"版本 JSON + 客户端 jar"存在（加载器安装前的准备）。 */
    public void ensureBase(String versionId, TaskMonitor monitor) throws IOException {
        monitor.status("正在准备 Minecraft " + versionId + " ...");
        Path versionDir = LauncherPaths.versionDir(gameDir, versionId);
        LauncherPaths.createDirectories(versionDir);

        VersionManifest.ManifestVersion entry = VersionManifest.find(versionId)
                .orElseThrow(() -> new IOException("官方版本清单里没有 " + versionId));

        Path jsonPath = versionDir.resolve(versionId + ".json");
        monitor.log("下载版本配置 " + versionId + " ...");
        Http.download(entry.url(), jsonPath, entry.sha1(), 0L, monitor.scoped(0.0, 0.05), 0, 1);

        VersionJson version = VersionJson.read(jsonPath);
        installClientJar(version, versionId, monitor.scoped(0.05, 0.2));
    }

    /** 安装/补全一个完整的原版版本（json、客户端 jar、库、原生库、资源索引、全部资源）。 */
    public Report ensureVanilla(String versionId, TaskMonitor monitor) throws IOException {
        return installVanilla(versionId, monitor, false);
    }

    /**
     * 完整校验并修复：对每个依赖库做 sha1 校验，不匹配就重新下载。
     *
     * <p>比 {@link #ensureVanilla} 慢（要读一遍所有库文件），所以只在用户
     * 主动点「校验并修复」时使用，日常启动走存在性检查即可。</p>
     */
    public Report repairVanilla(String versionId, TaskMonitor monitor) throws IOException {
        return installVanilla(versionId, monitor, true);
    }

    private Report installVanilla(String versionId, TaskMonitor monitor, boolean verifyHashes)
            throws IOException {
        monitor.status("正在准备 Minecraft " + versionId + " ...");
        Path versionDir = LauncherPaths.versionDir(gameDir, versionId);
        LauncherPaths.createDirectories(versionDir);

        VersionManifest.ManifestVersion entry = VersionManifest.find(versionId)
                .orElseThrow(() -> new IOException("官方版本清单里没有 " + versionId));

        Path jsonPath = versionDir.resolve(versionId + ".json");
        monitor.log("下载版本配置 " + versionId + " ...");
        Http.download(entry.url(), jsonPath, entry.sha1(), 0L, monitor.scoped(0.0, 0.03), 0, 1);

        VersionJson version = VersionJson.read(jsonPath);
        installClientJar(version, versionId, monitor.scoped(0.03, 0.2));
        return finishInstall(version, versionId, monitor.scoped(0.2, 1.0), verifyHashes);
    }

    /**
     * 补全一个"已经存在版本 JSON"的版本所能声明的一切运行时文件。
     * 加载器版本（Fabric/Forge/NeoForge）安装完之后会走这里。
     */
    public Report ensureRuntime(String versionId, TaskMonitor monitor) throws IOException {
        return installRuntime(versionId, monitor, false);
    }

    /** 完整校验并修复一个已有版本的运行时文件（含 sha1 校验）。 */
    public Report repairRuntime(String versionId, TaskMonitor monitor) throws IOException {
        return installRuntime(versionId, monitor, true);
    }

    private Report installRuntime(String versionId, TaskMonitor monitor, boolean verifyHashes)
            throws IOException {
        monitor.status("正在校验 " + versionId + " 的依赖 ...");
        VersionJson resolved = resolver.resolve(versionId);
        return finishInstall(resolved, versionId, monitor, verifyHashes);
    }

    private Report finishInstall(VersionJson version, String versionId, TaskMonitor monitor,
                                 boolean verifyHashes)
            throws IOException {
        monitor.checkCancelled();

        Map<String, Boolean> features = Map.of("has_custom_resolution", true);

        // ---- 库 + 原生库 jar ----
        monitor.status("正在检查依赖库 ...");
        LibraryResolver.Plan plan = LibraryResolver.plan(version, gameDir, features, verifyHashes);
        int libraryCount = plan.downloads.size();
        if (!plan.unresolvable.isEmpty()) {
            monitor.log("有 " + plan.unresolvable.size() + " 个库没有下载地址，可能无法启动："
                    + String.join("、", plan.unresolvable.subList(0, Math.min(5, plan.unresolvable.size()))));
        }
        if (libraryCount > 0) {
            monitor.log("需要下载 " + libraryCount + " 个依赖库 ...");
            Http.downloadAll(plan.downloads, true, monitor.scoped(0.0, 0.55));
        } else {
            monitor.log("依赖库完整");
        }

        monitor.checkCancelled();

        // ---- 资源索引 + 全部资源对象 ----
        AssetReport assets = installAssets(version, monitor.scoped(0.55, 0.98));

        // ---- log4j 配置 ----
        installLoggingConfig(version, monitor.scoped(0.98, 1.0));

        monitor.log("Minecraft " + versionId + " 准备完成");
        return new Report(versionId, libraryCount, assets.downloaded(), assets.failures());
    }

    /** 下载资源索引与其中所有缺失的资源对象。 */
    public AssetReport installAssets(VersionJson version, TaskMonitor monitor) throws IOException {
        VersionJson.AssetIndex index = version.assetIndex;
        if (index == null || index.url == null || index.url.isBlank()) {
            // 极老的版本没有 assetIndex，此时资源由 map_to_resources 直接放在游戏目录里
            monitor.log("该版本没有资源索引，跳过资源下载");
            return new AssetReport(0, 0);
        }
        Path indexesDir = LauncherPaths.assetsDir(gameDir).resolve("indexes");
        LauncherPaths.createDirectories(indexesDir);
        Path indexPath = indexesDir.resolve(index.id + ".json");

        monitor.status("正在下载资源索引 " + index.id + " ...");
        Http.download(index.url, indexPath, index.sha1, index.size, monitor.scoped(0.0, 0.05), 0, 1);

        JsonObject root;
        try {
            root = com.google.gson.JsonParser
                    .parseString(Files.readString(indexPath, StandardCharsets.UTF_8))
                    .getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("资源索引解析失败: " + indexPath, e);
        }

        List<Http.DownloadRequest> requests = new ArrayList<>();
        Path objectsDir = LauncherPaths.assetsDir(gameDir).resolve("objects");
        if (root.has("objects") && root.get("objects").isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("objects").entrySet()) {
                if (!entry.getValue().isJsonObject()) {
                    continue;
                }
                JsonObject object = entry.getValue().getAsJsonObject();
                if (!object.has("hash")) {
                    continue;
                }
                String hash = object.get("hash").getAsString();
                if (hash.length() < 2) {
                    continue;
                }
                String sub = hash.substring(0, 2) + "/" + hash;
                Path target = objectsDir.resolve(sub);
                if (Files.isRegularFile(target)) {
                    continue;
                }
                requests.add(new Http.DownloadRequest(
                        "https://resources.download.minecraft.net/" + sub, target, hash, 0L));
            }
        }

        int failures = 0;
        if (!requests.isEmpty()) {
            monitor.log("需要下载 " + requests.size() + " 个资源文件 ...");
            // 资源缺失不该让整个安装失败：缺一两个贴图游戏还能跑
            failures = Http.downloadAll(requests, false, monitor.scoped(0.05, 1.0));
        } else {
            monitor.log("资源文件完整");
        }

        // 老版本（1.6 及以前）会把资源按原始路径索引，需要额外铺一层结构
        if (isTrue(root, "virtual")) {
            createVirtualAssets(index.id, root, monitor);
        }
        if (isTrue(root, "map_to_resources")) {
            monitor.log("该版本使用 map_to_resources 布局，资源会直接映射到游戏目录");
        }
        return new AssetReport(requests.size() - failures, failures);
    }

    private static boolean isTrue(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() && object.get(key).getAsBoolean();
    }

    /**
     * 为 1.6 及以前的版本建立 {@code assets/virtual/<index>} 目录。
     * 这些版本按 {@code minecraft/sounds/...} 这类逻辑路径找资源，而不是按哈希。
     */
    private void createVirtualAssets(String indexId, JsonObject root, TaskMonitor monitor) throws IOException {
        if (!root.has("objects") || !root.get("objects").isJsonObject()) {
            return;
        }
        Path virtualDir = LauncherPaths.assetsDir(gameDir).resolve("virtual").resolve(indexId);
        LauncherPaths.createDirectories(virtualDir);
        Path objectsDir = LauncherPaths.assetsDir(gameDir).resolve("objects");
        int created = 0;
        for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("objects").entrySet()) {
            if (!entry.getValue().isJsonObject()) {
                continue;
            }
            String hash = entry.getValue().getAsJsonObject().has("hash")
                    ? entry.getValue().getAsJsonObject().get("hash").getAsString() : null;
            if (hash == null || hash.length() < 2) {
                continue;
            }
            Path source = objectsDir.resolve(hash.substring(0, 2) + "/" + hash);
            Path logical = safeResolve(virtualDir, entry.getKey());
            if (logical == null || !Files.isRegularFile(source) || Files.exists(logical)) {
                continue;
            }
            try {
                LauncherPaths.createDirectories(logical.getParent());
                // 优先硬链接（省磁盘），失败再复制
                try {
                    Files.createLink(logical, source);
                } catch (IOException | UnsupportedOperationException e) {
                    Files.copy(source, logical, StandardCopyOption.REPLACE_EXISTING);
                }
                created++;
            } catch (IOException e) {
                monitor.log("创建虚拟资源失败: " + entry.getKey());
            }
        }
        if (created > 0) {
            monitor.log("已为旧版本建立虚拟资源目录（" + created + " 个文件）");
        }
    }

    /** 解析相对路径并阻止 {@code ../} 越出根目录。 */
    static Path safeResolve(Path root, String relative) {
        if (relative == null || relative.isBlank()) {
            return null;
        }
        Path resolved = root.resolve(relative.replace('\\', '/')).normalize();
        return resolved.startsWith(root.normalize()) ? resolved : null;
    }

    private void installClientJar(VersionJson version, String versionId, TaskMonitor monitor) throws IOException {
        if (version.downloads == null || version.downloads.client == null
                || !version.downloads.client.isUsable()) {
            monitor.log("该版本没有独立的客户端 jar（旧版本或由加载器提供），跳过");
            return;
        }
        VersionJson.Artifact client = version.downloads.client;
        Path jarPath = LauncherPaths.versionDir(gameDir, versionId).resolve(versionId + ".jar");
        monitor.log("正在检查客户端 jar ...");
        Http.download(client.url, jarPath, client.sha1, client.size, monitor, 0, 1);
    }

    private void installLoggingConfig(VersionJson version, TaskMonitor monitor) throws IOException {
        if (version.logging == null || version.logging.client == null) {
            return;
        }
        VersionJson.Artifact file = version.logging.client.file;
        if (file == null || !file.isUsable() || file.id == null) {
            return;
        }
        Path target = LauncherPaths.assetsDir(gameDir).resolve("log_configs").resolve(file.id);
        Http.download(file.url, target, file.sha1, file.size, monitor, 0, 1);
    }

    /** log4j 配置文件在磁盘上的位置（供启动参数替换 ${path}）。 */
    public static Path loggingConfigPath(Path gameDir, String fileId) {
        return LauncherPaths.assetsDir(gameDir).resolve("log_configs").resolve(fileId);
    }

    /** 判断该版本是否已经装好（json + jar + 资源索引）。 */
    public boolean isInstalled(String versionId) {
        Path versionDir = LauncherPaths.versionDir(gameDir, versionId);
        if (!Files.isRegularFile(versionDir.resolve(versionId + ".json"))) {
            return false;
        }
        if (!Files.isRegularFile(versionDir.resolve(versionId + ".jar"))) {
            return false;
        }
        try {
            VersionJson version = resolver.resolve(versionId);
            if (version.assetIndex == null || version.assetIndex.id == null) {
                return true;
            }
            return Files.isRegularFile(LauncherPaths.assetsDir(gameDir)
                    .resolve("indexes").resolve(version.assetIndex.id + ".json"));
        } catch (IOException e) {
            return false;
        }
    }
}
