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
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * OptiFine（高清修复）安装器。
 *
 * <p>OptiFine 有两种截然不同的安装方式，必须按基础加载器区分：</p>
 *
 * <ul>
 *   <li><b>Forge</b>：OptiFine 走 Forge 的 {@code ITransformationService}，
 *       必须以「模组」身份放进 {@code mods/}。官方安装器生成的
 *       {@code net.minecraft.launchwrapper.Launch} 版本会让 Forge 直接崩，
 *       所以这里只取它解压出来的补丁 jar，丢进 mods 目录，版本本身不动。</li>
 *   <li><b>原版</b>：安装器生成的 launchwrapper 版本可以正常启动，
 *       按官方流程导入成一个新版本。</li>
 *   <li><b>Fabric / Quilt / NeoForge</b>：不兼容，直接拒绝并给出替代方案。</li>
 * </ul>
 *
 * <p>官方安装器写死了 {@code %APPDATA%\.minecraft}，所以这里搭一个临时
 * APPDATA 骗它，再把产物搬回真正的游戏目录。</p>
 */
public final class OptiFineInstaller {

    /** BMCLAPI 的 OptiFine 元数据：/optifine/{mc} */
    private static final String BMCLAPI = "https://bmclapi2.bangbang93.com/optifine";
    /** 官方站，BMCLAPI 不可用时兜底解析 */
    private static final String OFFICIAL = "https://optifine.net";

    /** 缓存版本列表，切换游戏版本时别重复请求 */
    private static final java.util.Map<String, List<OptiFineVersion>> CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    private final Path gameDir;
    private final VersionResolver resolver;

    public OptiFineInstaller(Path gameDir) {
        this.gameDir = gameDir;
        this.resolver = new VersionResolver(gameDir);
    }

    // ========== 版本记录 ==========

    /**
     * 一条 OptiFine 版本。
     *
     * @param type          HD_U / HD_U_I5 之类
     * @param patch         I6 / pre4
     * @param forgeVersion  官方标注的配套 Forge 版本，可能是 "Forge N/A"
     */
    public record OptiFineVersion(String mcVersion, String type, String patch, String filename,
                                  String forgeVersion) {

        /** 完整版号，例如 HD_U_I6 */
        public String edition() {
            return type + (patch == null || patch.isBlank() ? "" : "_" + patch);
        }

        /** 是否是预览版 */
        public boolean preview() {
            return filename != null && filename.toLowerCase(Locale.ROOT).startsWith("preview_");
        }

        public boolean stable() {
            return !preview();
        }

        /** BMCLAPI 的下载路径：/optifine/{mc}/{type}/{patch} */
        public String downloadPath() {
            return "/" + mcVersion + "/" + type + "/" + patch;
        }

        /** 官方标注的 Forge 版本号，没有返回空串 */
        public String requiredForge() {
            if (forgeVersion == null) {
                return "";
            }
            String value = forgeVersion.replace("Forge", "").replace("#", "").trim();
            return "N/A".equalsIgnoreCase(value) ? "" : value;
        }

        /**
         * 解压出来的补丁 jar 名，同时也是官方版本目录里的库名。
         * 形如 {@code OptiFine-1.20.1_HD_U_I6.jar}。
         */
        public String libraryFileName() {
            return "OptiFine-" + mcVersion + "_" + edition() + ".jar";
        }

        /**
         * 原版流程下安装器生成的版本目录名。
         *
         * <p>规则是 {@code <mc>-OptiFine_<edition>}，例如
         * {@code 1.20.1-OptiFine_HD_U_I6}。</p>
         */
        public String versionId() {
            return mcVersion + "-OptiFine_" + edition();
        }

        /** 放进 mods 时用的文件名，跟官方下载名一致，便于识别 */
        public String modFileName() {
            return "OptiFine_" + mcVersion + "_" + edition() + ".jar";
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder(edition());
            if (preview()) {
                sb.append("  (预览)");
            }
            String forge = requiredForge();
            if (!forge.isEmpty()) {
                sb.append("  · Forge ").append(forge);
            }
            return sb.toString();
        }
    }

    // ========== 兼容性 ==========

    /**
     * 兼容性结论。
     *
     * @param supported 能不能装
     * @param level     提示级别，决定 UI 用什么颜色
     */
    public record Compatibility(boolean supported, Level level, String message) {

        public enum Level { OK, WARN, BLOCK }

        public static Compatibility ok(String message) {
            return new Compatibility(true, Level.OK, message);
        }

        public static Compatibility warn(String message) {
            return new Compatibility(true, Level.WARN, message);
        }

        public static Compatibility block(String message) {
            return new Compatibility(false, Level.BLOCK, message);
        }
    }

    /**
     * 判断 OptiFine 能否与指定加载器共存。
     *
     * <p>这是「自动判断兼容性」的核心入口：UI 拿到结论后禁用安装按钮
     * 或给出警告，安装流程也会再校验一次。</p>
     */
    public static Compatibility compatibility(LoaderType loader) {
        LoaderType type = loader == null ? LoaderType.VANILLA : loader;
        return switch (type) {
            case VANILLA -> Compatibility.ok("原版：安装后生成独立版本，可正常启动");
            case FORGE -> Compatibility.ok("Forge：OptiFine 作为模组加载，官方支持");
            case FABRIC -> Compatibility.block(
                    "Fabric 与 OptiFine 不兼容。Fabric 请改用 Sodium（钠）+ Iris 光影；"
                            + "硬要装需要 OptiFabric 桥接，稳定性没有保证。");
            case QUILT -> Compatibility.block(
                    "Quilt 与 OptiFine 不兼容（沿用 Fabric 的加载机制）。请改用 Sodium + Iris。");
            case NEOFORGE -> Compatibility.block(
                    "NeoForge 与 OptiFine 不兼容，OptiFine 从未提供 NeoForge 版本。"
                            + "请改用 Embeddium / Sodium 系替代。");
            case OPTIFINE -> Compatibility.block("OptiFine 不能叠在自己身上；请选择原版或 Forge 作为基础版本");
        };
    }

    /** 只看能不能装 */
    public static boolean isCompatible(LoaderType loader) {
        return compatibility(loader).supported();
    }

    /**
     * 叠加 Forge 版本号的兼容性检查。
     *
     * <p>OptiFine 每个版本都标注了它测试过的 Forge 版本，差太多会崩。
     * 这里只做提示，不强制拦截——同一个小版本通常仍能跑。</p>
     */
    public Compatibility compatibilityWithForge(LoaderType loader, OptiFineVersion optiFine,
                                               String installedForgeVersion) {
        Compatibility base = compatibility(loader);
        if (!base.supported() || optiFine == null || installedForgeVersion == null
                || installedForgeVersion.isBlank()) {
            return base;
        }
        String required = optiFine.requiredForge();
        if (required.isEmpty()) {
            return base;
        }
        String installed = normalizeForge(installedForgeVersion);
        String expected = normalizeForge(required);
        if (installed.equals(expected)) {
            return Compatibility.ok("Forge " + installedForgeVersion
                    + "：与 OptiFine " + optiFine.edition() + " 官方标注版本一致");
        }
        return Compatibility.warn("OptiFine " + optiFine.edition() + " 官方标注配套 Forge "
                + required + "，当前是 " + installedForgeVersion
                + "。版本相近一般可用，若启动崩溃请换成标注的 Forge 版本。");
    }

    private static String normalizeForge(String version) {
        String value = version == null ? "" : version.trim();
        int dash = value.lastIndexOf('-');
        if (dash >= 0) {
            value = value.substring(dash + 1);
        }
        return value;
    }

    // ========== 版本列表 ==========

    /** 列出某个 Minecraft 版本可用的 OptiFine（稳定版在前、新到旧）。 */
    public List<OptiFineVersion> availableVersions(String mcVersion, TaskMonitor monitor) throws IOException {
        String key = mcVersion == null ? "" : mcVersion.trim();
        List<OptiFineVersion> cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }

        List<OptiFineVersion> versions;
        try {
            versions = fetchVersionList(key);
        } catch (IOException | RuntimeException e) {
            monitor.log("从 BMCLAPI 获取 OptiFine 列表失败（" + e.getMessage() + "），尝试官方源");
            versions = fetchOfficialList(key);
        }
        if (versions.isEmpty()) {
            throw new IOException("OptiFine 没有支持 Minecraft " + key + " 的版本");
        }

        versions.sort(Comparator
                .comparing(OptiFineVersion::stable).reversed()
                .thenComparing(OptiFineVersion::edition, Comparator.reverseOrder()));
        List<OptiFineVersion> result = List.copyOf(versions);
        CACHE.put(key, result);
        return result;
    }

    private List<OptiFineVersion> fetchVersionList(String mcVersion) throws IOException {
        return parseVersionArray(Http.getString(BMCLAPI + "/" + mcVersion), mcVersion);
    }

    /** 官方站只有 HTML，做极简兜底 */
    private List<OptiFineVersion> fetchOfficialList(String mcVersion) {
        try {
            String html = Http.getString(OFFICIAL + "/" + mcVersion + "/");
            List<OptiFineVersion> versions = new ArrayList<>();
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("OptiFine_" + java.util.regex.Pattern.quote(mcVersion)
                            + "_(HD_U_[A-Z]\\d+)\\.jar")
                    .matcher(html);
            while (matcher.find()) {
                String edition = matcher.group(1);
                int split = edition.lastIndexOf('_');
                versions.add(new OptiFineVersion(mcVersion, edition.substring(0, split),
                        edition.substring(split + 1),
                        "OptiFine_" + mcVersion + "_" + edition + ".jar", null));
            }
            return versions;
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    private List<OptiFineVersion> parseVersionArray(String json, String mcVersion) {
        List<OptiFineVersion> versions = new ArrayList<>();
        JsonArray array = JsonParser.parseString(json).getAsJsonArray();
        for (JsonElement element : array) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject object = element.getAsJsonObject();
            String mc = string(object, "mcversion");
            String type = string(object, "type");
            String patch = string(object, "patch");
            if (mc == null || type == null || patch == null || !mc.equals(mcVersion)) {
                continue;
            }
            versions.add(new OptiFineVersion(mc, type, patch,
                    string(object, "filename"), string(object, "forge")));
        }
        return versions;
    }

    public static void clearCache() {
        CACHE.clear();
    }

    // ========== 安装 ==========

    /**
     * 安装结果。
     *
     * @param versionId      实际生效的版本（Forge 场景就是原版本，因为 mod 直接进了它的 mods）
     * @param asMod          是否以 mod 形式安装
     */
    public record InstallResult(String versionId, OptiFineVersion optiFine, LoaderType baseLoader,
                                boolean asMod, boolean alreadyInstalled) {

        public String summary() {
            return "OptiFine " + optiFine.edition() + " → "
                    + (asMod ? versionId + " 的 mods/" : versionId);
        }
    }

    /**
     * 把 OptiFine 装到指定版本上。
     *
     * @param targetVersionId 基础版本（原版或 Forge 版本）的目录名
     * @param customName      原版流程下生成的版本名，null 用默认名
     */
    public InstallResult install(String targetVersionId, OptiFineVersion optiFine,
                                 String customName, String javaPath, TaskMonitor monitor)
            throws IOException {
        if (targetVersionId == null || targetVersionId.isBlank()) {
            throw new IOException("请先选择一个要安装 OptiFine 的基础版本");
        }
        if (!resolver.isInstalled(targetVersionId)) {
            throw new IOException("基础版本 " + targetVersionId + " 不存在，请先安装它");
        }

        LoaderType baseLoader = detectLoader(targetVersionId);
        Compatibility compat = compatibility(baseLoader);
        if (!compat.supported()) {
            throw new IOException("无法在 " + baseLoader.displayName() + " 上安装 OptiFine："
                    + compat.message());
        }

        // Forge：OptiFine 只能当模组用
        if (baseLoader == LoaderType.FORGE) {
            return installAsForgeMod(targetVersionId, optiFine, javaPath, monitor);
        }
        return installAsStandalone(targetVersionId, optiFine, customName, javaPath, monitor);
    }

    /** 判断一个已安装版本实际用的加载器 */
    public LoaderType detectLoader(String versionId) {
        try {
            VersionJson base = resolver.resolve(versionId);
            LoaderType loader = LoaderType.detect(base.mainClass, libraryNames(base), versionId);
            if (loader != LoaderType.VANILLA) {
                return loader;
            }
        } catch (IOException | RuntimeException ignored) {
            // 读不到就交给深度判断
        }
        LoaderType deep = resolver.deepLoaderType(versionId);
        return deep == null ? LoaderType.VANILLA : deep;
    }

    /**
     * Forge 路径：只取补丁 jar，放进该版本的 mods 目录。
     *
     * <p>不新建版本，也就不破坏用户原有的 mods（版本隔离时 mods 目录是
     * 按版本分开的，新建版本反而会让原 mods 消失）。</p>
     */
    private InstallResult installAsForgeMod(String targetVersionId, OptiFineVersion optiFine,
                                            String javaPath, TaskMonitor monitor) throws IOException {
        Path modsDir = modsDirOf(targetVersionId);
        Path modTarget = modsDir.resolve(optiFine.modFileName());
        if (Files.isRegularFile(modTarget)) {
            monitor.log("mods 里已有 " + modTarget.getFileName() + "，跳过安装");
            return new InstallResult(targetVersionId, optiFine, LoaderType.FORGE,
                    true, true);
        }

        Path tempRoot = LauncherPaths.createDirectories(
                gameDir.resolve("temp").resolve("optifine-" + System.nanoTime()));
        try {
            // 原版流程可能已经把补丁 jar 拷进 libraries 了，直接复用省一次 7MB 下载
            Path reused = existingOptiFineLibrary(optiFine);
            if (reused != null) {
                monitor.log("复用已安装的 OptiFine 库: " + reused.getFileName());
                LauncherPaths.createDirectories(modsDir);
                Files.copy(reused, modTarget, StandardCopyOption.REPLACE_EXISTING);
                monitor.log("已放入 mods: " + modTarget.getFileName());
                monitor.log("[成功] OptiFine 已作为 Forge 模组安装，启动 "
                        + targetVersionId + " 即可生效");
                return new InstallResult(targetVersionId, optiFine, LoaderType.FORGE,
                        true, false);
            }

            Path installerJar = downloadInstaller(optiFine, tempRoot, monitor);
            Path fakeAppData = prepareFakeAppData(tempRoot, targetVersionId, LoaderType.FORGE);
            Path fakeMinecraft = fakeAppData.resolve(".minecraft");

            runInstaller(resolveJava(javaPath), installerJar, fakeAppData,
                    monitor.scoped(0.35, 0.8));

            Path extracted = findExtractedJar(fakeMinecraft, optiFine);
            if (extracted == null) {
                throw new IOException("OptiFine 安装器没有解压出补丁 jar");
            }

            LauncherPaths.createDirectories(modsDir);
            Files.copy(extracted, modTarget, StandardCopyOption.REPLACE_EXISTING);
            monitor.log("已放入 mods: " + modTarget.getFileName());
            monitor.log("[成功] OptiFine 已作为 Forge 模组安装，启动 "
                    + targetVersionId + " 即可生效");
            return new InstallResult(targetVersionId, optiFine, LoaderType.FORGE,
                    true, false);
        } finally {
            cleanup(tempRoot);
        }
    }

    /**
     * 原版路径：按官方流程生成一个 launchwrapper 版本。
     */
    private InstallResult installAsStandalone(String targetVersionId, OptiFineVersion optiFine,
                                              String customName, String javaPath,
                                              TaskMonitor monitor) throws IOException {
        String versionId = (customName == null || customName.isBlank())
                ? optiFine.versionId() : customName.trim();

        if (resolver.isInstalled(versionId)) {
            monitor.log("版本 " + versionId + " 已存在，将只做完整性校验");
            new VersionInstaller(gameDir).ensureRuntime(versionId, monitor.scoped(0.5, 1.0));
            return new InstallResult(versionId, optiFine, LoaderType.VANILLA, false, true);
        }

        Path tempRoot = LauncherPaths.createDirectories(
                gameDir.resolve("temp").resolve("optifine-" + System.nanoTime()));
        try {
            Path installerJar = downloadInstaller(optiFine, tempRoot, monitor);
            Path fakeAppData = prepareFakeAppData(tempRoot, targetVersionId, LoaderType.VANILLA);
            Path fakeMinecraft = fakeAppData.resolve(".minecraft");

            runInstaller(resolveJava(javaPath), installerJar, fakeAppData,
                    monitor.scoped(0.35, 0.75));

            Path generatedDir = LauncherPaths.versionDir(fakeMinecraft, optiFine.versionId());
            if (!Files.isDirectory(generatedDir)) {
                throw new IOException("OptiFine 安装器没有生成版本目录: " + optiFine.versionId());
            }
            importGeneratedVersion(fakeMinecraft, generatedDir, optiFine.versionId(),
                    versionId, targetVersionId, monitor.scoped(0.75, 1.0));

            monitor.log("[成功] OptiFine 安装完成：" + versionId);
            return new InstallResult(versionId, optiFine, LoaderType.VANILLA, false, false);
        } finally {
            cleanup(tempRoot);
        }
    }

    /**
     * 下载 OptiFine 安装器。
     *
     * <p>安装器有 7MB，国内直连经常在最后几 MB 断掉，所以失败后
     * 清掉半截文件重试几次，而不是让用户看到「fixed content-length」这种报错。</p>
     */
    private Path downloadInstaller(OptiFineVersion optiFine, Path tempRoot, TaskMonitor monitor)
            throws IOException {
        Path installerJar = tempRoot.resolve("OptiFine-installer.jar");
        String url = BMCLAPI + optiFine.downloadPath();
        monitor.status("正在下载 OptiFine " + optiFine.edition() + " ...");
        monitor.log("下载地址: " + url);

        IOException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                // 断点续传不可靠，每次重下都先删掉残缺文件
                Files.deleteIfExists(installerJar);
                Http.download(url, installerJar, null, 0L,
                        monitor.scoped(0.0, 0.35), 0, 1);
                return installerJar;
            } catch (IOException e) {
                last = e;
                if (attempt < 3) {
                    monitor.log("下载中断（" + e.getMessage() + "），第 "
                            + attempt + " 次重试 ...");
                    try {
                        Thread.sleep(1000L * attempt);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IOException("下载被中断", interrupted);
                    }
                }
            }
        }
        throw new IOException("下载 OptiFine 安装器失败（已重试 3 次）: "
                + (last == null ? "未知错误" : last.getMessage()), last);
    }

    /**
     * 该版本实际使用的 mods 目录。
     *
     * <p>必须基于本安装器自己的 {@code gameDir} 计算，不能走全局配置——
     * 否则测试或指定其它游戏目录时会写进用户的主目录。</p>
     */
    public Path modsDirOf(String versionId) {
        if (LauncherConfig.get().isVersionIsolation()
                && versionId != null && !versionId.isBlank()) {
            return LauncherPaths.isolatedGameDir(gameDir, versionId).resolve("mods");
        }
        return gameDir.resolve("mods");
    }

    /**
     * 搭一个假 APPDATA：官方安装器只认 {@code %APPDATA%\.minecraft}。
     *
     * <p>把目标版本连同客户端 jar 复制进去，库目录留空（安装器只写自己的库），
     * 这样既不污染真实目录，也不会因为软链权限失败。</p>
     */
    private Path prepareFakeAppData(Path tempRoot, String targetVersionId, LoaderType baseLoader)
            throws IOException {
        Path fakeAppData = LauncherPaths.createDirectories(tempRoot.resolve("appdata"));
        Path fakeMinecraft = LauncherPaths.createDirectories(fakeAppData.resolve(".minecraft"));
        Path fakeVersions = LauncherPaths.createDirectories(fakeMinecraft.resolve("versions"));
        LauncherPaths.createDirectories(fakeMinecraft.resolve("libraries"));
        LauncherPaths.createDirectories(fakeMinecraft.resolve("assets"));
        writeLauncherProfiles(fakeMinecraft);

        // 安装器按「原版版本号」找目录，Forge 的版本名它不认识，所以要伪装
        String mcVersion = resolver.baseVersion(targetVersionId);
        copyVersionForInstaller(LauncherPaths.versionDir(gameDir, targetVersionId),
                fakeVersions.resolve(mcVersion), mcVersion);
        return fakeAppData;
    }

    /**
     * 写一个空的 launcher_profiles.json。
     *
     * <p>官方安装器装完补丁后会去改这个文件并写启动配置；文件不在就直接
     * 弹窗报错（无头环境下变成 HeadlessException 退出码 1）。</p>
     */
    private void writeLauncherProfiles(Path fakeMinecraft) throws IOException {
        JsonObject profiles = new JsonObject();
        profiles.add("profiles", new JsonObject());
        profiles.add("settings", new JsonObject());
        profiles.addProperty("version", 3);
        Files.writeString(fakeMinecraft.resolve("launcher_profiles.json"),
                profiles.toString(), StandardCharsets.UTF_8);
    }

    /** 把目标版本复制成安装器认识的「原版」目录 */
    private void copyVersionForInstaller(Path source, Path target, String mcVersion)
            throws IOException {
        Files.createDirectories(target);
        String sourceId = source.getFileName().toString();
        Path sourceJson = source.resolve(sourceId + ".json");
        if (!Files.isRegularFile(sourceJson)) {
            throw new IOException("找不到基础版本的版本配置: " + sourceJson);
        }
        JsonObject raw = JsonParser.parseString(
                Files.readString(sourceJson, StandardCharsets.UTF_8)).getAsJsonObject();
        raw.addProperty("id", mcVersion);
        Files.writeString(target.resolve(mcVersion + ".json"), raw.toString(),
                StandardCharsets.UTF_8);

        Path jar = findBaseJar(source, raw, mcVersion);
        if (jar != null) {
            Files.copy(jar, target.resolve(mcVersion + ".jar"),
                    StandardCopyOption.REPLACE_EXISTING);
        } else {
            throw new IOException("基础版本缺少客户端 jar，无法应用 OptiFine 补丁");
        }
    }

    /** 找基础版本的客户端 jar */
    private Path findBaseJar(Path versionDir, JsonObject raw, String mcVersion) {
        try {
            String selfId = versionDir.getFileName().toString();
            Path own = versionDir.resolve(selfId + ".jar");
            if (Files.isRegularFile(own)) {
                return own;
            }
            String jarName = string(raw, "jar");
            if (jarName != null && !jarName.isBlank()) {
                Path jar = LauncherPaths.versionDir(gameDir, jarName).resolve(jarName + ".jar");
                if (Files.isRegularFile(jar)) {
                    return jar;
                }
            }
            for (String id : resolver.inheritanceChain(selfId)) {
                Path inherited = LauncherPaths.versionDir(gameDir, id).resolve(id + ".jar");
                if (Files.isRegularFile(inherited)) {
                    return inherited;
                }
            }
            Path vanilla = LauncherPaths.versionDir(gameDir, mcVersion).resolve(mcVersion + ".jar");
            if (Files.isRegularFile(vanilla)) {
                return vanilla;
            }
        } catch (RuntimeException ignored) {
            // 找不到就让上层报错
        }
        return null;
    }

    /** 已安装到 libraries 里的 OptiFine 补丁 jar；没有返回 null */
    private Path existingOptiFineLibrary(OptiFineVersion optiFine) {
        Path path = LauncherPaths.librariesDir(gameDir)
                .resolve("optifine").resolve("OptiFine")
                .resolve(optiFine.mcVersion() + "_" + optiFine.edition())
                .resolve(optiFine.libraryFileName());
        return Files.isRegularFile(path) ? path : null;
    }

    /** 在假 APPDATA 里定位安装器解压出的补丁 jar */
    private Path findExtractedJar(Path fakeMinecraft, OptiFineVersion optiFine) {
        Path expected = fakeMinecraft.resolve("libraries").resolve("optifine").resolve("OptiFine")
                .resolve(optiFine.mcVersion() + "_" + optiFine.edition())
                .resolve(optiFine.libraryFileName());
        if (Files.isRegularFile(expected)) {
            return expected;
        }
        // 版号组合可能有出入，兜底扫一遍
        Path root = fakeMinecraft.resolve("libraries").resolve("optifine").resolve("OptiFine");
        if (!Files.isDirectory(root)) {
            return null;
        }
        try (var stream = Files.walk(root, 3)) {
            return stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".jar"))
                    .findFirst().orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * 原版流程：把假目录里生成的版本配置、客户端 jar、OptiFine 库搬回真实目录。
     */
    private void importGeneratedVersion(Path fakeMinecraft, Path generatedDir, String generatedId,
                                        String finalId, String targetVersionId,
                                        TaskMonitor monitor) throws IOException {
        Path versionDir = LauncherPaths.versionDir(gameDir, finalId);
        LauncherPaths.createDirectories(versionDir);

        JsonObject json = JsonParser.parseString(Files.readString(
                generatedDir.resolve(generatedId + ".json"), StandardCharsets.UTF_8)).getAsJsonObject();
        json.addProperty("id", finalId);
        // 继承指向真正的基础版本（用户可能选的不是同名原版）
        json.addProperty("inheritsFrom", targetVersionId);

        // 1. 把安装器生成的 OptiFine 库复制到真实 libraries
        Path fakeLibraries = fakeMinecraft.resolve("libraries");
        if (json.has("libraries") && json.get("libraries").isJsonArray()) {
            for (JsonElement element : json.getAsJsonArray("libraries")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject library = element.getAsJsonObject();
                String name = string(library, "name");
                if (name == null || !name.startsWith("optifine:")) {
                    continue;
                }
                VersionJson.Library model = VersionJson.gson()
                        .fromJson(library, VersionJson.Library.class);
                String relative = LibraryResolver.mavenPath(model, null);
                if (relative == null) {
                    continue;
                }
                Path source = fakeLibraries.resolve(relative);
                Path targetLib = LauncherPaths.librariesDir(gameDir).resolve(relative);
                if (Files.isRegularFile(source) && !Files.exists(targetLib)) {
                    LauncherPaths.createDirectories(targetLib.getParent());
                    Files.copy(source, targetLib, StandardCopyOption.REPLACE_EXISTING);
                    monitor.log("已复制库: " + relative);
                }
            }
        }

        // 2. 版本 JSON
        Files.writeString(versionDir.resolve(finalId + ".json"), json.toString(),
                StandardCharsets.UTF_8);
        monitor.log("已写入版本配置: " + finalId + ".json");

        // 3. 客户端 jar
        Path generatedJar = generatedDir.resolve(generatedId + ".jar");
        if (Files.isRegularFile(generatedJar)) {
            Files.copy(generatedJar, versionDir.resolve(finalId + ".jar"),
                    StandardCopyOption.REPLACE_EXISTING);
            monitor.log("已复制客户端 jar");
        }

        // 4. 补依赖与资源
        monitor.status("正在补齐依赖 ...");
        new VersionInstaller(gameDir).ensureRuntime(finalId, monitor.scoped(0.9, 1.0));
    }

    // ========== 运行安装器 ==========

    private void runInstaller(String java, Path installerJar, Path fakeAppData,
                              TaskMonitor monitor) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(java,
                "-Djava.awt.headless=true",
                "-cp", installerJar.toAbsolutePath().toString(),
                "optifine.Installer");
        builder.directory(fakeAppData.toFile());
        builder.environment().put("APPDATA", fakeAppData.toAbsolutePath().toString());
        builder.redirectErrorStream(true);

        Process process = builder.start();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                // 安装器会刷几千行补丁明细，只保留关键行
                if (line.startsWith("Mod:") || line.startsWith("Same:")) {
                    continue;
                }
                monitor.log("[OptiFine] " + line);
            }
        }

        try {
            if (!process.waitFor(10, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new IOException("OptiFine 安装器超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new IOException("OptiFine 安装被中断", e);
        }
        int exit = process.exitValue();
        if (exit != 0) {
            throw new IOException("OptiFine 安装器退出码: " + exit);
        }
    }

    private String resolveJava(String javaPath) throws IOException {
        if (javaPath != null && !javaPath.isBlank()) {
            return javaPath;
        }
        String configured = LauncherConfig.get().getJavaPath();
        if (configured != null && !configured.isBlank()) {
            return configured;
        }
        List<JavaUtil.JavaInfo> installations = JavaUtil.findJavaInstallationsCached();
        if (installations.isEmpty()) {
            throw new IOException("没有可用的 Java 来运行 OptiFine 安装器");
        }
        // OptiFine 安装器在 Java 8 上最稳，没有就用最低版本
        return installations.get(installations.size() - 1).path;
    }

    // ========== 工具 ==========

    private static List<String> libraryNames(VersionJson version) {
        List<String> names = new ArrayList<>();
        if (version != null) {
            for (VersionJson.Library library : version.librariesOrEmpty()) {
                if (library.name != null) {
                    names.add(library.name);
                }
            }
        }
        return names;
    }

    private static String string(JsonObject object, String key) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
            return null;
        }
        try {
            return object.get(key).getAsString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void cleanup(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (var stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 临时文件删不掉不影响安装结果
                }
            });
        } catch (IOException ignored) {
            // 同上
        }
    }
}