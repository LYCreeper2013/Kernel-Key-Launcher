package cn.lycreeper.version;

import cn.lycreeper.net.Http;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Mojang 版本清单（version_manifest_v2.json）。
 *
 * <p>原实现每次要版本列表都重新拉一遍清单，而且 {@code DownloadPanel} 里又
 * 硬编码了一份同样的 URL 与解析逻辑。这里统一入口并做短期内存缓存。</p>
 */
public final class VersionManifest {

    private static final String MANIFEST_URL =
            "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    private static final long CACHE_MILLIS = 10 * 60 * 1000L;

    private static volatile Snapshot cache;
    private static volatile long cacheTime;

    private VersionManifest() {
    }

    /** 清单里的一个版本条目。 */
    public record ManifestVersion(String id, String type, String url, String sha1, String releaseTime) {

        public boolean isRelease() {
            return "release".equals(type);
        }

        public boolean isSnapshot() {
            return "snapshot".equals(type);
        }

        public boolean isOld() {
            return type != null && type.startsWith("old_");
        }
    }

    /** 一次清单请求的完整结果。 */
    public record Snapshot(String latestRelease, String latestSnapshot, List<ManifestVersion> versions) {

        public Optional<ManifestVersion> find(String id) {
            return versions.stream().filter(v -> v.id.equals(id)).findFirst();
        }
    }

    /** 获取清单（10 分钟内复用缓存）。 */
    public static Snapshot fetch() throws IOException {
        Snapshot local = cache;
        if (local != null && System.currentTimeMillis() - cacheTime < CACHE_MILLIS) {
            return local;
        }
        synchronized (VersionManifest.class) {
            if (cache != null && System.currentTimeMillis() - cacheTime < CACHE_MILLIS) {
                return cache;
            }
            Snapshot loaded = load();
            cache = loaded;
            cacheTime = System.currentTimeMillis();
            return loaded;
        }
    }

    public static void invalidate() {
        cache = null;
        cacheTime = 0L;
    }

    public static Optional<ManifestVersion> find(String versionId) throws IOException {
        return fetch().find(versionId);
    }

    /** 全部版本，按发布时间从新到旧。 */
    public static List<ManifestVersion> all() throws IOException {
        return fetch().versions();
    }

    public static List<ManifestVersion> byType(boolean releases, boolean snapshots, boolean olds) throws IOException {
        List<ManifestVersion> result = new ArrayList<>();
        for (ManifestVersion version : all()) {
            if (version.isRelease() && releases) {
                result.add(version);
            } else if (version.isSnapshot() && snapshots) {
                result.add(version);
            } else if (version.isOld() && olds) {
                result.add(version);
            }
        }
        return result;
    }

    private static Snapshot load() throws IOException {
        JsonObject root = Http.getJson(MANIFEST_URL);
        String latestRelease = null;
        String latestSnapshot = null;
        if (root.has("latest") && root.get("latest").isJsonObject()) {
            JsonObject latest = root.getAsJsonObject("latest");
            latestRelease = string(latest, "release");
            latestSnapshot = string(latest, "snapshot");
        }
        List<ManifestVersion> versions = new ArrayList<>();
        if (root.has("versions") && root.get("versions").isJsonArray()) {
            JsonArray array = root.getAsJsonArray("versions");
            for (JsonElement element : array) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject object = element.getAsJsonObject();
                String id = string(object, "id");
                String url = string(object, "url");
                if (id == null || url == null) {
                    continue;
                }
                versions.add(new ManifestVersion(
                        id,
                        string(object, "type"),
                        url,
                        string(object, "sha1"),
                        string(object, "releaseTime")));
            }
        }
        if (versions.isEmpty()) {
            throw new IOException("版本清单为空，可能是网络被劫持或返回了错误内容");
        }
        // 清单本身已按发布时间倒序，这里再按 releaseTime 排一次以增强健壮性
        versions.sort(Comparator.comparing(
                (ManifestVersion v) -> v.releaseTime() == null ? "" : v.releaseTime()).reversed());
        return new Snapshot(latestRelease, latestSnapshot, List.copyOf(versions));
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : null;
    }
}
