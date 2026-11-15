package cn.lycreeper.util;

/**
 * 启动配置文件（Launch Profile）。
 *
 * <p>把一次启动所需的全部参数保存为一个可命名、可复用的配置，包括：
 * 版本、Java 路径、内存、JVM 参数、游戏参数、窗口大小、快速联机、
 * 离线玩家名等。用户可在多个配置之间快速切换，无需反复修改设置。
 * 例如可分别保存“原版低内存”、“Fabric 模组包”、“Forge 开发”等配置。
 *
 * <p>与全局 {@link cn.lycreeper.core.LauncherConfig} 不同，配置文件只保存
 * 与“启动一次游戏”相关的参数；下载源、界面主题、窗口位置等全局行为
 * 仍由 {@code LauncherConfig} 维护。启动时，所选配置会覆盖对应字段，
 * 未覆盖的字段保留全局默认值。</p>
 */
public final class LaunchProfile {

    /** 版本隔离与活跃配置切换都会产生新的独立游戏目录，因此配置不绑定游戏目录路径。 */

    /** 配置的唯一标识（小写字母、数字、下划线、短横线）。 */
    public final String id;

    /** 向用户展示的名称，例如 "原版 1.20.1"、"Fabric 模组包"。 */
    public final String name;

    /** 要启动的游戏版本 ID。 */
    public final String versionId;

    /** Java 可执行文件路径；空字符串表示自动挑选。 */
    public final String javaPath;

    public final int minMemoryMb;
    public final int maxMemoryMb;

    /** JVM 额外参数，按空格拆分。 */
    public final String extraJvmArgs;

    /** 游戏命令行额外参数，按空格拆分。 */
    public final String extraGameArgs;

    public final int windowWidth;
    public final int windowHeight;

    /** 快速联机是否启用。 */
    public final boolean quickPlayEnabled;
    /** 快速联机服务器地址（不含端口）。 */
    public final String quickPlayServer;
    /** 快速联机端口。 */
    public final int quickPlayPort;

    /** 启动游戏后是否关闭启动器。 */
    public final boolean closeAfterLaunch;
    /** 是否把游戏日志同步到启动页日志区。 */
    public final boolean showGameLog;
    /** 离线登录时使用的玩家名。 */
    public final String offlineUsername;

    /** 配置创建时间（毫秒）。 */
    public final long createdAt;
    /** 最后修改时间（毫秒）。 */
    public final long modifiedAt;

    /** 是否为内置默认配置（不可删除、可重命名）。 */
    public final boolean builtin;

    private LaunchProfile(Builder builder) {
        this.id = builder.id;
        this.name = builder.name;
        this.versionId = builder.versionId;
        this.javaPath = builder.javaPath == null ? "" : builder.javaPath.trim();
        this.minMemoryMb = builder.minMemoryMb;
        this.maxMemoryMb = builder.maxMemoryMb;
        this.extraJvmArgs = builder.extraJvmArgs == null ? "" : builder.extraJvmArgs.trim();
        this.extraGameArgs = builder.extraGameArgs == null ? "" : builder.extraGameArgs.trim();
        this.windowWidth = builder.windowWidth;
        this.windowHeight = builder.windowHeight;
        this.quickPlayEnabled = builder.quickPlayEnabled;
        this.quickPlayServer = builder.quickPlayServer == null ? "" : builder.quickPlayServer.trim();
        this.quickPlayPort = builder.quickPlayPort;
        this.closeAfterLaunch = builder.closeAfterLaunch;
        this.showGameLog = builder.showGameLog;
        this.offlineUsername = builder.offlineUsername == null ? "" : builder.offlineUsername.trim();
        this.createdAt = builder.createdAt;
        this.modifiedAt = builder.modifiedAt;
        this.builtin = builder.builtin;
    }

    /** 返回活跃的（当前选中）配置的 ID，或空串。 */
    public boolean isActive() {
        return false;
    }

    @Override
    public String toString() {
        return name;
    }

    /** 配置构建器。 */
    public static final class Builder {
        private String id = java.util.UUID.randomUUID().toString();
        private String name = "新建配置";
        private String versionId = "";
        private String javaPath = "";
        private int minMemoryMb = 1024;
        private int maxMemoryMb = 4096;
        private String extraJvmArgs = "";
        private String extraGameArgs = "";
        private int windowWidth = 854;
        private int windowHeight = 480;
        private boolean quickPlayEnabled;
        private String quickPlayServer = "";
        private int quickPlayPort = 25565;
        private boolean closeAfterLaunch;
        private boolean showGameLog = true;
        private String offlineUsername = "";
        private long createdAt = System.currentTimeMillis();
        private long modifiedAt = System.currentTimeMillis();
        private boolean builtin;

        public Builder id(String id) {
            if (id != null && !id.isBlank()) {
                this.id = id;
            }
            return this;
        }

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder versionId(String versionId) {
            this.versionId = versionId;
            return this;
        }

        public Builder javaPath(String javaPath) {
            this.javaPath = javaPath;
            return this;
        }

        public Builder memory(int min, int max) {
            this.minMemoryMb = min;
            this.maxMemoryMb = max;
            return this;
        }

        public Builder jvmArgs(String extraJvmArgs) {
            this.extraJvmArgs = extraJvmArgs;
            return this;
        }

        public Builder gameArgs(String extraGameArgs) {
            this.extraGameArgs = extraGameArgs;
            return this;
        }

        public Builder window(int width, int height) {
            this.windowWidth = width;
            this.windowHeight = height;
            return this;
        }

        public Builder quickPlay(boolean enabled, String server, int port) {
            this.quickPlayEnabled = enabled;
            this.quickPlayServer = server;
            this.quickPlayPort = port;
            return this;
        }

        public Builder behavior(boolean closeAfterLaunch, boolean showGameLog, String offlineUsername) {
            this.closeAfterLaunch = closeAfterLaunch;
            this.showGameLog = showGameLog;
            this.offlineUsername = offlineUsername;
            return this;
        }

        public Builder builtin(boolean builtin) {
            this.builtin = builtin;
            return this;
        }

        public Builder createdAt(long createdAt) {
            this.createdAt = createdAt;
            return this;
        }

        public Builder modifiedAt(long modifiedAt) {
            this.modifiedAt = modifiedAt;
            return this;
        }

        public LaunchProfile build() {
            return new LaunchProfile(this);
        }
    }

    /** 以当前配置为基础创建副本（ID 会重新生成，名称追加“副本”）。 */
    public LaunchProfile copy() {
        return new Builder()
                .name(name + " 副本")
                .versionId(versionId)
                .javaPath(javaPath)
                .memory(minMemoryMb, maxMemoryMb)
                .jvmArgs(extraJvmArgs)
                .gameArgs(extraGameArgs)
                .window(windowWidth, windowHeight)
                .quickPlay(quickPlayEnabled, quickPlayServer, quickPlayPort)
                .behavior(closeAfterLaunch, showGameLog, offlineUsername)
                .builtin(false)
                .build();
    }
}
