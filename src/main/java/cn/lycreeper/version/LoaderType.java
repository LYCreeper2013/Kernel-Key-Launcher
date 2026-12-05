package cn.lycreeper.version;

import java.util.List;
import java.util.Locale;

/**
 * 模组加载器类型。NeoForge 和 Forge 主类一样，得先认库再看主类。
 */
public enum LoaderType {

    VANILLA("vanilla", "原版", false),
    FABRIC("fabric", "Fabric", false),
    QUILT("quilt", "Quilt", false),
    FORGE("forge", "Forge", true),
    NEOFORGE("neoforge", "NeoForge", true),
    /** OptiFine 不是真正的加载器，只是一个可以叠在原版 / Forge 上的补丁。 */
    OPTIFINE("optifine", "OptiFine 高清修复", false);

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

    /** Forge / NeoForge 要跑官方 installer，Fabric / Quilt 直接读 meta API。 */
    public boolean isInstallerBased() {
        return installerBased;
    }

    public boolean isModded() {
        return this != VANILLA;
    }

    /** 能不能作为「基础加载器」来安装游戏本体 */
    public boolean isBaseLoader() {
        return this != OPTIFINE;
    }

    /** OptiFine 只能叠在原版 / Forge 上 */
    public boolean supportsOptiFine() {
        return this == VANILLA || this == FORGE;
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

    /** 从库列表、主类、版本名判断加载器。
     * @param mainClass 合并后的主类，可为 null
     * @param libraries 合并后的库列表，可为 null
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
                // NeoForge 要先于 Forge 判断
                if (lower.startsWith("net.neoforged") || lower.contains("neoforge")) {
                    return NEOFORGE;
                }
            }
            for (String library : libraries) {
                if (library == null) {
                    continue;
                }
                String lower = library.toLowerCase(Locale.ROOT);
                // OptiFine 优先认：它的 launchwrapper 版本也带 fabric 风格的库
                if (lower.startsWith("optifine:") || lower.contains("optifine:")) {
                    return OPTIFINE;
                }
                if (lower.contains("quilt-loader")) {
                    return QUILT;
                }
                if (lower.contains("fabric-loader") || lower.contains("net.fabricmc")) {
                    return FABRIC;
                }
                if (lower.contains("minecraftforge") || lower.contains("net.minecraftforge")) {
                    // 1.17+ 的 Forge 也走 bootstraplauncher
                    return FORGE;
                }
            }
        }

        if (main.contains("launchwrapper") || main.contains("optifine")) {
            return OPTIFINE;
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
            if (lower.contains("optifine")) {
                return OPTIFINE;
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
