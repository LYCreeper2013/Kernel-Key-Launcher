package cn.lycreeper.util;

import cn.lycreeper.core.LauncherPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 启动配置文件的持久化管理。
 *
 * <p>所有配置保存在 {@link LauncherPaths#dataDir()} 下的
 * {@code profiles.json} 中，原子写回，损坏时自动备份并回退到默认配置。
 * 默认始终保留一条名为“默认配置”的内置条目（不可删除），其余均由用户
 * 新建/编辑/删除。</p>
 */
public final class LaunchProfileManager {

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();
    private static final String FILE_NAME = "profiles.json";

    private final Path file;
    private volatile List<LaunchProfile> profiles = new ArrayList<>();

    private LaunchProfileManager() {
        this.file = LauncherPaths.dataDir().resolve(FILE_NAME);
        load();
    }

    /** 单例。 */
    public static LaunchProfileManager get() {
        return Holder.INSTANCE;
    }

    /** 当前所有配置（副本，避免外部修改内部列表）。 */
    public List<LaunchProfile> all() {
        return new ArrayList<>(profiles);
    }

    /** 按 ID 查找配置，找不到返回 {@code null}。 */
    public LaunchProfile find(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        for (LaunchProfile p : profiles) {
            if (id.equals(p.id)) {
                return p;
            }
        }
        return null;
    }

    /** 新建或更新一条配置。同名（不区分大小写）且非同一 ID 时会报错。 */
    public LaunchProfile save(LaunchProfile profile) {
        if (profile == null) {
            throw new IllegalArgumentException("配置不能为空");
        }
        String normalizedName = profile.name == null ? "" : profile.name.trim();
        if (normalizedName.isBlank()) {
            throw new IllegalArgumentException("配置名称不能为空");
        }
        if (profile.id == null || profile.id.isBlank()) {
            throw new IllegalArgumentException("配置 ID 不能为空");
        }
        for (LaunchProfile existing : profiles) {
            if (!existing.id.equals(profile.id)
                    && existing.name.toLowerCase(Locale.ROOT).equals(normalizedName.toLowerCase())) {
                throw new IllegalArgumentException("已存在名为 \"" + normalizedName + "\" 的配置");
            }
        }

        // 修改时间刷新；保留创建时间（新建时由 Builder 已设）
        long now = System.currentTimeMillis();
        boolean isNew = find(profile.id) == null;
        LaunchProfile merged;
        if (isNew) {
            merged = new LaunchProfile.Builder()
                    .id(profile.id)
                    .name(normalizedName)
                    .versionId(profile.versionId)
                    .javaPath(profile.javaPath)
                    .memory(profile.minMemoryMb, profile.maxMemoryMb)
                    .jvmArgs(profile.extraJvmArgs)
                    .gameArgs(profile.extraGameArgs)
                    .window(profile.windowWidth, profile.windowHeight)
                    .quickPlay(profile.quickPlayEnabled, profile.quickPlayServer, profile.quickPlayPort)
                    .behavior(profile.closeAfterLaunch, profile.showGameLog, profile.offlineUsername)
                    .builtin(profile.builtin)
                    .createdAt(now)
                    .modifiedAt(now)
                    .build();
        } else {
            LaunchProfile existing = find(profile.id);
            merged = new LaunchProfile.Builder()
                    .id(profile.id)
                    .name(normalizedName)
                    .versionId(profile.versionId)
                    .javaPath(profile.javaPath)
                    .memory(profile.minMemoryMb, profile.maxMemoryMb)
                    .jvmArgs(profile.extraJvmArgs)
                    .gameArgs(profile.extraGameArgs)
                    .window(profile.windowWidth, profile.windowHeight)
                    .quickPlay(profile.quickPlayEnabled, profile.quickPlayServer, profile.quickPlayPort)
                    .behavior(profile.closeAfterLaunch, profile.showGameLog, profile.offlineUsername)
                    .builtin(profile.builtin)
                    .createdAt(existing == null ? now : existing.createdAt)
                    .modifiedAt(now)
                    .build();
        }

        if (isNew) {
            profiles.add(merged);
        } else {
            for (int i = 0; i < profiles.size(); i++) {
                if (profiles.get(i).id.equals(profile.id)) {
                    profiles.set(i, merged);
                    break;
                }
            }
        }
        save();
        return merged;
    }

    /** 删除配置。内置配置不可删除；不存在的 ID 静默忽略。 */
    public boolean delete(String id) {
        if (id == null || id.isBlank()) {
            return false;
        }
        LaunchProfile target = find(id);
        if (target == null) {
            return false;
        }
        if (target.builtin) {
            throw new IllegalArgumentException("内置配置不可删除");
        }
        boolean removed = profiles.removeIf(p -> id.equals(p.id));
        if (removed) {
            save();
        }
        return removed;
    }

    /** 复制一条配置为新条目。 */
    public LaunchProfile copy(String id) {
        LaunchProfile source = find(id);
        if (source == null) {
            throw new IllegalArgumentException("找不到配置: " + id);
        }
        LaunchProfile copy = source.copy();
        save(copy);
        return copy;
    }

    /** 确保始终存在一条“默认配置”内置条目。首次运行时自动创建。 */
    public LaunchProfile ensureDefault() {
        for (LaunchProfile p : profiles) {
            if (p.builtin) {
                return p;
            }
        }
        LaunchProfile def = new LaunchProfile.Builder()
                .id("default")
                .name("默认配置")
                .builtin(true)
                .build();
        profiles.add(def);
        save();
        return def;
    }

    /** 将当前内存中的配置原子写回磁盘。 */
    public void save() {
        try {
            LauncherPaths.createDirectories(file.getParent());
            JsonArray array = new JsonArray();
            for (LaunchProfile p : profiles) {
                array.add(toJson(p));
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(array), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new cn.lycreeper.core.LauncherException("保存启动配置", e);
        }
    }

    /** 从磁盘加载配置。文件不存在或损坏时，只保留默认配置并备份坏文件。 */
    private void load() {
        if (!Files.isRegularFile(file)) {
            ensureDefault();
            return;
        }
        List<LaunchProfile> loaded = new ArrayList<>();
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            JsonArray array = JsonParser.parseString(json).getAsJsonArray();
            for (JsonElement el : array) {
                LaunchProfile p = fromJson(el.getAsJsonObject());
                if (p != null) {
                    loaded.add(p);
                }
            }
        } catch (Exception e) {
            // 配置损坏：备份后回退
            try {
                Path backup = file.resolveSibling(file.getFileName() + ".broken");
                Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
            }
        }
        if (loaded.isEmpty()) {
            loaded.add(defaultProfile());
        }
        // 确保至少有一个内置默认配置
        boolean hasBuiltin = loaded.stream().anyMatch(p -> p.builtin);
        if (!hasBuiltin) {
            loaded.add(defaultProfile());
        }
        this.profiles = new ArrayList<>(loaded);
    }

    private static LaunchProfile defaultProfile() {
        return new LaunchProfile.Builder()
                .id("default")
                .name("默认配置")
                .builtin(true)
                .build();
    }

    // ---------- JSON 序列化 ----------

    private static JsonObject toJson(LaunchProfile p) {
        JsonObject o = new JsonObject();
        o.addProperty("id", p.id);
        o.addProperty("name", p.name);
        o.addProperty("versionId", p.versionId);
        o.addProperty("javaPath", p.javaPath);
        o.addProperty("minMemoryMb", p.minMemoryMb);
        o.addProperty("maxMemoryMb", p.maxMemoryMb);
        o.addProperty("extraJvmArgs", p.extraJvmArgs);
        o.addProperty("extraGameArgs", p.extraGameArgs);
        o.addProperty("windowWidth", p.windowWidth);
        o.addProperty("windowHeight", p.windowHeight);
        o.addProperty("quickPlayEnabled", p.quickPlayEnabled);
        o.addProperty("quickPlayServer", p.quickPlayServer);
        o.addProperty("quickPlayPort", p.quickPlayPort);
        o.addProperty("closeAfterLaunch", p.closeAfterLaunch);
        o.addProperty("showGameLog", p.showGameLog);
        o.addProperty("offlineUsername", p.offlineUsername);
        o.addProperty("createdAt", p.createdAt);
        o.addProperty("modifiedAt", p.modifiedAt);
        o.addProperty("builtin", p.builtin);
        return o;
    }

    private static LaunchProfile fromJson(JsonObject o) {
        try {
            String id = get(o, "id", "");
            String name = get(o, "name", "未命名配置");
            if (id.isBlank()) {
                id = java.util.UUID.randomUUID().toString();
            }
            return new LaunchProfile.Builder()
                    .id(id)
                    .name(name)
                    .versionId(get(o, "versionId", ""))
                    .javaPath(get(o, "javaPath", ""))
                    .memory(getInt(o, "minMemoryMb", 1024), getInt(o, "maxMemoryMb", 4096))
                    .jvmArgs(get(o, "extraJvmArgs", ""))
                    .gameArgs(get(o, "extraGameArgs", ""))
                    .window(getInt(o, "windowWidth", 854), getInt(o, "windowHeight", 480))
                    .quickPlay(getBool(o, "quickPlayEnabled", false), get(o, "quickPlayServer", ""),
                            getInt(o, "quickPlayPort", 25565))
                    .behavior(getBool(o, "closeAfterLaunch", false), getBool(o, "showGameLog", true),
                            get(o, "offlineUsername", ""))
                    .builtin(getBool(o, "builtin", false))
                    .build();
        } catch (Exception e) {
            return null;
        }
    }

    private static String get(JsonObject o, String key, String def) {
        JsonElement el = o.get(key);
        if (el == null || el.isJsonNull()) {
            return def;
        }
        return el.getAsString();
    }

    private static int getInt(JsonObject o, String key, int def) {
        JsonElement el = o.get(key);
        if (el == null || el.isJsonNull()) {
            return def;
        }
        try {
            return el.getAsInt();
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    private static boolean getBool(JsonObject o, String key, boolean def) {
        JsonElement el = o.get(key);
        if (el == null || el.isJsonNull()) {
            return def;
        }
        return el.getAsBoolean();
    }

    private static final class Holder {
        static final LaunchProfileManager INSTANCE = new LaunchProfileManager();
    }
}
