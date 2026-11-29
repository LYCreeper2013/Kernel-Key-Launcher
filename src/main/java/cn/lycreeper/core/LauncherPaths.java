package cn.lycreeper.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

/**
 * 启动器用到的所有目录和文件位置，可用 -Dkkmcl.home 覆盖。
 */
public final class LauncherPaths {

    private static final String APP_NAME = "KKMCL";

    private static volatile Path dataDir;

    private LauncherPaths() {
    }

    /** 数据目录，配置、账号、日志、游戏目录都在这 */
    public static Path dataDir() {
        Path cached = dataDir;
        if (cached != null) {
            return cached;
        }
        synchronized (LauncherPaths.class) {
            if (dataDir == null) {
                dataDir = resolveDataDir();
                createDirectories(dataDir);
            }
            return dataDir;
        }
    }

    /** 配置文件 */
    public static Path configFile() {
        return dataDir().resolve("config.json");
    }

    /**
     * 启动器本体所在目录，也就是 KKMCL.exe 那一层。
     *
     * <p>jpackage 打包后会设置 {@code jpackage.app-path}，直接取它的父目录；
     * 源码运行时退回 jar 所在目录，再不行就用工作目录。</p>
     */
    public static Path installDir() {
        String appPath = System.getProperty("jpackage.app-path");
        if (appPath != null && !appPath.isBlank()) {
            try {
                Path exe = Path.of(appPath).toAbsolutePath();
                if (exe.getParent() != null) {
                    return exe.getParent();
                }
            } catch (RuntimeException ignored) {
                // 落到下面的兜底
            }
        }
        try {
            Path self = Path.of(LauncherPaths.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            Path dir = Files.isDirectory(self) ? self : self.getParent();
            if (dir != null) {
                Path normalized = dir.toAbsolutePath().normalize();
                // Maven/IDEA 跑源码时是 <项目>/target/classes，退到项目根，
                // 免得 Kernel 被建在 target 里
                if (normalized.getFileName() != null
                        && "classes".equals(normalized.getFileName().toString())
                        && normalized.getParent() != null
                        && normalized.getParent().getFileName() != null
                        && "target".equals(normalized.getParent().getFileName().toString())
                        && normalized.getParent().getParent() != null) {
                    return normalized.getParent().getParent();
                }
                return normalized;
            }
        } catch (Exception ignored) {
            // 取不到就用工作目录
        }
        return Path.of(System.getProperty("user.dir")).toAbsolutePath();
    }

    /** 个性化素材目录：背景图、背景音乐、自定义主页都放这里 */
    public static Path kernelDir() {
        return installDir().resolve("Kernel");
    }

    /** 已保存的账号，首次写入会收紧权限 */
    public static Path accountsFile() {
        return dataDir().resolve("accounts.json");
    }

    /** 日志目录 */
    public static Path logsDir() {
        return dataDir().resolve("logs");
    }

    /** 缓存目录，头像和元数据 */
    public static Path cacheDir() {
        return dataDir().resolve("cache");
    }

    /** 启动器托管下载的 Java 目录 */
    public static Path javaDir() {
        return dataDir().resolve("java");
    }

    /** 默认游戏目录 */
    public static Path defaultGameDir() {
        return dataDir().resolve("minecraft");
    }

    /** 老版本用的游戏目录，只在首次启动做迁移 */
    public static Path legacyGameDir() {
        return Paths.get(System.getProperty("user.dir", "."), ".minecraft").toAbsolutePath().normalize();
    }

    /** 目录里有没有 versions/ 或 assets/ */
    public static boolean looksLikeGameDir(Path dir) {
        return dir != null
                && Files.isDirectory(dir)
                && (Files.isDirectory(dir.resolve("versions")) || Files.isDirectory(dir.resolve("assets")));
    }

    public static Path versionsDir(Path gameDir) {
        return gameDir.resolve("versions");
    }

    public static Path librariesDir(Path gameDir) {
        return gameDir.resolve("libraries");
    }

    public static Path assetsDir(Path gameDir) {
        return gameDir.resolve("assets");
    }

    public static Path versionDir(Path gameDir, String versionId) {
        return versionsDir(gameDir).resolve(versionId);
    }

    /** 版本隔离时每个版本独立的游戏目录 */
    public static Path isolatedGameDir(Path gameDir, String versionId) {
        return versionDir(gameDir, versionId);
    }

    /** 原生库 .dll/.so/.dylib 的释放目录 */
    public static Path nativesDir(Path gameDir, String versionId) {
        return versionDir(gameDir, versionId).resolve(versionId + "-natives");
    }

    /** 创建目录，失败抛带路径的异常 */
    public static Path createDirectories(Path dir) {
        try {
            Files.createDirectories(dir);
            return dir;
        } catch (IOException e) {
            throw new LauncherException("无法创建目录: " + dir, e);
        }
    }

    private static Path resolveDataDir() {
        String override = System.getProperty("kkmcl.home");
        if (isBlank(override)) {
            override = System.getenv("KKMCL_HOME");
        }
        if (!isBlank(override)) {
            return Paths.get(override.trim()).toAbsolutePath().normalize();
        }

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home", ".");

        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            if (!isBlank(appData)) {
                return Paths.get(appData, APP_NAME).toAbsolutePath().normalize();
            }
            return Paths.get(home, "." + APP_NAME.toLowerCase(Locale.ROOT)).toAbsolutePath().normalize();
        }
        if (os.contains("mac")) {
            return Paths.get(home, "Library", "Application Support", APP_NAME).toAbsolutePath().normalize();
        }
        String xdg = System.getenv("XDG_DATA_HOME");
        if (!isBlank(xdg)) {
            return Paths.get(xdg, APP_NAME).toAbsolutePath().normalize();
        }
        return Paths.get(home, ".local", "share", APP_NAME).toAbsolutePath().normalize();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
