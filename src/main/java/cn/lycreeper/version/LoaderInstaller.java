package cn.lycreeper.version;

import cn.lycreeper.core.LauncherConfig;
import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.core.TaskMonitor;
import cn.lycreeper.net.Http;
import cn.lycreeper.util.JavaUtil;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 模组加载器安装器：Fabric / Quilt / Forge / NeoForge。
 * Fabric / Quilt 直接落官方 profile，Forge / NeoForge 跑官方 installer。
 */
public final class LoaderInstaller {

    private static final String FABRIC_META = "https://meta.fabricmc.net/v2";
    /**
     * Quilt 的元数据接口。
     *
     * <p>不是 maven 仓库地址：游戏版本、加载器版本、profile 都由
     * {@code meta.quiltmc.org/v3} 提供。</p>
     */
    private static final String QUILT_META = "https://meta.quiltmc.org/v3";

    private static final String FORGE_MAVEN = "https://maven.minecraftforge.net/net/minecraftforge/forge/";
    private static final String FORGE_METADATA = FORGE_MAVEN + "maven-metadata.xml";
    private static final String FORGE_PROMOTIONS =
            "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json";

    private static final String OLD_NEOFORGE_MAVEN = "https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/forge";
    private static final String NEOFORGE_MAVEN = "https://maven.neoforged.net/releases/net/neoforged/neoforge/";
    private static final String NEOFORGE_METADATA = NEOFORGE_MAVEN + "maven-metadata.xml";
    private static final String NEOFORGE_LEGACY_MAVEN = "https://maven.neoforged.net/releases/net/neoforged/forge/";
    private static final String NEOFORGE_LEGACY_METADATA = NEOFORGE_LEGACY_MAVEN + "maven-metadata.xml";
    // 在 NEOFORGE_METADATA 等常量附近添加
    private static final String NEOFORGE_MIRROR_MAVEN = "https://neoforged.forgecdn.net/releases/net/neoforged/neoforge/";
    private static final String NEOFORGE_MIRROR_METADATA = NEOFORGE_MIRROR_MAVEN + "maven-metadata.xml";

    private static final String NEOFORGE_LEGACY_MIRROR_MAVEN = "https://neoforged.forgecdn.net/releases/net/neoforged/forge/";
    private static final String NEOFORGE_LEGACY_MIRROR_METADATA = NEOFORGE_LEGACY_MIRROR_MAVEN + "maven-metadata.xml";

    private static final Pattern XML_VERSION = Pattern.compile("<version>([^<]+)</version>");

    /** 缓存 XML 元数据，切换版本时直接复用。 */
    private static final Map<String, List<String>> MAVEN_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    private final Path gameDir;
    private final VersionResolver resolver;
    private final VersionInstaller vanillaInstaller;

    public LoaderInstaller(Path gameDir) {
        this.gameDir = gameDir;
        this.resolver = new VersionResolver(gameDir);
        this.vanillaInstaller = new VersionInstaller(gameDir);
    }

    /** 可选的加载器版本。 */
    public record LoaderVersion(String version, boolean stable, boolean recommended) {

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder(version);
            if (recommended) {
                sb.append("  推荐");
            } else if (!stable) {
                sb.append("  (测试版)");
            }
            return sb.toString();
        }
    }

    /** 安装结果。 */
    public record InstallResult(String versionId, LoaderType loader, String mcVersion,
                               String loaderVersion, boolean alreadyInstalled) {

        public String summary() {
            return loader.displayName() + " " + loaderVersion + " / Minecraft " + mcVersion
                    + " → " + versionId;
        }
    }

    // ========== 版本列表 ==========

    /** 列出某加载器支持的 Minecraft 版本（新到旧）。 */
    public List<String> supportedGameVersions(LoaderType type, TaskMonitor monitor) throws IOException {
        return switch (type) {
            case FABRIC -> fabricGameVersions();
            case QUILT -> quiltGameVersions();
            case FORGE -> forgeGameVersions();
            case NEOFORGE -> neoforgeGameVersions();
            case OPTIFINE -> throw new IOException("OptiFine 请使用 OptiFineInstaller 安装");
            case VANILLA -> VersionManifest.all().stream()
                    .map(VersionManifest.ManifestVersion::id)
                    .toList();
        };
    }

    /** 列出加载器版本（新到旧）。 */
    public List<LoaderVersion> availableVersions(LoaderType type, String mcVersion, TaskMonitor monitor)
            throws IOException {
        return switch (type) {
            case FABRIC -> fabricLoaderVersions(mcVersion);
            case QUILT -> quiltLoaderVersions(mcVersion);
            case FORGE -> forgeLoaderVersions(mcVersion);
            case NEOFORGE -> neoforgeLoaderVersions(mcVersion);
            case OPTIFINE -> throw new IOException("OptiFine 请使用 OptiFineInstaller 安装");
            case VANILLA -> List.of();
        };
    }

    // ---------- Fabric ----------

    private List<String> fabricGameVersions() throws IOException {
        JsonArray array = parseArray(Http.getString(FABRIC_META + "/versions/game"));
        List<String> versions = new ArrayList<>();
        for (JsonElement element : array) {
            if (element.isJsonObject() && element.getAsJsonObject().has("version")) {
                versions.add(element.getAsJsonObject().get("version").getAsString());
            }
        }
        return versions;
    }

    private List<LoaderVersion> fabricLoaderVersions(String mcVersion) throws IOException {
        JsonArray array = parseArray(Http.getString(FABRIC_META + "/versions/loader/" + mcVersion));
        List<LoaderVersion> versions = new ArrayList<>();
        for (JsonElement element : array) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject object = element.getAsJsonObject();
            if (!object.has("loader") || !object.get("loader").isJsonObject()) {
                continue;
            }
            JsonObject loader = object.getAsJsonObject("loader");
            String version = loader.has("version") ? loader.get("version").getAsString() : null;
            if (version == null) {
                continue;
            }
            boolean stable = loader.has("stable") && loader.get("stable").getAsBoolean();
            versions.add(new LoaderVersion(version, stable, false));
        }
        if (!versions.isEmpty()) {
            versions.set(0, new LoaderVersion(versions.get(0).version(), versions.get(0).stable(), true));
        }
        return versions;
    }

    // ---------- Quilt ----------

    /**
     * Quilt 支持的游戏版本。
     *
     * <p>接口返回 {@code [{version, stable}]}，稳定版排在前面，
     * 这样界面默认选中的就是正式版而不是某个快照。</p>
     */
    private List<String> quiltGameVersions() throws IOException {
        JsonArray array = parseArray(Http.getString(QUILT_META + "/versions/game"));
        List<String> stable = new ArrayList<>();
        List<String> other = new ArrayList<>();
        for (JsonElement element : array) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject object = element.getAsJsonObject();
            String version = object.has("version") && !object.get("version").isJsonNull()
                    ? object.get("version").getAsString()
                    : (object.has("game_version") && !object.get("game_version").isJsonNull()
                    ? object.get("game_version").getAsString() : null);
            if (version == null || version.isBlank()) {
                continue;
            }
            boolean isStable = object.has("stable") && !object.get("stable").isJsonNull()
                    && object.get("stable").getAsBoolean();
            (isStable ? stable : other).add(version);
        }
        List<String> result = new ArrayList<>(stable);
        result.addAll(other);
        return result;
    }

    /**
     * Quilt 某个游戏版本可用的加载器版本。
     *
     * <p>接口 {@code /versions/loader/<mc>} 的每个元素是
     * {@code {hashed, intermediary, launcherMeta, loader}}，
     * 版本号在嵌套的 {@code loader.version} 里，不在顶层。
     * 若某个元素没有 loader 包装（老接口），兜底读顶层的 version。</p>
     */
    private List<LoaderVersion> quiltLoaderVersions(String mcVersion) throws IOException {
        JsonArray array = parseArray(Http.getString(QUILT_META + "/versions/loader/" + mcVersion));
        List<LoaderVersion> stable = new ArrayList<>();
        List<LoaderVersion> other = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (JsonElement element : array) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject object = element.getAsJsonObject();

            String version = null;
            if (object.has("loader") && object.get("loader").isJsonObject()) {
                JsonObject loader = object.getAsJsonObject("loader");
                if (loader.has("version") && !loader.get("version").isJsonNull()) {
                    version = loader.get("version").getAsString();
                }
            }
            if (version == null && object.has("version") && !object.get("version").isJsonNull()) {
                version = object.get("version").getAsString();
            }
            if (version == null || version.isBlank() || !seen.add(version)) {
                continue;
            }

            LoaderVersion entry = new LoaderVersion(version,
                    isStableLoaderVersion(version), false);
            (entry.stable() ? stable : other).add(entry);
        }

        // 接口不保证顺序，自己按版本号降序排，稳定版优先
        stable.sort(Comparator.comparing(LoaderVersion::version, VersionOrder.DESCENDING));
        other.sort(Comparator.comparing(LoaderVersion::version, VersionOrder.DESCENDING));

        List<LoaderVersion> versions = new ArrayList<>(stable);
        versions.addAll(other);
        if (!versions.isEmpty()) {
            // 第一个标为推荐
            versions.set(0, new LoaderVersion(versions.get(0).version(),
                    versions.get(0).stable(), true));
        }
        return versions;
    }

    private static boolean isStableLoaderVersion(String version) {
        String lower = version.toLowerCase(Locale.ROOT);
        return !(lower.contains("beta") || lower.contains("alpha") || lower.contains("-pre")
                || lower.contains("-rc") || lower.contains("snapshot"));
    }

    // ---------- Forge ----------

    private List<String> forgeGameVersions() throws IOException {
        Map<String, String> promos = forgePromotions();
        List<String> fromMetadata = mavenVersions(FORGE_METADATA);
        List<String> result = new ArrayList<>();
        for (String full : fromMetadata) {
            int dash = full.indexOf('-');
            if (dash <= 0) {
                continue;
            }
            String mc = full.substring(0, dash);
            if (!result.contains(mc)) {
                result.add(mc);
            }
        }
        result.sort(VersionOrder.DESCENDING);
        // promotions 有、metadata 没有的也补上
        for (String key : promos.keySet()) {
            int dash = key.lastIndexOf('-');
            if (dash > 0) {
                String mc = key.substring(0, dash);
                if (!result.contains(mc)) {
                    result.add(mc);
                }
            }
        }
        return result;
    }

    private List<LoaderVersion> forgeLoaderVersions(String mcVersion) throws IOException {
        List<String> all = mavenVersions(FORGE_METADATA);
        Map<String, String> promos = forgePromotions();
        String recommended = promos.get(mcVersion + "-recommended");
        String latest = promos.get(mcVersion + "-latest");

        List<LoaderVersion> versions = new ArrayList<>();
        String prefix = mcVersion + "-";
        for (String full : all) {
            if (!full.startsWith(prefix)) {
                continue;
            }
            String forgeVersion = full.substring(prefix.length());
            boolean isRecommended = forgeVersion.equals(recommended);
            boolean isLatest = forgeVersion.equals(latest);
            versions.add(new LoaderVersion(forgeVersion, true, isRecommended || (recommended == null && isLatest)));
        }
        // metadata 是升序，倒过来排（新的在前）
        versions.sort(Comparator.comparing(LoaderVersion::version, VersionOrder.DESCENDING));
        return versions;
    }

    private Map<String, String> forgePromotions() {
        Map<String, String> promos = new LinkedHashMap<>();
        try {
            JsonObject root = Http.getJson(FORGE_PROMOTIONS);
            if (root.has("promos") && root.get("promos").isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("promos").entrySet()) {
                    if (entry.getValue().isJsonPrimitive()) {
                        promos.put(entry.getKey(), entry.getValue().getAsString());
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // 拿不到推荐标记不影响功能，只是少了推荐提示
        }
        return promos;
    }

    // ---------- NeoForge ----------

    private List<String> neoforgeGameVersions() throws IOException {
        List<String> result = new ArrayList<>();
        for (String version : mavenVersions(NEOFORGE_METADATA, NEOFORGE_MIRROR_METADATA)) {
            String mc = neoForgeMcVersion(version);
            if (mc != null && !result.contains(mc)) {
                result.add(mc);
            }
        }
        // 1.20.1 的 NeoForge 走旧坐标
        for (String full : mavenVersions(NEOFORGE_LEGACY_METADATA, NEOFORGE_LEGACY_MIRROR_METADATA)) {
            int dash = full.indexOf('-');
            if (dash > 0) {
                String mc = full.substring(0, dash);
                if (!result.contains(mc)) {
                    result.add(mc);
                }
            }
        }
        result.sort(VersionOrder.DESCENDING);
        return result;
    }

    /**
     * NeoForge 的版本号与 Minecraft 版本的对应关系：
     * 21.1.77 → 1.21.1，20.4.237 → 1.20.4。
     */
    private static String neoForgeMcVersion(String neoVersion) {
        String[] parts = neoVersion.split("\\.");
        if (parts.length < 2) {
            return null;
        }
        try {
            int major = Integer.parseInt(parts[0]);
            int minor = Integer.parseInt(parts[1]);
            return "1." + major + "." + minor;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private List<LoaderVersion> neoforgeLoaderVersions(String mcVersion) throws IOException {
        List<LoaderVersion> versions = new ArrayList<>();
        for (String version : mavenVersions(NEOFORGE_METADATA,NEOFORGE_MIRROR_METADATA)) {
            if (mcVersion.equals(neoForgeMcVersion(version))) {
                versions.add(new LoaderVersion(version, isStableLoaderVersion(version), false));
            }
        }
        for (String full : mavenVersions(NEOFORGE_LEGACY_METADATA,NEOFORGE_LEGACY_MIRROR_METADATA)) {
            String prefix = mcVersion + "-";
            if (full.startsWith(prefix)) {
                versions.add(new LoaderVersion(full.substring(prefix.length()), true, false));
            }
        }
        versions.sort(Comparator.comparing(LoaderVersion::version, VersionOrder.DESCENDING));
        if (!versions.isEmpty()) {
            versions.set(0, new LoaderVersion(versions.get(0).version(), versions.get(0).stable(), true));
        }
        return versions;
    }

    /**
     * 1.20.1 的 NeoForge 走旧坐标（net.neoforged:forge），
     * 之后的版本走 net.neoforged:neoforge。
     */
    private static boolean isLegacyNeoForge(String mcVersion, String loaderVersion) {
        return loaderVersion != null && loaderVersion.startsWith(mcVersion + "-");
    }

    private List<String> mavenVersions(String... candidateUrls) throws IOException {
        IOException lastException = null;
        for (String url : candidateUrls) {
            // 检查缓存
            List<String> cached = MAVEN_CACHE.get(url);
            if (cached != null) {
                return cached;
            }
            try {
                String xml = Http.getString(url);
                Matcher matcher = XML_VERSION.matcher(xml);
                List<String> versions = new ArrayList<>();
                while (matcher.find()) {
                    versions.add(matcher.group(1).trim());
                }
                if (!versions.isEmpty()) {
                    List<String> immutable = List.copyOf(versions);
                    MAVEN_CACHE.put(url, immutable);
                    return immutable; // 成功则直接返回
                }
            } catch (IOException e) {
                lastException = e; // 记录异常，继续尝试下一个
            }
        }
        // 所有候选地址都失败
        throw new IOException("所有候选地址均无法获取版本列表: " + String.join(", ", candidateUrls), lastException);
    }

    /** 清空 maven 元数据缓存（UI 的"刷新"按钮用）。 */
    public static void clearMetadataCache() {
        MAVEN_CACHE.clear();
    }

    // ========== 安装 ==========

    public static String defaultVersionId(LoaderType type, String mcVersion, String loaderVersion) {
        return switch (type) {
            case FABRIC -> "fabric-loader-" + loaderVersion + "-" + mcVersion;
            case QUILT -> "quilt-loader-" + loaderVersion + "-" + mcVersion;
            case FORGE -> mcVersion + "-forge-" + loaderVersion;
            case NEOFORGE -> mcVersion + "-neoforge-" + loaderVersion;
            case OPTIFINE -> mcVersion + "-OptiFine_" + loaderVersion;
            case VANILLA -> mcVersion;
        };
    }

    /**
     * 安装加载器。
     *
     * @param customName 自定义版本目录名，null/空表示用 defaultVersionId
     * @param javaPath   运行 installer 用的 java，null 表示自动挑选
     */
    public InstallResult install(LoaderType type, String mcVersion, String loaderVersion,
                                 String customName, String javaPath, TaskMonitor monitor) throws IOException {
        if (type == LoaderType.VANILLA) {
            throw new IllegalArgumentException("原版版本请直接用 VersionInstaller 安装");
        }
        String versionId = (customName == null || customName.isBlank())
                ? defaultVersionId(type, mcVersion, loaderVersion)
                : customName.trim();

        if (resolver.isInstalled(versionId)) {
            monitor.log("版本 " + versionId + " 已存在，将只做完整性校验");
            vanillaInstaller.ensureRuntime(versionId, monitor.scoped(0.3, 1.0));
            return new InstallResult(versionId, type, mcVersion, loaderVersion, true);
        }

        // 1. 先保证原版基础版本存在
        monitor.status("正在准备原版 " + mcVersion + " ...");
        vanillaInstaller.ensureVanilla(mcVersion, monitor.scoped(0.0, 0.3));

        // 2. 生成加载器版本
        switch (type) {
            case FABRIC -> installFromMetaProfile(type, FABRIC_META, mcVersion, loaderVersion, versionId, monitor);
            case QUILT -> installFromMetaProfile(type, QUILT_META, mcVersion, loaderVersion, versionId, monitor);
            case FORGE -> installWithOfficialInstaller(type, mcVersion, loaderVersion, versionId, javaPath, monitor);
            case NEOFORGE -> installWithOfficialInstaller(type, mcVersion, loaderVersion, versionId, javaPath, monitor);
            case OPTIFINE -> throw new IOException("OptiFine 请使用 OptiFineInstaller 安装");
            default -> throw new IllegalArgumentException("不支持的加载器: " + type);
        }

        // 3. 校验并补齐库/资源
        monitor.status("正在补齐 " + versionId + " 的依赖 ...");
        vanillaInstaller.ensureRuntime(versionId, monitor.scoped(0.85, 1.0));
        monitor.log("[成功] " + type.displayName() + " 安装完成：" + versionId);
        return new InstallResult(versionId, type, mcVersion, loaderVersion, false);
    }

    // Fabric / Quilt：官方 profile JSON

    private void installFromMetaProfile(LoaderType type, String metaBase, String mcVersion,
                                        String loaderVersion, String versionId, TaskMonitor monitor)
            throws IOException {
        monitor.status("正在获取 " + type.displayName() + " 配置 ...");
        String url = metaBase + "/versions/loader/" + mcVersion + "/" + loaderVersion + "/profile/json";
        JsonObject profile;
        try {
            profile = JsonParser.parseString(Http.getString(url)).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("获取 " + type.displayName() + " profile 失败: " + e.getMessage(), e);
        }

        Path versionDir = LauncherPaths.versionDir(gameDir, versionId);
        LauncherPaths.createDirectories(versionDir);

        // profile 的 id 是它自带的，统一成目录名
        profile.addProperty("id", versionId);
        if (!profile.has("inheritsFrom")) {
            profile.addProperty("inheritsFrom", mcVersion);
        }

        Path jsonPath = versionDir.resolve(versionId + ".json");
        writeJson(jsonPath, profile);
        monitor.log("已写入版本配置: " + jsonPath.getFileName());

        // 版本目录里也放一份客户端 jar
        Path baseJar = LauncherPaths.versionDir(gameDir, mcVersion).resolve(mcVersion + ".jar");
        Path targetJar = versionDir.resolve(versionId + ".jar");
        if (Files.isRegularFile(baseJar) && !Files.exists(targetJar)) {
            try {
                Files.copy(baseJar, targetJar, StandardCopyOption.REPLACE_EXISTING);
                monitor.log("已复制客户端 jar");
            } catch (IOException e) {
                monitor.log("复制客户端 jar 失败（不影响启动）: " + e.getMessage());
            }
        }
    }

    // Forge / NeoForge：官方 installer

    private void installWithOfficialInstaller(LoaderType type, String mcVersion, String loaderVersion,
                                              String versionId, String javaPath, TaskMonitor monitor)
            throws IOException {
        String installerUrl = installerUrl(type, mcVersion, loaderVersion);
        monitor.log("安装器地址: " + installerUrl);

        Path tempDir = LauncherPaths.createDirectories(
                gameDir.resolve("temp").resolve("loader-" + System.nanoTime()));
        Path installerJar = tempDir.resolve(type.id() + "-installer.jar");
        try {
            monitor.status("正在下载 " + type.displayName() + " 安装器 ...");
            // maven 仓库会同时提供 <jar>.sha1，能拿到就校验
            String sha1 = tryFetchSha1(installerUrl);
            Http.download(installerUrl, installerJar, sha1, 0L, monitor.scoped(0.3, 0.45), 0, 1);

            ensureLauncherProfiles();

            String java = resolveJava(javaPath, mcVersion);
            monitor.log("使用 Java: " + java);

            // 记下安装前的版本目录，装完按差集找新目录
            var before = existingVersionDirs();

            runInstaller(java, installerJar, monitor.scoped(0.45, 0.85), monitor);

            var created = existingVersionDirs();
            created.removeAll(before);
            String generatedId = pickGeneratedVersion(created, type, mcVersion, loaderVersion);

            if (generatedId == null) {
                // installer 认为已经装好了，没有新建目录
                String expected = expectedGeneratedId(type, mcVersion, loaderVersion);
                if (resolver.isInstalled(expected)) {
                    generatedId = expected;
                    monitor.log("安装器未新建目录，使用已有的 " + expected);
                } else {
                    throw new IOException(type.displayName() + " 安装器没有生成版本目录，请检查上面的安装器日志");
                }
            } else {
                monitor.log("安装器生成的版本目录: " + generatedId);
            }

            normalizeGeneratedVersion(generatedId, mcVersion, monitor);
            if (!generatedId.equals(versionId)) {
                renameVersion(generatedId, versionId, monitor);
            }
        } finally {
            cleanup(tempDir);
        }
    }

    private String installerUrl(LoaderType type, String mcVersion, String loaderVersion) throws IOException {
        if (type == LoaderType.FORGE) {
            String full = mcVersion + "-" + loaderVersion;
            return FORGE_MAVEN + full + "/forge-" + full + "-installer.jar";
        }
        // NeoForge
        if (isLegacyNeoForge(mcVersion, loaderVersion)) {
            String full = mcVersion + "-" + loaderVersion;
            return NEOFORGE_LEGACY_MAVEN + full + "/forge-" + full + "-installer.jar";
        }
        return NEOFORGE_MAVEN + loaderVersion + "/neoforge-" + loaderVersion + "-installer.jar";
    }

    /** 官方 installer 会生成的目录名。 */
    private static String expectedGeneratedId(LoaderType type, String mcVersion, String loaderVersion) {
        if (type == LoaderType.FORGE) {
            return mcVersion + "-forge-" + loaderVersion;
        }
        if (isLegacyNeoForge(mcVersion, loaderVersion)) {
            return mcVersion + "-forge-" + loaderVersion;
        }
        return "neoforge-" + loaderVersion;
    }

    private String pickGeneratedVersion(List<String> created, LoaderType type,
                                        String mcVersion, String loaderVersion) {
        if (created.isEmpty()) {
            return null;
        }
        if (created.size() == 1) {
            return created.get(0);
        }
        // 多个时优先挑名字最像的
        String expected = expectedGeneratedId(type, mcVersion, loaderVersion);
        for (String id : created) {
            if (id.equals(expected)) {
                return id;
            }
        }
        for (String id : created) {
            String lower = id.toLowerCase(Locale.ROOT);
            if (lower.contains(type.id()) || lower.contains("forge")) {
                return id;
            }
        }
        return created.get(0);
    }

    private List<String> existingVersionDirs() {
        List<String> names = new ArrayList<>();
        Path dir = LauncherPaths.versionsDir(gameDir);
        if (!Files.isDirectory(dir)) {
            return names;
        }
        try (var stream = Files.list(dir)) {
            stream.filter(Files::isDirectory).forEach(p -> names.add(p.getFileName().toString()));
        } catch (IOException ignored) {
            // 目录读不到就当作空
        }
        return names;
    }

    /**
     * 规范化 installer 生成的版本 JSON：补上缺失的 inheritsFrom。
     *
     * 没有 inheritsFrom 也没有 assetIndex 的版本 JSON
     * 意味着它自己不带资源索引，不补继承关系的话启动时找不到客户端 jar 与资源。
     */
    private void normalizeGeneratedVersion(String versionId, String mcVersion, TaskMonitor monitor)
            throws IOException {
        Path jsonPath = resolver.jsonPath(versionId);
        if (!Files.isRegularFile(jsonPath)) {
            throw new IOException("找不到安装器生成的版本配置: " + jsonPath);
        }
        JsonObject json = JsonParser.parseString(Files.readString(jsonPath, StandardCharsets.UTF_8))
                .getAsJsonObject();
        boolean changed = false;
        if (!json.has("inheritsFrom") && !json.has("assetIndex")) {
            json.addProperty("inheritsFrom", mcVersion);
            changed = true;
            monitor.log("已为 " + versionId + " 补充 inheritsFrom=" + mcVersion);
        }
        if (json.has("id") && !versionId.equals(json.get("id").getAsString())) {
            json.addProperty("id", versionId);
            changed = true;
        }
        if (changed) {
            writeJson(jsonPath, json);
        }
    }

    /** 把 installer 生成的版本目录改名成启动器约定的名字（自定义名称真正落盘的唯一途径）。 */
    private void renameVersion(String fromId, String toId, TaskMonitor monitor) throws IOException {
        Path fromDir = LauncherPaths.versionDir(gameDir, fromId);
        Path toDir = LauncherPaths.versionDir(gameDir, toId);
        if (!Files.isDirectory(fromDir)) {
            throw new IOException("要改名的版本目录不存在: " + fromDir);
        }
        if (Files.exists(toDir)) {
            throw new IOException("目标版本名已存在: " + toId);
        }
        monitor.log("重命名版本目录: " + fromId + " → " + toId);
        Files.move(fromDir, toDir);

        // json / jar 的"以 id 命名"约定
        Path oldJson = toDir.resolve(fromId + ".json");
        Path newJson = toDir.resolve(toId + ".json");
        if (Files.isRegularFile(oldJson)) {
            Files.move(oldJson, newJson, StandardCopyOption.REPLACE_EXISTING);
        }
        Path oldJar = toDir.resolve(fromId + ".jar");
        Path newJar = toDir.resolve(toId + ".jar");
        if (Files.isRegularFile(oldJar)) {
            Files.move(oldJar, newJar, StandardCopyOption.REPLACE_EXISTING);
        }

        if (Files.isRegularFile(newJson)) {
            JsonObject json = JsonParser.parseString(Files.readString(newJson, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            json.addProperty("id", toId);
            if (json.has("jar") && fromId.equals(json.get("jar").getAsString())) {
                json.addProperty("jar", toId);
            }
            writeJson(newJson, json);
        }

        // 版本目录里可能有以 fromId 命名的原生库目录
        Path oldNatives = toDir.resolve(fromId + "-natives");
        if (Files.isDirectory(oldNatives)) {
            try {
                Files.move(oldNatives, toDir.resolve(toId + "-natives"));
            } catch (IOException ignored) {
                // 下次启动会重新解压，失败不影响
            }
        }
    }

    private void runInstaller(String javaPath, Path installerJar, TaskMonitor monitor, TaskMonitor parent)
            throws IOException {
        monitor.status("正在运行官方安装器（可能需要几分钟）...");
        List<String> command = new ArrayList<>();
        command.add(javaPath);
        command.add("-Djava.awt.headless=true");
        command.add("-jar");
        command.add(installerJar.toAbsolutePath().toString());
        command.add("--installClient");
        command.add(gameDir.toAbsolutePath().toString());

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(gameDir.toFile());
        builder.redirectErrorStream(true);

        Process process = builder.start();
        Thread pump = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.isBlank()) {
                        monitor.log("[安装器] " + line);
                    }
                }
            } catch (IOException ignored) {
                // 进程结束时流会关闭，属正常
            }
        }, "kkmcl-installer-log");
        pump.setDaemon(true);
        pump.start();

        try {
            while (!process.waitFor(2, TimeUnit.SECONDS)) {
                if (parent.isCancelled()) {
                    process.destroyForcibly();
                    throw new TaskMonitor.CancelledException();
                }
                monitor.progress(-1);
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("等待安装器被中断", e);
        } finally {
            try {
                pump.join(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        int exit = process.exitValue();
        if (exit != 0) {
            throw new IOException("加载器安装器退出码 " + exit
                    + "（常见原因：Java 版本不匹配、网络无法访问 maven 仓库、游戏目录没有写权限）");
        }
    }

    // ========== 辅助 ==========

    /**
     * 部分 installer 会检查 launcher_profiles.json 是否存在，
     * 缺了就拒绝安装（尤其是较老的 Forge 版本）。
     */
    private void ensureLauncherProfiles() {
        Path file = gameDir.resolve("launcher_profiles.json");
        if (Files.exists(file)) {
            return;
        }
        try {
            Files.writeString(file, """
                    {
                      "profiles": {},
                      "settings": {},
                      "version": 3
                    }
                    """, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // 写不了就算了，大多数安装器并不强制要求
        }
    }

    private String resolveJava(String javaPath, String mcVersion) throws IOException {
        if (javaPath != null && !javaPath.isBlank()) {
            Path path = Path.of(javaPath);
            if (Files.isRegularFile(path)) {
                return path.toAbsolutePath().toString();
            }
        }
        // 安装器本身对 Java 版本的要求比游戏低，优先挑 17+
        List<JavaUtil.JavaInfo> installations = JavaUtil.findJavaInstallations();
        Optional<JavaUtil.JavaInfo> preferred = installations.stream()
                .filter(info -> info.version >= 17)
                .findFirst();
        if (preferred.isPresent()) {
            return preferred.get().path;
        }
        if (!installations.isEmpty()) {
            return installations.get(0).path;
        }
        String configured = LauncherConfig.get().getJavaPath();
        if (configured != null && !configured.isBlank()) {
            return configured;
        }
        throw new IOException("找不到可用的 Java 运行时，无法运行加载器安装器。请在设置里指定 Java 路径。");
    }

    private String tryFetchSha1(String url) {
        try {
            String sha1 = Http.getString(url + ".sha1").trim();
            // 有的仓库返回 "hash  文件名"
            int space = sha1.indexOf(' ');
            if (space > 0) {
                sha1 = sha1.substring(0, space);
            }
            return sha1.matches("[0-9a-fA-F]{40}") ? sha1 : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static JsonArray parseArray(String json) throws IOException {
        try {
            JsonElement element = JsonParser.parseString(json);
            if (!element.isJsonArray()) {
                throw new IOException("接口返回的不是 JSON 数组");
            }
            return element.getAsJsonArray();
        } catch (RuntimeException e) {
            throw new IOException("接口返回内容解析失败: " + e.getMessage(), e);
        }
    }

    private static void writeJson(Path path, JsonObject json) throws IOException {
        LauncherPaths.createDirectories(path.getParent());
        Files.writeString(path, VersionJson.gson().toJson(json), StandardCharsets.UTF_8);
    }

    private static void cleanup(Path dir) {
        try {
            VersionManager.deleteRecursively(dir);
        } catch (IOException ignored) {
            // 临时目录清理失败不影响安装结果
        }
    }
}
