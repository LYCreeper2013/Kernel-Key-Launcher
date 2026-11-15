package cn.lycreeper.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

import cn.lycreeper.util.LaunchProfile;

/**
 * 启动器的持久化配置。
 *
 * <p>以前"内存大小 / Java 路径 / 版本"这些设置要么写死在代码里，要么根本没有保存，
 * 关掉启动器就丢。现在统一存成 JSON（见 {@link LauncherPaths#configFile()}），
 * 并对所有数值做范围钳制，避免用户手改配置后把游戏启动参数搞坏。</p>
 */
public final class LauncherConfig {

    /** 下载源。BMCLAPI 是国内镜像，用于加速。 */
    public enum Mirror {
        OFFICIAL("官方源"),
        BMCLAPI("BMCLAPI 镜像（中国大陆加速）");

        private final String label;

        Mirror(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static volatile LauncherConfig instance;

    // ---- 路径 ----
    private String gameDir = "";
    private String javaPath = "";

    // ---- 内存与窗口 ----
    private int minMemoryMb = 1024;
    private int maxMemoryMb = 4096;
    private int windowWidth = 854;
    private int windowHeight = 480;

    // ---- 高级参数 ----
    private String extraJvmArgs = "";
    private String extraGameArgs = "";

    // ---- 行为 ----
    private boolean closeAfterLaunch = false;
    private boolean showGameLog = true;
    private boolean verifyDownloads = true;

    /**
     * 版本隔离：开启后每个版本使用 {@code versions/<版本名>} 作为游戏目录，
     * 存档、mods、config、截图等互不干扰；versions/libraries/assets 仍共用根目录。
     */
    private boolean versionIsolation = false;

    // ---- 快速联机 ----
    /** 启动游戏后是否自动加入指定服务器。 */
    private boolean quickPlayEnabled = false;
    /** 服务器地址（不含端口）。 */
    private String quickPlayServer = "";
    private int quickPlayPort = 25565;

    // ---- 界面 ----
    /** 主题：LIGHT / DARK（core 层不依赖 ui 包，所以这里存字符串）。 */
    private String theme = "LIGHT";
    /**
     * 主题强调色，形如 {@code #374151}。
     *
     * <p>界面里的主色、悬停色、浅底色都由它派生（见 {@code UiKit.applyAccent}）。
     * 留空表示使用默认石墨灰。</p>
     */
    private String accentColor = "";
    private int launcherWidth = 1200;
    private int launcherHeight = 800;
    /** 日志区等宽字号（10 - 18）。 */
    private int logFontSize = 12;
    /**
     * 界面缩放（0.8 - 1.4）。
     *
     * <p>静态字号与控件高度都在 {@code UiKit} 类加载时按它换算，所以改完需要
     * 重启启动器才能看到效果。</p>
     */
    private double uiScale = 1.0;
    /** 页面切换的淡入淡出动画。 */
    private boolean pageTransition = true;
    /** 是否在下载列表中加载远程封面图标。 */
    private boolean showRemoteIcons = true;

    // ---- 下载 ----
    private Mirror downloadMirror = Mirror.OFFICIAL;
    private int downloadThreads = Math.max(4, Math.min(16, Runtime.getRuntime().availableProcessors() * 2));

    // ---- 上次状态 ----
    private String lastVersion = "";
    private String lastAccountUuid = "";
    /** 离线登录时使用的玩家名（上次输入值）。 */
    private String offlineUsername = "";

    // ---- 启动配置文件 ----
    /** 当前活跃配置的 ID；空字符串表示使用全局默认设置。 */
    private String activeProfileId = "";

    // 各平台 Java 启动参数里的内存下限，避免配成 -Xmx256M 导致游戏起不来
    private static final int MIN_MEMORY_FLOOR = 512;
    private static final int MAX_MEMORY_CEILING = 65536;

    private LauncherConfig() {
    }

    /** 单例（首次调用会读盘）。 */
    public static LauncherConfig get() {
        LauncherConfig local = instance;
        if (local != null) {
            return local;
        }
        synchronized (LauncherConfig.class) {
            if (instance == null) {
                instance = load();
            }
            return instance;
        }
    }

    /** 丢弃缓存，强制下次重新读盘（主要用于测试）。 */
    public static void invalidate() {
        synchronized (LauncherConfig.class) {
            instance = null;
        }
    }

    private static LauncherConfig load() {
        Path file = LauncherPaths.configFile();
        LauncherConfig cfg = null;
        if (Files.isRegularFile(file)) {
            try {
                String json = Files.readString(file, StandardCharsets.UTF_8);
                cfg = GSON.fromJson(json, LauncherConfig.class);
            } catch (IOException | RuntimeException e) {
                // 配置损坏不应该让启动器打不开：备份坏文件后回退到默认值
                backupCorrupted(file);
                cfg = null;
            }
        }
        if (cfg == null) {
            cfg = new LauncherConfig();
        }
        cfg.normalize();
        boolean migrated = cfg.migrateLegacyGameDir();
        if (migrated) {
            cfg.save();
        }
        return cfg;
    }

    private static void backupCorrupted(Path file) {
        try {
            Path backup = file.resolveSibling("config.json.broken");
            Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // 备份失败不影响启动
        }
    }

    /**
     * 老版本把 {@code .minecraft} 放在工作目录下。首次运行时如果发现它是个有效的
     * 游戏目录，就沿用，避免用户已有的版本/存档"消失"。
     */
    private boolean migrateLegacyGameDir() {
        if (!isBlank(gameDir)) {
            return false;
        }
        Path legacy = LauncherPaths.legacyGameDir();
        if (LauncherPaths.looksLikeGameDir(legacy)) {
            gameDir = legacy.toString();
            return true;
        }
        gameDir = LauncherPaths.defaultGameDir().toString();
        return true;
    }

    /** 把数值收敛到合法范围。 */
    public void normalize() {
        if (downloadMirror == null) {
            downloadMirror = Mirror.OFFICIAL;
        }
        minMemoryMb = clamp(minMemoryMb, MIN_MEMORY_FLOOR, MAX_MEMORY_CEILING);
        maxMemoryMb = clamp(maxMemoryMb, MIN_MEMORY_FLOOR, MAX_MEMORY_CEILING);
        if (maxMemoryMb < minMemoryMb) {
            maxMemoryMb = minMemoryMb;
        }
        windowWidth = clamp(windowWidth, 320, 7680);
        windowHeight = clamp(windowHeight, 240, 4320);
        downloadThreads = clamp(downloadThreads, 1, 32);
        launcherWidth = clamp(launcherWidth, 900, 7680);
        launcherHeight = clamp(launcherHeight, 600, 4320);
        if (theme == null || theme.isBlank()) {
            theme = "LIGHT";
        }
        if (offlineUsername == null) {
            offlineUsername = "";
        }
        if (quickPlayServer == null) {
            quickPlayServer = "";
        } else {
            quickPlayServer = quickPlayServer.trim();
        }
        quickPlayPort = clamp(quickPlayPort, 1, 65535);
        logFontSize = clamp(logFontSize, 10, 18);
        if (uiScale < 0.8 || uiScale > 1.4 || Double.isNaN(uiScale)) {
            uiScale = 1.0;
        }
    }

    // ================= 访问器 =================

    public String getGameDir() {
        return gameDir;
    }

    public void setGameDir(String gameDir) {
        this.gameDir = gameDir == null ? "" : gameDir.trim();
    }

    /** 解析成绝对路径的游戏目录。 */
    public Path resolveGameDir() {
        if (isBlank(gameDir)) {
            return LauncherPaths.defaultGameDir();
        }
        try {
            return Path.of(gameDir.trim()).toAbsolutePath().normalize();
        } catch (RuntimeException e) {
            return LauncherPaths.defaultGameDir();
        }
    }

    /**
     * 解析某个版本实际使用的游戏目录（存档、mods、config 等所在位置）。
     *
     * <p>版本隔离开启时返回 {@code <游戏目录>/versions/<版本名>}，否则返回
     * 公共的游戏根目录。版本 JSON、libraries、assets 始终从根目录读取。</p>
     */
    public Path resolveLaunchGameDir(String versionId) {
        Path root = resolveGameDir();
        if (versionIsolation && !isBlank(versionId)) {
            return LauncherPaths.isolatedGameDir(root, versionId.trim());
        }
        return root;
    }

    public String getJavaPath() {
        return javaPath;
    }

    public void setJavaPath(String javaPath) {
        this.javaPath = javaPath == null ? "" : javaPath.trim();
    }

    public int getMinMemoryMb() {
        return minMemoryMb;
    }

    public void setMinMemoryMb(int minMemoryMb) {
        this.minMemoryMb = clamp(minMemoryMb, MIN_MEMORY_FLOOR, MAX_MEMORY_CEILING);
        if (maxMemoryMb < this.minMemoryMb) {
            maxMemoryMb = this.minMemoryMb;
        }
    }

    public int getMaxMemoryMb() {
        return maxMemoryMb;
    }

    public void setMaxMemoryMb(int maxMemoryMb) {
        this.maxMemoryMb = clamp(maxMemoryMb, MIN_MEMORY_FLOOR, MAX_MEMORY_CEILING);
        if (minMemoryMb > this.maxMemoryMb) {
            minMemoryMb = this.maxMemoryMb;
        }
    }

    public int getWindowWidth() {
        return windowWidth;
    }

    public void setWindowWidth(int windowWidth) {
        this.windowWidth = clamp(windowWidth, 320, 7680);
    }

    public int getWindowHeight() {
        return windowHeight;
    }

    public void setWindowHeight(int windowHeight) {
        this.windowHeight = clamp(windowHeight, 240, 4320);
    }

    public String getExtraJvmArgs() {
        return extraJvmArgs;
    }

    public void setExtraJvmArgs(String extraJvmArgs) {
        this.extraJvmArgs = extraJvmArgs == null ? "" : extraJvmArgs.trim();
    }

    public String getExtraGameArgs() {
        return extraGameArgs;
    }

    public void setExtraGameArgs(String extraGameArgs) {
        this.extraGameArgs = extraGameArgs == null ? "" : extraGameArgs.trim();
    }

    public boolean isCloseAfterLaunch() {
        return closeAfterLaunch;
    }

    public void setCloseAfterLaunch(boolean closeAfterLaunch) {
        this.closeAfterLaunch = closeAfterLaunch;
    }

    public boolean isShowGameLog() {
        return showGameLog;
    }

    public void setShowGameLog(boolean showGameLog) {
        this.showGameLog = showGameLog;
    }

    public boolean isVerifyDownloads() {
        return verifyDownloads;
    }

    public void setVerifyDownloads(boolean verifyDownloads) {
        this.verifyDownloads = verifyDownloads;
    }

    public boolean isVersionIsolation() {
        return versionIsolation;
    }

    public void setVersionIsolation(boolean versionIsolation) {
        this.versionIsolation = versionIsolation;
    }

    public String getTheme() {
        return theme;
    }

    public void setTheme(String theme) {
        this.theme = theme == null || theme.isBlank() ? "LIGHT" : theme.trim().toUpperCase(java.util.Locale.ROOT);
    }

    public int getLauncherWidth() {
        return launcherWidth;
    }

    public void setLauncherWidth(int launcherWidth) {
        this.launcherWidth = clamp(launcherWidth, 900, 7680);
    }

    public int getLauncherHeight() {
        return launcherHeight;
    }

    public void setLauncherHeight(int launcherHeight) {
        this.launcherHeight = clamp(launcherHeight, 600, 4320);
    }

    public int getLogFontSize() {
        return logFontSize;
    }

    public void setLogFontSize(int logFontSize) {
        this.logFontSize = clamp(logFontSize, 10, 18);
    }

    public boolean isPageTransition() {
        return pageTransition;
    }

    public void setPageTransition(boolean pageTransition) {
        this.pageTransition = pageTransition;
    }

    public boolean isShowRemoteIcons() {
        return showRemoteIcons;
    }

    public void setShowRemoteIcons(boolean showRemoteIcons) {
        this.showRemoteIcons = showRemoteIcons;
    }

    public double getUiScale() {
        return uiScale;
    }

    public void setUiScale(double uiScale) {
        this.uiScale = (uiScale < 0.8 || uiScale > 1.4 || Double.isNaN(uiScale)) ? 1.0 : uiScale;
    }

    public String getAccentColor() {
        return accentColor == null ? "" : accentColor.trim();
    }

    /** 设置强调色；传入空串表示恢复默认石墨灰。非法值会被忽略。 */
    public void setAccentColor(String accentColor) {
        String value = accentColor == null ? "" : accentColor.trim();
        if (value.isEmpty()) {
            this.accentColor = "";
            return;
        }
        if (!value.startsWith("#")) {
            value = "#" + value;
        }
        if (value.length() != 7 || !value.substring(1).matches("[0-9a-fA-F]{6}")) {
            return;
        }
        this.accentColor = value.toUpperCase(java.util.Locale.ROOT);
    }

    public Mirror getDownloadMirror() {
        return downloadMirror;
    }

    public void setDownloadMirror(Mirror downloadMirror) {
        this.downloadMirror = downloadMirror == null ? Mirror.OFFICIAL : downloadMirror;
    }

    public boolean isMirrorEnabled() {
        return downloadMirror == Mirror.BMCLAPI;
    }

    public int getDownloadThreads() {
        return downloadThreads;
    }

    public void setDownloadThreads(int downloadThreads) {
        this.downloadThreads = clamp(downloadThreads, 1, 32);
    }

    public String getLastVersion() {
        return lastVersion;
    }

    public void setLastVersion(String lastVersion) {
        this.lastVersion = lastVersion == null ? "" : lastVersion;
    }

    public String getLastAccountUuid() {
        return lastAccountUuid;
    }

    public void setLastAccountUuid(String lastAccountUuid) {
        this.lastAccountUuid = lastAccountUuid == null ? "" : lastAccountUuid;
    }

    public String getOfflineUsername() {
        return offlineUsername;
    }

    public void setOfflineUsername(String offlineUsername) {
        this.offlineUsername = offlineUsername == null ? "" : offlineUsername.trim();
    }

    /** 返回当前活跃配置的 ID，空字符串表示使用全局默认设置。 */
    public String getActiveProfileId() {
        return activeProfileId == null ? "" : activeProfileId.trim();
    }

    public void setActiveProfileId(String activeProfileId) {
        this.activeProfileId = activeProfileId == null ? "" : activeProfileId.trim();
    }

    /** 把指定配置的字段应用到当前配置对象（不覆盖版本隔离等全局行为）。 */
    public void applyProfile(cn.lycreeper.util.LaunchProfile p) {
        if (p == null) {
            return;
        }
        setJavaPath(p.javaPath);
        setMinMemoryMb(p.minMemoryMb);
        setMaxMemoryMb(p.maxMemoryMb);
        setExtraJvmArgs(p.extraJvmArgs);
        setExtraGameArgs(p.extraGameArgs);
        setWindowWidth(p.windowWidth);
        setWindowHeight(p.windowHeight);
        setQuickPlayEnabled(p.quickPlayEnabled);
        setQuickPlayServer(p.quickPlayServer);
        setQuickPlayPort(p.quickPlayPort);
        setCloseAfterLaunch(p.closeAfterLaunch);
        setShowGameLog(p.showGameLog);
        setOfflineUsername(p.offlineUsername);
    }

    public boolean isQuickPlayEnabled() {
        return quickPlayEnabled;
    }

    public void setQuickPlayEnabled(boolean quickPlayEnabled) {
        this.quickPlayEnabled = quickPlayEnabled;
    }

    public String getQuickPlayServer() {
        return quickPlayServer;
    }

    public void setQuickPlayServer(String quickPlayServer) {
        this.quickPlayServer = quickPlayServer == null ? "" : quickPlayServer.trim();
    }

    public int getQuickPlayPort() {
        return quickPlayPort;
    }

    public void setQuickPlayPort(int quickPlayPort) {
        this.quickPlayPort = clamp(quickPlayPort, 1, 65535);
    }

    /** 形如 {@code example.com:25565} 的展示用地址；未启用时返回空串。 */
    public String quickPlayAddress() {
        if (!quickPlayEnabled || quickPlayServer.isBlank()) {
            return "";
        }
        boolean hasPort = quickPlayServer.startsWith("[")
                ? quickPlayServer.indexOf("]:") > 0
                : quickPlayServer.contains(":");
        return hasPort ? quickPlayServer : quickPlayServer + ":" + quickPlayPort;
    }

    /** 把额外的 JVM 参数按空格拆分（支持用双引号包裹带空格的片段）。 */
    public List<String> extraJvmArgList() {
        return splitArgs(extraJvmArgs);
    }

    public List<String> extraGameArgList() {
        return splitArgs(extraGameArgs);
    }

    private static List<String> splitArgs(String raw) {
        List<String> out = new ArrayList<>();
        if (isBlank(raw)) {
            return out;
        }
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (Character.isWhitespace(c) && !quoted) {
                if (current.length() > 0) {
                    out.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) {
            out.add(current.toString());
        }
        return out;
    }

    // ================= 持久化 =================

    /** 原子写回配置文件。 */
    public synchronized void save() {
        normalize();
        Path file = LauncherPaths.configFile();
        Path tmp = file.resolveSibling("config.json.tmp");
        try {
            LauncherPaths.createDirectories(file.getParent());
            Files.writeString(tmp, GSON.toJson(this), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw LauncherException.of("保存配置", e);
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
