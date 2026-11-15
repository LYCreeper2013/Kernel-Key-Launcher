package cn.lycreeper.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

/**
 * 启动器使用的所有目录/文件位置。
 *
 * <p>以前这些路径散落在各个类里（有的相对于进程工作目录，例如
 * {@code microsoft_account.json}，导致"在哪里运行就把凭据写到哪"）。
 * 现在统一在这里解析，遵循各平台的应用数据目录规范：</p>
 *
 * <ul>
 *   <li>Windows: {@code %APPDATA%\KKMCL}</li>
 *   <li>macOS: {@code ~/Library/Application Support/KKMCL}</li>
 *   <li>其它: {@code $XDG_DATA_HOME/KKMCL} 或 {@code ~/.local/share/KKMCL}</li>
 * </ul>
 *
 * <p>可用系统属性 {@code -Dkkmcl.home=...} 或环境变量 {@code KKMCL_HOME} 覆盖。</p>
 */
public final class LauncherPaths {

    private static final String APP_NAME = "KKMCL";

    private static volatile Path dataDir;

    private LauncherPaths() {
    }

    /** 启动器数据目录（配置、账号、日志、默认的游戏目录都放在这里）。 */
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

    /** 配置文件。 */
    public static Path configFile() {
        return dataDir().resolve("config.json");
    }

    /** 已保存的账号（含刷新令牌，首次写入时会尝试收紧文件权限）。 */
    public static Path accountsFile() {
        return dataDir().resolve("accounts.json");
    }

    /** 日志目录。 */
    public static Path logsDir() {
        return dataDir().resolve("logs");
    }

    /** 缓存目录（头像、元数据等）。 */
    public static Path cacheDir() {
        return dataDir().resolve("cache");
    }

    /** 启动器自动下载/托管的 Java 运行时目录。 */
    public static Path javaDir() {
        return dataDir().resolve("java");
    }

    /** 默认游戏目录。 */
    public static Path defaultGameDir() {
        return dataDir().resolve("minecraft");
    }

    /**
     * 旧版本启动器使用的游戏目录（进程工作目录下的 {@code .minecraft}）。
     *
     * <p>仅用于首次启动时做一次平滑迁移，避免老用户"版本列表突然空了"。</p>
     */
    public static Path legacyGameDir() {
        return Paths.get(System.getProperty("user.dir", "."), ".minecraft").toAbsolutePath().normalize();
    }

    /** 判断某个目录是否像一个真正的游戏目录（含有 versions/ 或 assets/）。 */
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

    /**
     * 版本隔离时每个版本独立的游戏目录。
     *
     * <p>放在 {@code versions/<版本名>} 下，与版本 JSON、jar、natives 同级；
     * 游戏读取的存档、mods、config 等都在这里，而 libraries/assets 仍共用根目录。</p>
     */
    public static Path isolatedGameDir(Path gameDir, String versionId) {
        return versionDir(gameDir, versionId);
    }

    /** 原生库（.dll/.so/.dylib）释放目录。 */
    public static Path nativesDir(Path gameDir, String versionId) {
        return versionDir(gameDir, versionId).resolve(versionId + "-natives");
    }

    /** 创建目录，失败时抛出带路径信息的未检查异常。 */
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
