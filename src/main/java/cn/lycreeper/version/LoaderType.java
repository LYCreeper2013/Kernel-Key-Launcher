package cn.lycreeper.version;

import java.util.List;
import java.util.Locale;

/**
 * 模组加载器类型。
 *
 * <p>识别顺序很重要：<b>NeoForge 与 Forge 用的是同一个
 * {@code cpw.mods.bootstraplauncher.BootstrapLauncher} 主类</b>，
 * 只看主类会把 NeoForge 误判成 Forge（原实现就是这个问题，而且它连
 * {@code neoforge} 都不认识）。</p>
 */
public enum LoaderType {

    VANILLA("vanilla", "原版", false),
    FABRIC("fabric", "Fabric", false),
    QUILT("quilt", "Quilt", false),
    FORGE("forge", "Forge", true),
    NEOFORGE("neoforge", "NeoForge", true);

    private final String id;
    private final String displayName;
    private final boolean installerBased;

    LoaderType(String id, String displayName, boolean installerBased) {
        this.id = id;
        this.displayName = displayName;
        this.installerBased = installerBased;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    /** Forge / NeoForge 需要运行官方 installer jar；Fabric / Quilt 直接用 meta API 的 profile。 */
    public boolean isInstallerBased() {
        return installerBased;
    }

    public boolean isModded() {
        return this != VANILLA;
    }

    public static LoaderType fromId(String id) {
        if (id == null) {
            return VANILLA;
        }
        String normalized = id.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
        for (LoaderType type : values()) {
            if (type.id.equals(normalized)) {
                return type;
            }
        }
        return VANILLA;
    }

    /**
     * 从版本 JSON 的库列表 / 主类 / 版本名推断加载器。
     *
     * @param mainClass 合并后的主类，可为 null
     * @param libraries 合并后的库坐标列表，可为 null
     * @param versionId 版本目录名
     */
    public static LoaderType detect(String mainClass, List<String> libraries, String versionId) {
        String main = mainClass == null ? "" : mainClass.toLowerCase(Locale.ROOT);

        if (libraries != null) {
            for (String library : libraries) {
                if (library == null) {
                    continue;
                }
                String lower = library.toLowerCase(Locale.ROOT);
                // NeoForge 必须排在 Forge 前面判断
                if (lower.startsWith("net.neoforged") || lower.contains("neoforge")) {
                    return NEOFORGE;
                }
            }
            for (String library : libraries) {
                if (library == null) {
                    continue;
                }
                String lower = library.toLowerCase(Locale.ROOT);
                if (lower.contains("quilt-loader")) {
                    return QUILT;
                }
                if (lower.contains("fabric-loader") || lower.contains("net.fabricmc")) {
                    return FABRIC;
                }
                if (lower.contains("minecraftforge") || lower.contains("net.minecraftforge")) {
                    // 1.17+ 的 Forge 也在 bootstraplauncher 上跑，能到这已经说明不是 NeoForge
                    return FORGE;
                }
            }
        }

        if (main.contains("quilt")) {
            return QUILT;
        }
        if (main.contains("fabric")) {
            return FABRIC;
        }
        if (main.contains("bootstraplauncher") || main.contains("cpw.mods") || main.contains("forge")) {
            return FORGE;
        }

        if (versionId != null) {
            String lower = versionId.toLowerCase(Locale.ROOT);
            if (lower.contains("neoforge")) {
                return NEOFORGE;
            }
            if (lower.contains("quilt")) {
                return QUILT;
            }
            if (lower.contains("fabric")) {
                return FABRIC;
            }
            if (lower.contains("forge")) {
                return FORGE;
            }
        }
        return VANILLA;
    }
}
