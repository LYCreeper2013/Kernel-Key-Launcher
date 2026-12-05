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

/** 组装并启动 Minecraft 进程。 */
public final class GameLauncher {

    /** 启动器版本号，写进 -Dminecraft.launcher.version */
    public static final String LAUNCHER_VERSION = "1.3.0";

    /** 游戏进程的输出编码，跟随系统本地编码，中文 Windows 是 GBK */
    private static final Charset OUTPUT_CHARSET = nativeCharset();

    /** 进程回调，都在工作线程里调用 */
    public interface ProcessListener {

        void onGameStarted(Process process);

        void onGameOutput(String line);

        void onGameExited(int exitCode);
    }

    /** 什么都不做的监听器 */
    public static final ProcessListener NOOP_LISTENER = new ProcessListener() {
        @Override
        public void onGameStarted(Process process) {
            System.out.println("Game Started ID:"+process.pid());
            System.out.println(process);
        }

        @Override
        public void onGameOutput(String line) {

        }

        @Override
        public void onGameExited(int exitCode) {
        }
    };

    /** 准备完成的启动方案 */
    public record LaunchPlan(String versionId, String mainClass, String javaPath, Path gameDir,
                             Path nativesDir, List<Path> classpath, List<String> command,
                             String accessToken) {

        /** 能直接贴进日志的命令，令牌已脱敏 */
        public String displayCommand() {
            return joinForDisplay(command, accessToken);
        }

        /** 导出成脚本，Windows 是 .bat，其它是 .sh */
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

    /** 只准备，补齐文件、释放原生库、拼命令，不启进程 */
    public LaunchPlan prepare(String versionId, LaunchOptions options, TaskMonitor monitor) throws IOException {
        Path versionJsonPath = resolver.jsonPath(versionId);
        if (!Files.isRegularFile(versionJsonPath)) {
            throw new IOException("版本配置不存在: " + versionJsonPath + "（请先到「下载」页安装该版本）");
        }

        // 版本隔离只改运行目录，JSON 和 libraries 仍读根目录
        Path launchDir = options.gameDirectory == null
                ? gameDir
                : options.gameDirectory.toAbsolutePath().normalize();
        try {
            Files.createDirectories(launchDir);
            // 游戏不会自己建 mods/config/saves 这些目录
            createIsolationSubDirs(launchDir);
        } catch (IOException e) {
            throw new IOException("无法创建游戏目录: " + launchDir, e);
        }

        monitor.status("正在解析版本 " + versionId + " ...");
        VersionJson version = resolver.resolve(versionId);
        monitor.progress(0.05);

        // 先确认 Java 可用，免得依赖下完才发现起不来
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
        // 依赖库在前，客户端 jar 最后，加载器的库才盖得住同名类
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
        // 有些模组和崩溃报告要读这个属性
        if (versionJar != null) {
            command.add("-Dminecraft.client.jar=" + versionJar.toAbsolutePath());
        }
        // log4j 远程加载漏洞的处理
        command.add("-Dlog4j2.formatMsgNoLookups=true");
        command.add("-Djava.rmi.server.useCodebaseOnly=true");
        command.add("-Dcom.sun.jndi.rmi.object.trustURLCodebase=false");
        command.add("-Dcom.sun.jndi.cosnaming.object.trustURLCodebase=false");
        // Forge 系都加，改过的 jar 不然会被 FML 拒
        command.add("-Dfml.ignoreInvalidMinecraftCertificates=true");
        command.add("-Dfml.ignorePatchDiscrepancies=true");
        // 跟随系统代理，用户自己写了就不加
        if (!hasProxyArguments(options.extraJvmArgs)) {
            command.add("-Djava.net.useSystemProxies=true");
        }
        appendGcTuning(command, javaMajor, options.extraJvmArgs);
        // Java 16 还认这个选项，17+ 已经删了
        if (javaMajor == 16) {
            command.add("--illegal-access=permit");
        }
        // JDK 24/25 默认不让 Unsafe 读内存，老模组会崩
        if (javaMajor >= 24 && javaMajor <= 25) {
            command.add("--sun-misc-unsafe-memory-access=allow");
        }

        List<String> userJvmArgs = options.extraJvmArgs == null ? List.of() : options.extraJvmArgs;
        for (String arg : userJvmArgs) {
            // Java 9+ 没有 -Xincgc 了，留着启动直接失败
            if (javaMajor >= 9 && "-Xincgc".equals(arg)) {
                monitor.log("已忽略 Java " + javaMajor + " 不支持的参数: " + arg);
                continue;
            }
            command.add(arg);
        }

        // log4j 配置按 logging.client.argument 生成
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
                    command.add(substituteJvmArg(value, placeholders, versionJar));
                }
            }
            // JSON 里没给 natives/classpath 就自己补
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
            // 两种参数都没有，自己凑一份
            addFallbackGameArguments(command, versionId, options, placeholders, launchDir);
        }

        if (options.extraGameArgs != null && !options.extraGameArgs.isEmpty()) {
            command.addAll(options.extraGameArgs);
        }

        // 命令里没有 --gameDir 就补上，重复会让 joptsimple 报错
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

    /** 准备并启动游戏进程 */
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

    /**
     * 替换 JVM 参数里的占位符，并修正 Forge 的 ignoreList。
     *
     * <p>Forge 的版本 JSON 里写的是
     * {@code -DignoreList=...,forge-,${version_name}.jar}，本意是让 ModLauncher
     * 跳过「整合包自己的 jar」。但 {@code ${version_name}} 是整合包版本名，
     * 客户端本体却继承自父版本，实际 jar 是 {@code <父版本>.jar}。
     * 于是列表里那一项指向不存在的文件，真实的客户端 jar 反而没被忽略，
     * ModLauncher 把它当成普通模块去解析，就会撞上
     * {@code Modules minecraft and _1._20._1 export package ...} 之类的
     * ResolutionException（模组自带的 LuaJ 与它抢同一个包）。</p>
     *
     * <p>这里把该项换成实际使用的 jar 文件名。父版本等于自身时
     * 原值本来就正确，无需改动。</p>
     */
    private String substituteJvmArg(String value, Map<String, String> placeholders,
                                    Path versionJar) {
        String result = substitute(value, placeholders);
        if (!result.startsWith("-DignoreList=") || versionJar == null) {
            return result;
        }
        String actual = versionJar.getFileName().toString();
        String prefix = "-DignoreList=";
        String list = result.substring(prefix.length());

        // 逐项检查：把「形如 <版本名>.jar 但文件不存在」的项换成实际 jar 名
        String[] items = list.split(",");
        boolean changed = false;
        for (int i = 0; i < items.length; i++) {
            String item = items[i];
            if (item.isBlank() || !item.endsWith(".jar")) {
                continue;
            }
            if (item.equals(actual)) {
                // 已经是实际 jar 名，无需处理
                continue;
            }
            // 该 jar 在 versions 目录里不存在，说明是「整合包名.jar」这类占位
            if (!versionJarNameExists(item)) {
                items[i] = actual;
                changed = true;
            }
        }
        if (!changed) {
            return result;
        }
        return prefix + String.join(",", items);
    }

    /** versions 目录下是否存在名为 fileName 的 jar */
    private boolean versionJarNameExists(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return false;
        }
        String id = fileName.substring(0, fileName.length() - ".jar".length());
        Path candidate = LauncherPaths.versionDir(gameDir, id).resolve(fileName);
        return Files.isRegularFile(candidate);
    }

    private Map<String, String> placeholders(String versionId, LaunchOptions options, VersionJson version,
                                             Path nativesDir, String classpath, Path launchDir) {        String uuid = options.uuid == null ? "" : options.uuid.replace("-", "").toLowerCase(Locale.ROOT);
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
            // 未知占位符留着，日志里能看出来
            out.append(value == null ? raw.substring(start, end + 1) : value);
            index = end + 1;
        }
        return out.toString();
    }

    /** 拆 minecraftArguments 这种空格分隔的模板，支持引号 */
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

    /** 1.20+ 用 --quickPlayMultiplayer，老版本用 --server */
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
     * 版本隔离目录补齐 mods/config/saves 等子目录
     *
     * @param launchDir 隔离后的实际游戏目录
     */
    private static void createIsolationSubDirs(Path launchDir) {
        String[] subDirs = {"mods", "config", "saves", "resourcepacks", "screenshots"};
        for (String sub : subDirs) {
            try {
                Files.createDirectories(launchDir.resolve(sub));
            } catch (IOException ignored) {
                // 建不出来就跳过，游戏自己会建
            }
        }
    }

    /** 地址里有没有带端口 */
    private static boolean hasExplicitPort(String address) {
        if (address.startsWith("[")) {
            int end = address.indexOf(']');
            return end >= 0 && end + 1 < address.length() && address.charAt(end + 1) == ':';
        }
        return address.indexOf(':') >= 0;
    }

    /** 26.x 把 java.library.path 指向 natives 下的子目录，取这个子目录名 */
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

    /** 1.20+ 才认 --quickPlayMultiplayer */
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
        // 整合包目录名不是版本号，从里面抠 1.x
        if (!VersionOrder.isReleaseLike(base) && !VersionOrder.isSnapshot(base)) {
            var matcher = java.util.regex.Pattern.compile("(1\\.\\d+(?:\\.\\d+)?)").matcher(versionId);
            if (matcher.find()) {
                base = matcher.group(1);
            }
        }
        return VersionOrder.compare(base, "1.20") >= 0;
    }

    /** 编码参数，中文 Windows 用 GBK，别硬推 UTF-8 */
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

    /** 默认 GC 调优，用户自己指定了就不覆盖 */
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
        // log4j 配置跟版本绑得太紧，传错了游戏会崩，改用内置默认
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
            case OPTIFINE -> "net.minecraft.launchwrapper.Launch";
            case VANILLA -> "net.minecraft.client.main.Main";
        };
    }

    /** 找实际要用的客户端 jar：json 的 jar 字段、自身目录、继承链 */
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

        // log4j 配置跟版本绑定，传错了会在日志初始化阶段崩，所以不传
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

    /** 跑 java -version 拿大版本号，失败返回 0 */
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

    /** 从 java -version 输出里抠主版本号 */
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
