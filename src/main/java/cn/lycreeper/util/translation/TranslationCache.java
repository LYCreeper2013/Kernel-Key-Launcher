package cn.lycreeper.util.translation;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按原文 SHA-256 保存机器翻译结果。
 *
 * <p>缓存文件放在启动器 cache 目录，写入时先写临时文件再原子替换，避免进程
 * 退出或磁盘写入中断留下半个 JSON。缓存只保存翻译服务的原始输出，术语归一化
 * 在读取时执行，这样以后调整术语表不需要让旧缓存失效。</p>
 *
 * <p>缓存读写失败一律静默降级：下一次仍可重新请求翻译，不影响文章加载。</p>
 */
public final class TranslationCache {

    /** 修改翻译提供方或分隔协议时递增，避免误用旧格式缓存。 */
    private static final String KEY_PREFIX = "bing-v1:";

    private final Path file;
    private final Map<String, String> entries = new ConcurrentHashMap<>();
    private final Object ioLock = new Object();
    private volatile boolean loaded;

    public TranslationCache(Path file) {
        this.file = file.toAbsolutePath().normalize();
    }

    /** 返回缓存的原始译文；未命中或内容为空时返回 {@code null}。 */
    public String get(String source) {
        if (source == null) {
            return null;
        }
        ensureLoaded();
        String value = entries.get(key(source));
        return value == null || value.isBlank() ? null : value;
    }

    /** 写入一条原始译文，不会立即落盘。 */
    public void put(String source, String translated) {
        if (source == null || translated == null || translated.isBlank()) {
            return;
        }
        ensureLoaded();
        entries.put(key(source), translated);
    }

    /** 把当前内存中的缓存原子写入磁盘；失败时保留内存缓存。 */
    public void save() {
        ensureLoaded();
        synchronized (ioLock) {
            try {
                Path parent = file.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                JsonObject object = new JsonObject();
                for (Map.Entry<String, String> entry : entries.entrySet()) {
                    object.addProperty(entry.getKey(), entry.getValue());
                }
                Path temp = file.resolveSibling(file.getFileName() + ".tmp");
                Files.writeString(temp, object.toString(), StandardCharsets.UTF_8);
                try {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException | RuntimeException ignored) {
                // 缓存写入失败不能影响本次展示。
            }
        }
    }

    private void ensureLoaded() {
        if (loaded) {
            return;
        }
        synchronized (ioLock) {
            if (loaded) {
                return;
            }
            load();
            loaded = true;
        }
    }

    private void load() {
        try {
            if (!Files.isRegularFile(file)) {
                return;
            }
            JsonObject object = JsonParser.parseString(
                    Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                if (entry.getValue().isJsonPrimitive()) {
                    entries.put(entry.getKey(), entry.getValue().getAsString());
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // 缓存损坏时忽略，下一次翻译会重新生成。
        }
    }

    private static String key(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            return KEY_PREFIX + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            return KEY_PREFIX + Integer.toHexString(text.hashCode()) + ":" + text.length();
        }
    }
}
