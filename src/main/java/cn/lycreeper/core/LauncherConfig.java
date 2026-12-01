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
 * 启动器配置，存成 JSON，读进来先把数值钳到合法范围。
 */
public final class LauncherConfig {

    /** 下载源。BMCLAPI 是国内镜像，快一些 */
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

    /** 版本隔离：每个版本用 versions/<版本名> 当游戏目录 */
    private boolean versionIsolation = false;

    // ---- 快速联机 ----
    /** 启动后自动进服务器 */
    private boolean quickPlayEnabled = false;
    /** 服务器地址，不含端口 */
    private String quickPlayServer = "";
    private int quickPlayPort = 25565;

    // ---- 界面 ----
    /** 主题 LIGHT / DARK，core 层不依赖 ui 包所以存字符串 */
    private String theme = "LIGHT";
    /** 主题强调色，形如 #374151，留空用默认石墨灰 */
    private String accentColor = "";
    private int launcherWidth = 1200;
    private int launcherHeight = 800;
    /** 日志区字号，10 到 18 */
    private int logFontSize = 12;
    /** 界面缩放，0.8 到 1.4，改完要重启才生效 */
    private double uiScale = 1.0;
    /** 页面切换淡入淡出 */
    private boolean pageTransition = true;
    /** 下载列表里加载远程封面 */
    private boolean showRemoteIcons = true;

    // ---- 个性化：背景 ----
    /** 背景图路径，空串表示不用 */
    private String backgroundImage = "";
    /** 背景图铺法：FILL 铺满 / FIT 完整显示 / TILE 平铺 / CENTER 居中 */
    private String backgroundMode = "FILL";
    /** 背景遮罩浓度，0 到 80，越大越暗 */
    private int backgroundDim = 35;
    /** 窗口不透明度，0.6 到 1.0 */
    private double windowOpacity = 1.0;

    // ---- 个性化：背景音乐 ----
    /** 音乐文件路径，目前支持 wav / au / aiff */
    private String backgroundMusic = "";
    /** 音量，0 到 100 */
    private int musicVolume = 70;
    private boolean musicLoop = true;
    private boolean musicAutoplay = true;

    // ---- 个性化：自定义主页 ----
    /** 是否用自定义布局替换启动页右栏 */
    private boolean customHomeEnabled = false;
    /** 自定义布局文件（.xaml / .xml）路径 */
    private String customHomeXaml = "";

    // ---- 联机（陶瓦） ----
    /** 联机时用的玩家名，空串就用离线登录名 */
    private String coopPlayerName = "";

    // ---- 下载 ----
    private Mirror downloadMirror = Mirror.OFFICIAL;
    private int downloadThreads = Math.max(4, Math.min(16, Runtime.getRuntime().availableProcessors() * 2));

    // ---- 上次状态 ----
    private String lastVersion = "";
    private String lastAccountUuid = "";
    /** 离线登录的玩家名 */
    private String offlineUsername = "";

    // ---- 启动配置文件 ----
    /** 当前配置 ID，空串表示用全局默认 */
    private String activeProfileId = "";

    // 内存上下限，太小游戏起不来
    private static final int MIN_MEMORY_FLOOR = 512;
    private static final int MAX_MEMORY_CEILING = 65536;

    private LauncherConfig() {
    }

    /** 单例，首次调用读盘 */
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

    /** 丢掉缓存，下次重新读盘 */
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
                // 配置坏了先备份，再回退默认值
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

    /** 老版本的游戏目录在工作目录下，首次运行沿用 */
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

    /** 数值钳到合法范围 */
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
        if (backgroundImage == null) {
            backgroundImage = "";
        }
        if (backgroundMode == null || backgroundMode.isBlank()) {
            backgroundMode = "FILL";
        } else {
            backgroundMode = backgroundMode.trim().toUpperCase(java.util.Locale.ROOT);
            if (!java.util.Set.of("FILL", "FIT", "TILE", "CENTER").contains(backgroundMode)) {
                backgroundMode = "FILL";
            }
        }
        backgroundDim = clamp(backgroundDim, 0, 80);
        if (Double.isNaN(windowOpacity)) {
            windowOpacity = 1.0;
        }
        windowOpacity = Math.max(0.6, Math.min(1.0, windowOpacity));
        if (backgroundMusic == null) {
            backgroundMusic = "";
        }
        musicVolume = clamp(musicVolume, 0, 100);
        if (customHomeXaml == null) {
            customHomeXaml = "";
        }
        if (coopPlayerName == null) {
            coopPlayerName = "";
        }
    }

    // ================= 访问器 =================

    public String getGameDir() {
        return gameDir;
    }

    public void setGameDir(String gameDir) {
        this.gameDir = gameDir == null ? "" : gameDir.trim();
    }

    /** 游戏目录的绝对路径 */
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

    /** 某个版本实际用的游戏目录，版本隔离开启时指向版本目录 */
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

    /** 是否深色主题，等价于 getTheme() 是 DARK */
    public boolean isDarkMode() {
        return "DARK".equalsIgnoreCase(theme);
    }

    /** 切换深浅主题，只是写字段，界面刷新由调用方负责 */
    public void setDarkMode(boolean dark) {
        setTheme(dark ? "DARK" : "LIGHT");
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

    // ---- 背景 ----

    public String getBackgroundImage() {
        return backgroundImage == null ? "" : backgroundImage.trim();
    }

    public void setBackgroundImage(String backgroundImage) {
        this.backgroundImage = backgroundImage == null ? "" : backgroundImage.trim();
    }

    /** 背景图铺法：FILL / FIT / TILE / CENTER */
    public String getBackgroundMode() {
        return backgroundMode;
    }

    public void setBackgroundMode(String backgroundMode) {
        String value = backgroundMode == null ? "" : backgroundMode.trim().toUpperCase(java.util.Locale.ROOT);
        this.backgroundMode = java.util.Set.of("FILL", "FIT", "TILE", "CENTER").contains(value)
                ? value : "FILL";
    }

    public int getBackgroundDim() {
        return backgroundDim;
    }

    public void setBackgroundDim(int backgroundDim) {
        this.backgroundDim = clamp(backgroundDim, 0, 80);
    }

    public double getWindowOpacity() {
        return windowOpacity;
    }

    public void setWindowOpacity(double windowOpacity) {
        if (Double.isNaN(windowOpacity)) {
            this.windowOpacity = 1.0;
            return;
        }
        this.windowOpacity = Math.max(0.6, Math.min(1.0, windowOpacity));
    }

    // ---- 背景音乐 ----

    public String getBackgroundMusic() {
        return backgroundMusic == null ? "" : backgroundMusic.trim();
    }

    public void setBackgroundMusic(String backgroundMusic) {
        this.backgroundMusic = backgroundMusic == null ? "" : backgroundMusic.trim();
    }

    public int getMusicVolume() {
        return musicVolume;
    }

    public void setMusicVolume(int musicVolume) {
        this.musicVolume = clamp(musicVolume, 0, 100);
    }

    public boolean isMusicLoop() {
        return musicLoop;
    }

    public void setMusicLoop(boolean musicLoop) {
        this.musicLoop = musicLoop;
    }

    public boolean isMusicAutoplay() {
        return musicAutoplay;
    }

    public void setMusicAutoplay(boolean musicAutoplay) {
        this.musicAutoplay = musicAutoplay;
    }

    // ---- 自定义主页 ----

    public boolean isCustomHomeEnabled() {
        return customHomeEnabled;
    }

    public void setCustomHomeEnabled(boolean customHomeEnabled) {
        this.customHomeEnabled = customHomeEnabled;
    }

    public String getCustomHomeXaml() {
        return customHomeXaml == null ? "" : customHomeXaml.trim();
    }

    public void setCustomHomeXaml(String customHomeXaml) {
        this.customHomeXaml = customHomeXaml == null ? "" : customHomeXaml.trim();
    }

    // ---- 联机 ----

    /** 联机玩家名，空串时用离线登录名 */
    public String getCoopPlayerName() {
        String name = coopPlayerName == null ? "" : coopPlayerName.trim();
        return name.isEmpty() ? getOfflineUsername() : name;
    }

    public void setCoopPlayerName(String coopPlayerName) {
        this.coopPlayerName = coopPlayerName == null ? "" : coopPlayerName.trim();
    }

    public String getAccentColor() {
        return accentColor == null ? "" : accentColor.trim();
    }

    /** 设置强调色，空串恢复默认；格式不对就忽略 */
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

    /** 当前配置 ID，空串表示全局默认 */
    public String getActiveProfileId() {
        return activeProfileId == null ? "" : activeProfileId.trim();
    }

    public void setActiveProfileId(String activeProfileId) {
        this.activeProfileId = activeProfileId == null ? "" : activeProfileId.trim();
    }

    /** 把配置文件的字段套到当前配置上 */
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

    /** 展示用服务器地址，没开快速联机就返回空串 */
    public String quickPlayAddress() {
        if (!quickPlayEnabled || quickPlayServer.isBlank()) {
            return "";
        }
        boolean hasPort = quickPlayServer.startsWith("[")
                ? quickPlayServer.indexOf("]:") > 0
                : quickPlayServer.contains(":");
        return hasPort ? quickPlayServer : quickPlayServer + ":" + quickPlayPort;
    }

    /** 拆分额外的 JVM 参数，支持双引号 */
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

    /** 写回配置文件，先写临时文件再改名 */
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
