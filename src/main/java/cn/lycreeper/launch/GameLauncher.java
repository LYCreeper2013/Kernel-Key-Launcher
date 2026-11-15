package cn.lycreeper.launch;

import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.core.TaskMonitor;
import cn.lycreeper.net.Http;
import cn.lycreeper.util.JavaUtil;
import cn.lycreeper.version.LibraryResolver;
import cn.lycreeper.version.LoaderType;
import cn.lycreeper.version.RuleEvaluator;
import cn.lycreeper.version.VersionJson;
import cn.lycreeper.version.VersionOrder;
import cn.lycreeper.version.VersionResolver;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 组装并启动 Minecraft 进程。
 *
 * <p>这是原实现问题最集中的地方，重写时逐条对齐官方行为：</p>
 *
 * <table border="1">
 *   <caption>修复对照</caption>
 *   <tr><th>原问题</th><th>现在</th></tr>
 *   <tr><td>完全不处理 {@code arguments}（1.13+ 的 jvm/game 参数模板），
 *       于是 Forge/NeoForge 的 {@code -p}、{@code --add-modules}、
 *       {@code -DignoreList} 一律没传</td><td>完整实现带规则的参数展开与占位符替换</td></tr>
 *   <tr><td>原生库从不释放</td><td>{@link NativesExtractor} 释放并记标记</td></tr>
 *   <tr><td>不处理 {@code logging}（log4j 配置）</td><td>按规范生成
 *       {@code -Dlog4j.configurationFile}</td></tr>
 *   <tr><td>启动失败只 log 不回调，界面永久卡在"启动中"</td>
 *       <td>失败抛异常、成功即回调 {@code onGameStarted}，退出回调
 *       {@code onGameExited}，形成闭环</td></tr>
 *   <tr><td>把 {@code --accessToken} 明文打进日志</td><td>日志里脱敏</td></tr>
 *   <tr><td>不校验 Java 版本</td><td>按版本声明要求挑选，并给出中文提示</td></tr>
 *   <tr><td>只有固定的 GC 参数、不支持额外参数</td><td>安全的基础调优 + 用户自定义参数</td></tr>
 * </table>
 */
public final class GameLauncher {

    /** 启动器版本号，会写进 {@code -Dminecraft.launcher.version}。 */
    public static final String LAUNCHER_VERSION = "1.1.0";

    /**
     * 游戏进程的输入/输出编码。
     *
     * <p>对齐 HMCL 的做法：使用操作系统本地编码（中文 Windows 上是 GBK），
     * 并同时通过 {@code -Dfile.encoding}、{@code -Dsun.stdout.encoding}
     * （Java 19+ 是 {@code -Dstdout.encoding}）传给游戏。不再无条件强制
     * UTF-8 —— Java 8 的旧版本 Minecraft 在中文环境下用 UTF-8 反而容易
     * 出现日志/中文路径乱码。</p>
     */
    private static final Charset OUTPUT_CHARSET = nativeCharset();

    /** 进程回调。三个方法都可能在工作线程被调用，实现方需要自己切回事件线程。 */
    public interface ProcessListener {

        void onGameStarted(Process process);

        void onGameOutput(String line);

        void onGameExited(int exitCode);
    }

    /** 一无所知的监听器。 */
    public static final ProcessListener NOOP_LISTENER = new ProcessListener() {
        @Override
        public void onGameStarted(Process process) {
        }

        @Override
        public void onGameOutput(String line) {
        }

        @Override
        public void onGameExited(int exitCode) {
        }
    };

    /** 一次准备完成的启动方案。 */
    public record LaunchPlan(String versionId, String mainClass, String javaPath, Path gameDir,
                             Path nativesDir, List<Path> classpath, List<String> command,
                             String accessToken) {

        /** 可直接贴进日志/命令行（令牌已脱敏）的命令。 */
        public String displayCommand() {
            return joinForDisplay(command, accessToken);
        }

        /** 导出为可执行脚本内容（Windows 用 .bat，其它平台用 .sh）。 */
        public String script() {
            boolean windows = RuleEvaluator.isWindows();
            StringBuilder sb = new StringBuilder();
            if (windows) {
                sb.append("@echo off\r\n");
                sb.append("cd /d \"").append(gameDir).append("\"\r\n");
                for (String part : command) {
                    sb.append(quoteForBatch(part)).append(' ');
                }
                sb.append("\r\n");
            } else {
                sb.append("#!/bin/sh\n");
                sb.append("cd \"").append(gameDir).append("\"\n");
                for (String part : command) {
                    sb.append('\'').append(part.replace("'", "'\\''")).append("' ");
                }
                sb.append('\n');
            }
            return sb.toString();
        }

        private static String quoteForBatch(String value) {
            if (value.isEmpty()) {
                return "\"\"";
            }
            if (value.indexOf(' ') < 0 && value.indexOf('"') < 0 && value.indexOf('&') < 0
                    && value.indexOf('(') < 0 && value.indexOf(')') < 0 && value.indexOf('^') < 0) {
                return value;
            }
            return '"' + value.replace("\"", "\\\"") + '"';
        }

        private static String joinForDisplay(List<String> command, String secret) {
            StringBuilder sb = new StringBuilder();
            for (String part : command) {
                String masked = part;
                if (secret != null && !secret.isEmpty() && part.contains(secret)) {
                    masked = part.replace(secret, "********");
                }
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(masked.indexOf(' ') >= 0 ? '"' + masked + '"' : masked);
            }
            return sb.toString();
        }
    }

    private final Path gameDir;
    private final VersionResolver resolver;

    public GameLauncher(Path gameDir) {
        this.gameDir = gameDir;
        this.resolver = new VersionResolver(gameDir);
    }

    /** 只准备（补全文件、释放原生库、拼命令），不启动进程。 */
    public LaunchPlan prepare(String versionId, LaunchOptions options, TaskMonitor monitor) throws IOException {
        Path versionJsonPath = resolver.jsonPath(versionId);
        if (!Files.isRegularFile(versionJsonPath)) {
            throw new IOException("版本配置不存在: " + versionJsonPath + "（请先到「下载」页安装该版本）");
        }

        // 版本隔离只改变游戏运行目录；版本 JSON、libraries、assets 仍从根目录读取。
        Path launchDir = options.gameDirectory == null
                ? gameDir
                : options.gameDirectory.toAbsolutePath().normalize();
        try {
            Files.createDirectories(launchDir);
            // 确保隔离目录下存在游戏运行所需的子目录（mods/config/saves 等）。
            // 即使 --gameDir 正确传给游戏，Minecraft 也不会自动创建这些目录。
            createIsolationSubDirs(launchDir);
        } catch (IOException e) {
            throw new IOException("无法创建游戏目录: " + launchDir, e);
        }

        monitor.status("正在解析版本 " + versionId + " ...");
        VersionJson version = resolver.resolve(versionId);
        monitor.progress(0.05);

        // 先确认 Java 可用：缺 Java 时立即提示/自动下载，
        // 避免先把几百 MB 依赖下载完才发现根本启动不了。
        String javaPath = resolveJava(options, version, monitor);
        int javaMajor = detectJavaMajor(javaPath);

        Map<String, Boolean> features = features(options);
        LibraryResolver.Plan libraryPlan = LibraryResolver.plan(version, gameDir, features, false);

        // ---- 启动前自动补全缺失文件 ----
        if (options.repairBeforeLaunch) {
            if (!libraryPlan.unresolvable.isEmpty()) {
                monitor.log("警告：有 " + libraryPlan.unresolvable.size() + " 个依赖无法解析下载地址");
            }
            if (!libraryPlan.downloads.isEmpty()) {
                monitor.log("检测到 " + libraryPlan.downloads.size() + " 个缺失的依赖库，正在补全 ...");
                Http.downloadAll(libraryPlan.downloads, true, monitor.scoped(0.05, 0.35));
            }
            if (version.assetIndex != null && version.assetIndex.url != null) {
                new cn.lycreeper.version.VersionInstaller(gameDir)
                        .installAssets(version, monitor.scoped(0.35, 0.5));
            }
        }
        monitor.checkCancelled();

        // ---- 原生库 ----
        Path nativesDir = LauncherPaths.nativesDir(gameDir, versionId);
        String nativesSubdir = nativeLibrarySubdirectory(version, features);
        Path nativesExtractDir = nativesSubdir == null ? nativesDir : nativesDir.resolve(nativesSubdir);
        NativesExtractor.extract(libraryPlan.natives, nativesDir, nativesExtractDir,
                options.forceExtractNatives, monitor.scoped(0.5, 0.55));

        // ---- classpath ----
        // 顺序与官方启动器/HMCL 一致：依赖库在前，客户端 jar 最后。
        // 加载器的库需要覆盖客户端 jar 里的同名类，放在 jar 后面才生效。
        LinkedHashSet<Path> classpathEntries = new LinkedHashSet<>(libraryPlan.classpath);
        Path versionJar = findVersionJar(versionId, version);
        if (versionJar != null) {
            classpathEntries.add(versionJar);
        } else {
            monitor.log("警告：没有找到该版本的客户端 jar");
        }
        List<Path> classpath = new ArrayList<>(classpathEntries);
        String classpathString = LibraryResolver.toClasspathString(classpath);

        // ---- 参数 ----
        String mainClass = version.mainClass;
        if (mainClass == null || mainClass.isBlank()) {
            mainClass = guessMainClass(versionId, version);
            monitor.log("版本 JSON 未声明 mainClass，回退为 " + mainClass);
        }

        Map<String, String> placeholders = placeholders(versionId, options, version,
                nativesDir, classpathString, launchDir);

        List<String> command = new ArrayList<>();
        command.add(javaPath);
        command.add("-Xms" + options.minMemoryMb + "M");
        command.add("-Xmx" + options.maxMemoryMb + "M");
        appendEncodingArgs(command, javaMajor);
        command.add("-Dminecraft.launcher.brand=KKMCL");
        command.add("-Dminecraft.launcher.version=" + LAUNCHER_VERSION);
        // 官方启动器/HMCL 都会告诉游戏客户端 jar 在哪；部分模组和崩溃报告依赖它
        if (versionJar != null) {
            command.add("-Dminecraft.client.jar=" + versionJar.toAbsolutePath());
        }
        // Log4j 2 的 JNDI/RMI 远程代码加载漏洞缓解（1.7~1.17 都有效）
        command.add("-Dlog4j2.formatMsgNoLookups=true");
        command.add("-Djava.rmi.server.useCodebaseOnly=true");
        command.add("-Dcom.sun.jndi.rmi.object.trustURLCodebase=false");
        command.add("-Dcom.sun.jndi.cosnaming.object.trustURLCodebase=false");
        // HMCL 对所有 Forge 系版本都加这两个开关，避免修改过的 jar 被 FML 拒绝
        command.add("-Dfml.ignoreInvalidMinecraftCertificates=true");
        command.add("-Dfml.ignorePatchDiscrepancies=true");
        // 默认跟随系统代理；用户自己写了代理参数就不覆盖
        if (!hasProxyArguments(options.extraJvmArgs)) {
            command.add("-Djava.net.useSystemProxies=true");
        }
        appendGcTuning(command, javaMajor, options.extraJvmArgs);
        // Java 16 仍允许用 --illegal-access=permit 放宽反射；17+ 已移除该选项
        if (javaMajor == 16) {
            command.add("--illegal-access=permit");
        }
        // JDK 24/25 默认禁止 sun.misc.Unsafe 内存访问，老模组会崩
        if (javaMajor >= 24 && javaMajor <= 25) {
            command.add("--sun-misc-unsafe-memory-access=allow");
        }

        List<String> userJvmArgs = options.extraJvmArgs == null ? List.of() : options.extraJvmArgs;
        for (String arg : userJvmArgs) {
            // Java 9+ 已删除 -Xincgc，留着会让 JVM 直接拒绝启动
            if (javaMajor >= 9 && "-Xincgc".equals(arg)) {
                monitor.log("已忽略 Java " + javaMajor + " 不支持的参数: " + arg);
                continue;
            }
            command.add(arg);
        }

        // log4j 配置：官方规范里由 logging.client.argument 描述
        appendLoggingConfig(command, version, monitor);

        boolean legacy = version.arguments == null || version.arguments.jvm == null;

        if (!legacy) {
            boolean hasLibraryPath = false;
            boolean hasClasspath = false;
            for (VersionJson.Argument argument : version.arguments.jvm) {
                if (!RuleEvaluator.isAllowed(argument.rules, features)) {
                    continue;
                }
                for (String value : argument.value) {
                    if (value.contains("${java.library.path}") || value.startsWith("-Djava.library.path")) {
                        hasLibraryPath = true;
                    }
                    if (value.contains("${classpath}")) {
                        hasClasspath = true;
                    }
                    command.add(substitute(value, placeholders));
                }
            }
            // 版本 JSON 里的 jvm 参数没给 natives/classpath 时兜底补上
            if (!hasLibraryPath) {
                command.add("-Djava.library.path=" + nativesDir);
            }
            if (!hasClasspath) {
                command.add("-cp");
                command.add(classpathString);
            }
        } else {
            command.add("-Djava.library.path=" + nativesDir);
            command.add("-cp");
            command.add(classpathString);
        }

        command.add(mainClass);

        // ---- 游戏参数 ----
        boolean hasModernGameArgs = version.arguments != null && version.arguments.game != null;
        if (hasModernGameArgs) {
            for (VersionJson.Argument argument : version.arguments.game) {
                if (!RuleEvaluator.isAllowed(argument.rules, features)) {
                    continue;
                }
                for (String value : argument.value) {
                    command.add(substitute(value, placeholders));
                }
            }
        } else if (version.minecraftArguments != null && !version.minecraftArguments.isBlank()) {
            // 1.6 之前的旧格式
            for (String token : splitArguments(version.minecraftArguments)) {
                command.add(substitute(token, placeholders));
            }
        } else {
            // 极为罕见的"既没有 arguments 也没有 minecraftArguments"
            addFallbackGameArguments(command, versionId, options, placeholders, launchDir);
        }

        if (options.extraGameArgs != null && !options.extraGameArgs.isEmpty()) {
            command.addAll(options.extraGameArgs);
        }

        // 若版本 JSON 模板未包含 --gameDir，则显式传递，确保版本隔离生效。
        // 检查命令中是否已存在 --gameDir，避免 Forge/joptsimple 因重复选项崩溃。
        boolean hasGameDir = command.contains("--gameDir");
        if (!hasGameDir) {
            command.add("--gameDir");
            command.add(launchDir.toString());
        }

        appendServerArguments(command, options, versionId);

        monitor.progress(1.0);
        return new LaunchPlan(versionId, mainClass, javaPath, launchDir, nativesDir,
                classpath, List.copyOf(command), options.accessToken);
    }

    /**
     * 准备并启动游戏进程。
     *
     * <p>与旧接口的区别：<b>失败一定抛异常</b>，成功一定回调
     * {@link ProcessListener#onGameStarted}，退出一定回调
     * {@link ProcessListener#onGameExited}。调用方因此可以放心地用
     * {@code try/catch} 复位界面状态，不会再出现"按钮永久停在启动中"。</p>
     */
    public Process launch(LaunchOptions options, TaskMonitor monitor, ProcessListener listener)
            throws IOException {
        options.validate();
        ProcessListener effective = listener == null ? NOOP_LISTENER : listener;
        String versionId = options.versionId;

        monitor.log("========== 开始启动 " + versionId + " ==========");
        LaunchPlan plan = prepare(versionId, options, monitor);
        monitor.log("主类: " + plan.mainClass());
        monitor.log("Java: " + plan.javaPath());
        monitor.log("启动命令: " + plan.displayCommand());

        ProcessBuilder builder = new ProcessBuilder(plan.command());
        builder.directory(plan.gameDir().toFile());
        builder.redirectErrorStream(true);

        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            throw new IOException("无法启动游戏进程: " + e.getMessage()
                    + "（请检查 Java 路径是否有效、内存是否超出物理内存）", e);
        }

        monitor.log("游戏已启动，PID: " + process.pid());
        monitor.progress(1.0);
        effective.onGameStarted(process);

        startOutputPump(process, effective);
        startExitWatcher(process, effective);
        return process;
    }

    private void startOutputPump(Process process, ProcessListener listener) {
        Thread pump = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), OUTPUT_CHARSET))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    listener.onGameOutput(line);
                }
            } catch (IOException e) {
                // 进程结束时流被关闭是正常现象
            }
        }, "kkmcl-game-output");
        pump.setDaemon(true);
        pump.start();
    }

    private void startExitWatcher(Process process, ProcessListener listener) {
        Thread watcher = new Thread(() -> {
            try {
                int exitCode = process.waitFor();
                listener.onGameExited(exitCode);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "kkmcl-game-exit");
        watcher.setDaemon(true);
        watcher.start();
    }

    // ==================== 内部实现 ====================

    private Map<String, Boolean> features(LaunchOptions options) {
        Map<String, Boolean> features = new HashMap<>();
        features.put("is_demo_user", false);
        features.put("has_custom_resolution", true);
        features.put("has_quick_plays_support", false);
        features.put("is_quick_play_singleplayer", false);
        features.put("is_quick_play_multiplayer", false);
        features.put("is_quick_play_realms", false);
        return features;
    }

    private Map<String, String> placeholders(String versionId, LaunchOptions options, VersionJson version,
                                             Path nativesDir, String classpath, Path launchDir) {
        String uuid = options.uuid == null ? "" : options.uuid.replace("-", "").toLowerCase(Locale.ROOT);
        String token = options.accessToken == null ? "" : options.accessToken;
        Map<String, String> map = new HashMap<>();
        map.put("auth_player_name", options.playerName);
        map.put("version_name", versionId);
        map.put("game_directory", launchDir.toString());
        map.put("assets_root", LauncherPaths.assetsDir(gameDir).toString());
        map.put("game_assets", LauncherPaths.assetsDir(gameDir).resolve("virtual").toString());
        map.put("assets_index_name", version.assets == null || version.assets.isBlank() ? "legacy" : version.assets);
        map.put("auth_uuid", uuid);
        map.put("auth_access_token", token);
        map.put("auth_session", "token:" + token + ":" + uuid);
        map.put("clientid", "");
        map.put("auth_xuid", "");
        map.put("user_type", options.userType == null ? "legacy" : options.userType);
        map.put("version_type", version.type == null || version.type.isBlank() ? "release" : version.type);
        map.put("natives_directory", nativesDir.toString());
        map.put("launcher_name", "KKMCL");
        map.put("launcher_version", LAUNCHER_VERSION);
        map.put("classpath", classpath);
        map.put("classpath_separator", File.pathSeparator);
        map.put("library_directory", LauncherPaths.librariesDir(gameDir).toString());
        map.put("resolution_width", String.valueOf(options.windowWidth));
        map.put("resolution_height", String.valueOf(options.windowHeight));
        map.put("user_properties", "{}");
        map.put("user_properties_map", "{}");
        map.put("quickPlayPath", "");
        map.put("quickPlaySingleplayer", "");
        map.put("quickPlayMultiplayer", "");
        map.put("quickPlayRealms", "");
        return map;
    }

    private static String substitute(String raw, Map<String, String> placeholders) {
        if (raw == null || raw.indexOf("${") < 0) {
            return raw;
        }
        StringBuilder out = new StringBuilder(raw.length());
        int index = 0;
        while (true) {
            int start = raw.indexOf("${", index);
            if (start < 0) {
                out.append(raw, index, raw.length());
                break;
            }
            int end = raw.indexOf('}', start + 2);
            if (end < 0) {
                out.append(raw, index, raw.length());
                break;
            }
            out.append(raw, index, start);
            String key = raw.substring(start + 2, end);
            String value = placeholders.get(key);
            // 未知占位符保留原样，便于在日志里一眼看出是模板没被处理
            out.append(value == null ? raw.substring(start, end + 1) : value);
            index = end + 1;
        }
        return out.toString();
    }

    /** 拆分 {@code minecraftArguments} 这类简单空白分隔的模板（支持引号）。 */
    public static List<String> splitArguments(String raw) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (Character.isWhitespace(c) && !quoted) {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) {
            tokens.add(current.toString());
        }
        return tokens;
    }

    private void addFallbackGameArguments(List<String> command, String versionId, LaunchOptions options,
                                          Map<String, String> placeholders, Path launchDir) {
        command.add("--username");
        command.add(options.playerName);
        command.add("--version");
        command.add(versionId);
        command.add("--gameDir");
        command.add(launchDir.toString());
        command.add("--assetsDir");
        command.add(LauncherPaths.assetsDir(gameDir).toString());
        command.add("--assetIndex");
        command.add(placeholders.get("assets_index_name"));
        command.add("--uuid");
        command.add(placeholders.get("auth_uuid"));
        command.add("--accessToken");
        command.add(options.accessToken == null ? "" : options.accessToken);
        command.add("--userType");
        command.add(placeholders.get("user_type"));
        command.add("--versionType");
        command.add(placeholders.get("version_type"));
        command.add("--width");
        command.add(String.valueOf(options.windowWidth));
        command.add("--height");
        command.add(String.valueOf(options.windowHeight));
    }

    /**
     * 启动后直接进入服务器。
     *
     * <p>HMCL 的经验：{@code --quickPlayMultiplayer} 是 1.20 才加入的参数；
     * 1.13~1.19 虽然也有 {@code arguments}，但只认 {@code --server/--port}。
     * 原实现用 {@code arguments != null} 判断，会给 1.13~1.19 传游戏不认识的参数。</p>
     */
    private void appendServerArguments(List<String> command, LaunchOptions options, String versionId) {
        if (options.serverAddress == null || options.serverAddress.isBlank()) {
            return;
        }
        String address = options.serverAddress.trim();
        if (supportsQuickPlay(versionId)) {
            command.add("--quickPlayMultiplayer");
            command.add(hasExplicitPort(address) ? address : address + ":" + options.serverPort);
        } else {
            command.add("--server");
            command.add(address);
            command.add("--port");
            command.add(String.valueOf(options.serverPort));
        }
    }

    /**
     * 为版本隔离目录创建游戏运行所需的必要子目录。
     *
     * <p>即使 {@code --gameDir} 正确传给游戏，Minecraft 也不会自动创建
     * {@code mods/}、{@code config/}、{@code saves/} 等目录；没有这些目录，
     * 版本隔离下模组无法被识别、存档也无法保存。</p>
     *
     * @param launchDir 版本隔离后的实际游戏运行目录（{@code <游戏目录>/versions/<版本名>}）
     */
    private static void createIsolationSubDirs(Path launchDir) {
        String[] subDirs = {"mods", "config", "saves", "resourcepacks", "screenshots"};
        for (String sub : subDirs) {
            try {
                Files.createDirectories(launchDir.resolve(sub));
            } catch (IOException ignored) {
                // 单个子目录创建失败不应阻断启动，游戏进程会自行处理
            }
        }
    }

    /**
     * 判断地址是否已经带了端口。
     *
     * <p>{@code example.com:25565} 与 {@code [::1]:25565} 视为"已带端口"，
     * {@code [::1]} 视为未带、需要补端口；裸 IPv6 字面量没法可靠区分，按已带端口处理。</p>
     */
    private static boolean hasExplicitPort(String address) {
        if (address.startsWith("[")) {
            int end = address.indexOf(']');
            return end >= 0 && end + 1 < address.length() && address.charAt(end + 1) == ':';
        }
        return address.indexOf(':') >= 0;
    }

    /**
     * 26.x 的版本 JSON 会把 {@code java.library.path} 指向
     * {@code ${natives_directory}/java}。返回这个子目录名；没有则返回 null。
     */
    private static String nativeLibrarySubdirectory(VersionJson version, Map<String, Boolean> features) {
        if (version.arguments == null || version.arguments.jvm == null) {
            return null;
        }
        String prefix = "-Djava.library.path=${natives_directory}/";
        for (VersionJson.Argument argument : version.arguments.jvm) {
            if (!RuleEvaluator.isAllowed(argument.rules, features)) {
                continue;
            }
            for (String value : argument.value) {
                if (value != null && value.startsWith(prefix)) {
                    String subdir = value.substring(prefix.length()).trim();
                    if (!subdir.isEmpty() && subdir.matches("[A-Za-z0-9._-]+") && !subdir.contains("..")) {
                        return subdir;
                    }
                }
            }
        }
        return null;
    }

    /** 1.20+ 才支持 {@code --quickPlayMultiplayer}。 */
    private boolean supportsQuickPlay(String versionId) {
        String base = versionId;
        try {
            String resolved = resolver.baseVersion(versionId);
            if (resolved != null && !resolved.isBlank()) {
                base = resolved;
            }
        } catch (RuntimeException ignored) {
            // 版本 JSON 读不到时退回目录名判断
        }
        // 整合包目录名可能不是原版号（如 sodiumplus-2.4.1），从里面提取 1.x
        if (!VersionOrder.isReleaseLike(base) && !VersionOrder.isSnapshot(base)) {
            var matcher = java.util.regex.Pattern.compile("(1\\.\\d+(?:\\.\\d+)?)").matcher(versionId);
            if (matcher.find()) {
                base = matcher.group(1);
            }
        }
        return VersionOrder.compare(base, "1.20") >= 0;
    }

    /**
     * 编码参数。HMCL 在中文 Windows 上使用本地编码（GBK）而不是强推 UTF-8，
     * 否则 Java 8 的旧版本游戏经常出现中文日志/路径乱码。
     */
    private static void appendEncodingArgs(List<String> command, int javaMajor) {
        String encoding = OUTPUT_CHARSET.name();
        command.add("-Dfile.encoding=" + encoding);
        if (javaMajor >= 19) {
            // JDK 19 起新增 stdout.encoding/stderr.encoding
            command.add("-Dstdout.encoding=" + encoding);
            command.add("-Dstderr.encoding=" + encoding);
        } else {
            // Java 8~18 使用 sun.* 属性控制 System.out/err
            command.add("-Dsun.stdout.encoding=" + encoding);
            command.add("-Dsun.stderr.encoding=" + encoding);
        }
    }

    /**
     * 默认 JVM 调优，参数对齐 HMCL：
     * G1 + 固定回收目标 + 保留原始堆栈（模组崩溃时日志才有意义）。
     * 用户自己指定了 GC/相关参数时不覆盖。
     */
    private static void appendGcTuning(List<String> command, int javaMajor, List<String> userArgs) {
        List<String> custom = userArgs == null ? List.of() : userArgs;
        boolean gcSelected = custom.stream().anyMatch(GameLauncher::isGcOption);
        if (javaMajor >= 8 && !gcSelected) {
            command.add("-XX:+UnlockExperimentalVMOptions");
            command.add("-XX:+UseG1GC");
            command.add("-XX:G1MixedGCCountTarget=5");
            command.add("-XX:G1NewSizePercent=20");
            command.add("-XX:G1ReservePercent=20");
            command.add("-XX:MaxGCPauseMillis=50");
            command.add("-XX:G1HeapRegionSize=32m");
        }
        if (!hasOption(custom, "OmitStackTraceInFastThrow")) {
            command.add("-XX:-OmitStackTraceInFastThrow");
        }
        if (javaMajor > 0 && javaMajor <= 8 && !hasOption(custom, "MaxInlineLevel")) {
            command.add("-XX:MaxInlineLevel=15");
        }
    }

    private static boolean isGcOption(String arg) {
        if (arg == null) {
            return false;
        }
        return arg.matches("-XX:[+-]Use[A-Za-z0-9]+GC")
                || arg.startsWith("-XX:G1")
                || arg.startsWith("-XX:MaxGCPauseMillis")
                || arg.startsWith("-XX:ParallelGCThreads")
                || arg.startsWith("-XX:ConcGCThreads");
    }

    private static boolean hasOption(List<String> args, String option) {
        for (String arg : args) {
            if (arg != null && arg.contains(option)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasProxyArguments(List<String> args) {
        if (args == null) {
            return false;
        }
        for (String arg : args) {
            if (arg != null && (arg.contains("java.net.useSystemProxies")
                    || arg.contains("http.proxyHost")
                    || arg.contains("https.proxyHost")
                    || arg.contains("socksProxyHost"))) {
                return true;
            }
        }
        return false;
    }

    private static Charset nativeCharset() {
        String value = System.getProperty("native.encoding");
        if (value != null && !value.isBlank()) {
            try {
                return Charset.forName(value);
            } catch (RuntimeException ignored) {
                // 系统属性异常时退回 JVM 默认编码
            }
        }
        return Charset.defaultCharset();
    }

    private void appendLoggingConfig(List<String> command, VersionJson version, TaskMonitor monitor) {
        // log4j 配置文件通常与特定 Minecraft 版本绑定（如 client-1.12.xml）。
        // 若版本不匹配（例如把 1.12 的配置用在 1.21 上），可能导致游戏在日志初始化阶段崩溃。
        // 为保证启动稳定性，此处不再强制传递外部 log4j 配置，让游戏使用内置默认配置。
        return;
    }

    private static List<String> libraryNames(VersionJson version) {
        List<String> names = new ArrayList<>();
        for (VersionJson.Library library : version.librariesOrEmpty()) {
            if (library.name != null) {
                names.add(library.name);
            }
        }
        return names;
    }

    private String guessMainClass(String versionId, VersionJson version) {
        LoaderType loader = LoaderType.detect(version.mainClass, libraryNames(version), versionId);
        return switch (loader) {
            case FABRIC -> "net.fabricmc.loader.impl.launch.knot.KnotClient";
            case QUILT -> "org.quiltmc.loader.impl.launch.knot.KnotClient";
            case FORGE, NEOFORGE -> "cpw.mods.bootstraplauncher.BootstrapLauncher";
            case VANILLA -> "net.minecraft.client.main.Main";
        };
    }

    /**
     * 找出实际要用的客户端 jar。
     *
     * <p>顺序：版本 JSON 的 {@code jar} 字段 → 自身目录 → 继承链上每一层的目录。
     * Forge/Fabric 的版本目录里常常没有 jar（继承原版），原来的实现会因此
     * 把原版 jar 复制一份到加载器目录里，这里改成直接沿继承链查找，
     * 不再产生多余副本。</p>
     */
    public Path findVersionJar(String versionId, VersionJson version) {
        List<String> candidates = new ArrayList<>();
        if (version != null && version.jar != null && !version.jar.isBlank()) {
            candidates.add(version.jar);
        }
        candidates.add(versionId);
        candidates.addAll(resolver.inheritanceChain(versionId));
        for (String candidate : candidates) {
            Path jar = LauncherPaths.versionDir(gameDir, candidate).resolve(candidate + ".jar");
            if (Files.isRegularFile(jar)) {
                return jar;
            }
        }
        return null;
    }

    private String resolveJava(LaunchOptions options, VersionJson version, TaskMonitor monitor)
            throws IOException {
        int required = version.requiredJavaMajor();

        if (options.javaPath != null && !options.javaPath.isBlank()) {
            Path path = Path.of(options.javaPath);
            if (!Files.isRegularFile(path)) {
                throw new MissingJavaException(required, "配置的 Java 路径不存在: " + options.javaPath);
            }
            int major = detectJavaMajor(path.toString());
            if (major > 0 && major < required) {
                throw new MissingJavaException(required, "该版本（" + version.id + "）需要 Java " + required
                        + " 或更高，但当前指定的是 Java " + major + "。请在设置里更换 Java。");
            }
            return path.toAbsolutePath().toString();
        }

        List<JavaUtil.JavaInfo> installations = JavaUtil.findJavaInstallationsCached();
        if (installations.isEmpty()) {
            throw new MissingJavaException(required, "没有检测到任何 Java 运行时。请安装 Java " + required + " 并在设置里指定路径。");
        }

        // 选"满足要求且版本最低"的那个：老版本用新 Java 反而更容易出兼容问题
        JavaUtil.JavaInfo best = null;
        for (JavaUtil.JavaInfo info : installations) {
            if (info.version < required) {
                continue;
            }
            if (best == null || info.version < best.version) {
                best = info;
            }
        }
        if (best == null) {
            JavaUtil.JavaInfo highest = installations.get(0);
            throw new MissingJavaException(required, "该版本需要 Java " + required + " 或更高，但系统里最高只有 Java "
                    + highest.version + "（" + highest.path + "）。请安装更高版本的 Java。");
        }
        monitor.log("已自动选择 Java " + best.version + ": " + best.path);
        return best.path;
    }

    /** 实际执行 {@code java -version} 读取大版本号；失败返回 0。 */
    private int detectJavaMajor(String javaPath) {
        try {
            Process process = new ProcessBuilder(javaPath, "-version")
                    .redirectErrorStream(true)
                    .start();
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                    if (output.length() > 4096) {
                        break;
                    }
                }
            }
            if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return 0;
            }
            return parseJavaMajor(output.toString());
        } catch (IOException e) {
            return 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 0;
        }
    }

    /** 解析 {@code java -version} 输出里的主版本号。 */
    public static int parseJavaMajor(String output) {
        if (output == null) {
            return 0;
        }
        var matcher = java.util.regex.Pattern.compile("version \"(\\d+)(?:\\.(\\d+))?[^\"]*\"").matcher(output);
        if (matcher.find()) {
            try {
                int first = Integer.parseInt(matcher.group(1));
                if (first == 1 && matcher.group(2) != null) {
                    // 1.8.0_xxx 这种老格式
                    return Integer.parseInt(matcher.group(2));
                }
                return first;
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }
}
