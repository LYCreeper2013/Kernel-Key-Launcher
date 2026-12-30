package cn.lycreeper.util;

import cn.lycreeper.core.Async;
import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.util.translation.TranslationCache;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 给本地模组 / 资源包 / 光影补中文名称与简介。
 *
 * <p>中文名称与简介都按名称去麦块开放 API 精确匹配（与下载页同源），
 * 只对当前可见的条目发起查询，滚动到哪里翻译到哪里；查不到时保留原文，
 * 不把 {@code Sodium} 机翻成「钠」。</p>
 *
 * <p>结果按「类型 + 名称」缓存到磁盘，第二次打开同一版本基本不再联网。</p>
 */
public final class LocalItemTranslation {

    private static final String CACHE_FILE_NAME = "local-item-translations.json";
    /** 麦块查询超时：个别名称查不到时会一直等，必须限时 */
    private static final long LOOKUP_TIMEOUT_SECONDS = 8L;
    /** 每补好这么多条就通知界面刷新一次 */
    private static final int UI_PULSE_EVERY = 10;

    private static final TranslationCache CACHE = new TranslationCache(
            LauncherPaths.cacheDir().resolve(CACHE_FILE_NAME));
    private static final MinekuaiService MINEKUAI = new MinekuaiService();

    /** 调度线程：负责分批与收集结果 */
    private static final ExecutorService COORDINATOR = Executors.newSingleThreadExecutor(
            Async.daemonFactory("kkmcl-local-meta-coordinator"));
    /** 真正干活的线程：麦块查询并发 3 */
    private static final ExecutorService WORKERS = Executors.newFixedThreadPool(3,
            Async.daemonFactory("kkmcl-local-meta-translator"));
    /** 缓存落盘计数器：每写 10 条才保存一次，避免几十次重复写盘 */
    private static final AtomicInteger SAVE_TICK = new AtomicInteger();

    private LocalItemTranslation() {
    }

    /**
     * 异步补中文名称，只对传入的（通常是可见的）条目发起查询。
     *
     * <p>同一条目只会排队一次；失败时保留原文。</p>
     */
    public static void translateTitlesAsync(List<LocalItemMeta> metas, Runnable onChanged) {
        List<LocalItemMeta> todo = new ArrayList<>();
        if (metas != null) {
            for (LocalItemMeta meta : metas) {
                if (meta == null || meta.titleRequested) {
                    continue;
                }
                meta.titleRequested = true;
                todo.add(meta);
            }
        }
        if (todo.isEmpty()) {
            return;
        }
        COORDINATOR.submit(() -> runTitles(todo, onChanged));
    }

    private static void runTitles(List<LocalItemMeta> todo, Runnable onChanged) {
        try {
            List<LocalItemMeta> pending = new ArrayList<>();
            int changed = 0;
            for (LocalItemMeta meta : todo) {
                String cached = CACHE.get(cacheKey(meta));
                if (cached == null) {
                    pending.add(meta);
                } else if (applyCache(meta, cached)) {
                    changed++;
                }
            }
            if (changed > 0) {
                pulse(onChanged);
            }
            if (pending.isEmpty()) {
                return;
            }
            List<Future<Boolean>> futures = new ArrayList<>();
            for (LocalItemMeta meta : pending) {
                futures.add(WORKERS.submit(() -> lookupMinekuai(meta)));
            }
            int sincePulse = 0;
            for (int i = 0; i < futures.size(); i++) {
                boolean hit;
                try {
                    hit = futures.get(i).get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception e) {
                    hit = false;
                }
                if (hit) {
                    changed++;
                    saveCache(pending.get(i));
                }
                if (++sincePulse >= UI_PULSE_EVERY) {
                    sincePulse = 0;
                    pulse(onChanged);
                }
            }
            if (changed > 0) {
                pulse(onChanged);
            }
        } catch (RuntimeException ignored) {
            // 翻译是增强功能，失败就保留原文
        }
    }

    /** 按名称在麦块开放 API 里精确匹配一条记录。 */
    private static boolean lookupMinekuai(LocalItemMeta meta) {
        MinekuaiService.Group group = groupOf(meta.kind);
        if (group == null || meta.name.isBlank() || containsChinese(meta.name)) {
            return false;
        }
        try {
            List<MinekuaiService.SearchHit> hits = MINEKUAI
                    .searchAsync(group, meta.name, 10)
                    .get(LOOKUP_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            for (MinekuaiService.SearchHit hit : hits) {
                if (hit == null || hit.title == null) {
                    continue;
                }
                if (!normalize(hit.title).equals(normalize(meta.name))) {
                    continue;
                }
                boolean changed = false;
                if (hit.titleZh != null && !hit.titleZh.isBlank()) {
                    meta.titleZh = hit.titleZh.trim();
                    changed = true;
                }
                if (hit.descriptionZh != null && !hit.descriptionZh.isBlank()
                        && meta.descriptionZh.isBlank()) {
                    meta.descriptionZh = hit.descriptionZh.trim();
                    changed = true;
                }
                return changed;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // 网络失败按没有翻译处理
        }
        return false;
    }

    private static MinekuaiService.Group groupOf(LocalItemMeta.Kind kind) {
        return switch (kind) {
            case MOD -> MinekuaiService.Group.MOD;
            case RESOURCEPACK -> MinekuaiService.Group.RESOURCEPACK;
            case SHADERPACK -> MinekuaiService.Group.SHADER;
            default -> null;
        };
    }

    private static void pulse(Runnable onChanged) {
        if (onChanged != null) {
            SwingUtilities.invokeLater(onChanged);
        }
    }

    // ==================== 缓存 ====================

    private static String cacheKey(LocalItemMeta meta) {
        return meta.kind.name() + "|" + meta.name.toLowerCase(Locale.ROOT);
    }

    private static boolean applyCache(LocalItemMeta meta, String json) {
        try {
            JsonObject object = JsonParser.parseString(json).getAsJsonObject();
            boolean changed = false;
            if (object.has("t")) {
                String title = object.get("t").getAsString();
                if (!title.isBlank()) {
                    meta.titleZh = title;
                    changed = true;
                }
            }
            if (object.has("d")) {
                String desc = object.get("d").getAsString();
                if (!desc.isBlank()) {
                    meta.descriptionZh = desc;
                    changed = true;
                }
            }
            return changed;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static void saveCache(LocalItemMeta meta) {
        JsonObject object = new JsonObject();
        object.addProperty("t", meta.titleZh == null ? "" : meta.titleZh);
        object.addProperty("d", meta.descriptionZh == null ? "" : meta.descriptionZh);
        CACHE.put(cacheKey(meta), object.toString());
        if (SAVE_TICK.incrementAndGet() % 10 == 0) {
            CACHE.save();
        }
    }

    // ==================== 小工具 ====================

    private static String normalize(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static boolean containsChinese(String text) {
        return text != null && text.codePoints().anyMatch(codePoint ->
                Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN);
    }
}
