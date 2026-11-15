package cn.lycreeper.launch;

import cn.lycreeper.core.LauncherConfig;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 一次启动所需的全部参数。
 *
 * <p>原 {@code GameLauncher.launch(...)} 有 8 个位置参数，再加功能就得继续加参数；
 * 这里换成对象，并且可以直接从 {@link LauncherConfig} 生成默认值。</p>
 */
public final class LaunchOptions {

    /** 要启动的版本目录名。 */
    public String versionId;

    /**
     * 实际游戏目录（存档、mods、config 等）。
     *
     * <p>null 表示与启动器根游戏目录相同；开启版本隔离时由调用方设置为
     * {@code <根目录>/versions/<versionId>}。</p>
     */
    public Path gameDirectory;

    /** java 可执行文件路径；null/空表示自动挑选。 */
    public String javaPath;

    public int minMemoryMb = 1024;
    public int maxMemoryMb = 4096;

    public String playerName = "Player";
    /** 无连字符的小写 UUID。 */
    public String uuid = "";
    public String accessToken = "";
    /** msa / legacy / mojang */
    public String userType = "legacy";

    public int windowWidth = 854;
    public int windowHeight = 480;

    public List<String> extraJvmArgs = new ArrayList<>();
    public List<String> extraGameArgs = new ArrayList<>();

    /** 可选：启动后直接进入某个服务器（{@code host} 或 {@code host:port}）。 */
    public String serverAddress;
    public int serverPort = 25565;

    /** 启动前自动补全缺失的库/资源。 */
    public boolean repairBeforeLaunch = true;

    /** 是否强制重新解压原生库。 */
    public boolean forceExtractNatives = false;

    public static LaunchOptions fromConfig(LauncherConfig config) {
        LaunchOptions options = new LaunchOptions();
        options.javaPath = config.getJavaPath();
        options.minMemoryMb = config.getMinMemoryMb();
        options.maxMemoryMb = config.getMaxMemoryMb();
        options.windowWidth = config.getWindowWidth();
        options.windowHeight = config.getWindowHeight();
        options.extraJvmArgs = new ArrayList<>(config.extraJvmArgList());
        options.extraGameArgs = new ArrayList<>(config.extraGameArgList());
        options.versionId = config.getLastVersion();
        options.gameDirectory = config.resolveLaunchGameDir(options.versionId);
        if (config.isQuickPlayEnabled() && !config.getQuickPlayServer().isBlank()) {
            options.serverAddress = config.getQuickPlayServer();
            options.serverPort = config.getQuickPlayPort();
        }
        return options;
    }

    public LaunchOptions withAccount(String name, String uuid, String accessToken, String userType) {
        this.playerName = name;
        this.uuid = uuid == null ? "" : uuid;
        this.accessToken = accessToken == null ? "" : accessToken;
        this.userType = userType == null ? "legacy" : userType;
        return this;
    }

    public LaunchOptions withVersion(String versionId) {
        this.versionId = versionId;
        return this;
    }

    /** 参数校验，尽早给出人话提示而不是让游戏进程报一堆错。 */
    public void validate() {
        if (versionId == null || versionId.isBlank()) {
            throw new IllegalArgumentException("没有选择要启动的版本");
        }
        if (playerName == null || playerName.isBlank()) {
            throw new IllegalArgumentException("玩家名不能为空");
        }
        if (minMemoryMb <= 0 || maxMemoryMb <= 0) {
            throw new IllegalArgumentException("内存设置必须大于 0");
        }
        if (maxMemoryMb < minMemoryMb) {
            int swap = minMemoryMb;
            minMemoryMb = maxMemoryMb;
            maxMemoryMb = swap;
        }
    }
}
