package cn.lycreeper.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.awt.image.BufferedImage;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 本地模组 / 资源包 / 光影 / 存档的展示信息：名称、简介、图标。
 *
 * <p>内容全部从文件本身读取：模组解析 fabric.mod.json、mods.toml、
 * quilt.mod.json、mcmod.info；资源包解析 pack.mcmeta 与 pack.png；
 * 光影包读 README 与 icon.png；存档读 level.dat 的 LevelName 与 icon.png。
 * 解析失败时回退到文件名，不影响列表展示。</p>
 */
public final class LocalItemMeta {

    /** 本地条目的种类。 */
    public enum Kind {
        MOD("模组"),
        RESOURCEPACK("资源包"),
        SHADERPACK("光影"),
        WORLD("存档");

        public final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    private static final Pattern TOML_DISPLAY_NAME =
            Pattern.compile("displayName\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern TOML_DESCRIPTION =
            Pattern.compile("description\\s*=\\s*(?:'''([\\s\\S]*?)'''|\"\"\"([\\s\\S]*?)\"\"\"|\"([^\"]*)\")");
    private static final Pattern TOML_LOGO =
            Pattern.compile("logoFile\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern TOML_MOD_ID =
            Pattern.compile("modId\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern TOML_URL =
            Pattern.compile("displayURL\\s*=\\s*\"([^\"]*)\"");

    private static final int MAX_DESCRIPTION = 100;
    /** 图标只保留 96px 以内，避免几百个模组的原图占满堆内存 */
    private static final int MAX_ICON_SIZE = 96;

    private static final ConcurrentHashMap<String, LocalItemMeta> CACHE =
            new ConcurrentHashMap<>();

    public final Kind kind;
    public final Path path;
    public final String cacheKey;

    /** 解析出来的展示名；拿不到时是去掉后缀的文件名。 */
    public final String name;
    /** 解析出来的简介，可能为空串。 */
    public final String description;
    /** 包内/文件夹里的图标原图，可能为 null。 */
    public final BufferedImage iconSource;

    /** 麦块 / 机器翻译出的中文名与中文简介，空串表示没有。 */
    public volatile String titleZh = "";
    public volatile String descriptionZh = "";
    /** 已经排过翻译队列的标记，避免重复请求 */
    public volatile boolean titleRequested;

    private LocalItemMeta(Kind kind, Path path, String cacheKey,
                          String name, String description, BufferedImage iconSource) {
        this.kind = kind;
        this.path = path;
        this.cacheKey = cacheKey;
        this.name = name == null || name.isBlank() ? baseName(path) : name.trim();
        this.description = description == null ? "" : description.trim();
        this.iconSource = iconSource;
    }

    // ==================== 缓存与读取 ====================

    /** 缓存键：去掉 .disabled 后缀的路径 + 修改时间 + 大小。 */
    public static String key(Path path, Kind kind, long modifiedAt, long size) {
        return kind.name() + "|" + canonical(path) + "|" + modifiedAt + "|" + size;
    }

    /** 取缓存里的条目；没有就返回 null。只读缓存，不会阻塞。 */
    public static LocalItemMeta peek(String cacheKey) {
        return cacheKey == null ? null : CACHE.get(cacheKey);
    }

    /**
     * 读取（或命中缓存）一条本地条目的展示信息。
     *
     * <p>会读磁盘，必须在后台线程调用。</p>
     */
    public static LocalItemMeta load(String cacheKey, Path path, Kind kind, boolean directory) {
        if (cacheKey == null) {
            return null;
        }
        LocalItemMeta cached = CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        LocalItemMeta meta = read(path, kind, directory, cacheKey);
        if (CACHE.size() > 4000) {
            CACHE.clear();
        }
        LocalItemMeta existing = CACHE.putIfAbsent(cacheKey, meta);
        return existing != null ? existing : meta;
    }

    /** 去掉 .disabled 后缀的路径，用于和启用状态的缓存共享图标与译文。 */
    private static String canonical(Path path) {
        String name = path.getFileName().toString();
        if (name.toLowerCase(Locale.ROOT).endsWith(VersionFiles.DISABLED_SUFFIX)) {
            name = name.substring(0, name.length() - VersionFiles.DISABLED_SUFFIX.length());
        }
        Path parent = path.getParent();
        return (parent == null ? Path.of(name).toString() : parent.resolve(name).toString())
                .toLowerCase(Locale.ROOT);
    }

    public static String baseName(Path path) {
        String name = path.getFileName().toString();
        if (name.toLowerCase(Locale.ROOT).endsWith(VersionFiles.DISABLED_SUFFIX)) {
            name = name.substring(0, name.length() - VersionFiles.DISABLED_SUFFIX.length());
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jar") || lower.endsWith(".zip")) {
            name = name.substring(0, name.length() - 4);
        }
        return name;
    }

    private static LocalItemMeta read(Path path, Kind kind, boolean directory, String cacheKey) {
        String fallbackName = baseName(path);
        String name = fallbackName;
        String description = "";
        BufferedImage icon = null;
        try {
            if (kind == Kind.MOD) {
                ModInfo info = readMod(path);
                if (info != null) {
                    if (!info.name.isBlank()) {
                        name = info.name;
                    }
                    description = info.description;
                    icon = info.icon;
                }
            } else if (kind == Kind.RESOURCEPACK) {
                PackInfo info = readResourcePack(path, directory);
                if (info != null) {
                    description = info.description;
                    icon = info.icon;
                }
            } else if (kind == Kind.SHADERPACK) {
                PackInfo info = readShaderPack(path, directory);
                if (info != null) {
                    description = info.description;
                    icon = info.icon;
                }
            } else if (kind == Kind.WORLD) {
                WorldInfo info = readWorld(path);
                if (info != null) {
                    if (!info.levelName.isBlank()) {
                        name = info.levelName;
                    }
                    icon = info.icon;
                }
            }
        } catch (Exception ignored) {
            // 任何解析异常都退回文件名，不影响列表展示
        }
        return new LocalItemMeta(kind, path, cacheKey, name, description,
                shrink(icon, MAX_ICON_SIZE));
    }

    // ==================== 模组 ====================

    private record ModInfo(String name, String description, BufferedImage icon) {
    }

    private static ModInfo readMod(Path path) {
        try (ZipFile zip = new ZipFile(path.toFile())) {
            String name = "";
            String description = "";
            String iconEntry = null;

            String fabricJson = readText(zip, "fabric.mod.json");
            if (fabricJson != null) {
                try {
                    JsonObject root = JsonParser.parseString(fabricJson).getAsJsonObject();
                    name = optString(root, "name", name);
                    description = optString(root, "description", description);
                    iconEntry = iconPath(root.get("icon"));
                } catch (RuntimeException ignored) {
                    // 换下一种格式
                }
            }

            if (name.isBlank() || description.isBlank()) {
                String quiltJson = readText(zip, "quilt.mod.json");
                if (quiltJson != null) {
                    try {
                        JsonObject root = JsonParser.parseString(quiltJson).getAsJsonObject();
                        JsonObject loader = root.has("quilt_loader")
                                && root.get("quilt_loader").isJsonObject()
                                ? root.getAsJsonObject("quilt_loader") : root;
                        JsonObject metadata = loader.has("metadata")
                                && loader.get("metadata").isJsonObject()
                                ? loader.getAsJsonObject("metadata") : loader;
                        if (name.isBlank()) {
                            name = optString(metadata, "name", name);
                        }
                        if (description.isBlank()) {
                            description = optString(metadata, "description", "");
                        }
                        if (iconEntry == null) {
                            iconEntry = iconPath(metadata.get("icon"));
                        }
                    } catch (RuntimeException ignored) {
                        // 换下一种格式
                    }
                }
            }

            if (name.isBlank() || description.isBlank()) {
                String toml = readText(zip, "META-INF/neoforge.mods.toml");
                if (toml == null) {
                    toml = readText(zip, "META-INF/mods.toml");
                }
                if (toml != null) {
                    if (name.isBlank()) {
                        Matcher m = TOML_DISPLAY_NAME.matcher(toml);
                        if (m.find()) {
                            name = m.group(1).trim();
                        }
                    }
                    if (description.isBlank()) {
                        description = matchDescription(TOML_DESCRIPTION.matcher(toml));
                    }
                    if (iconEntry == null) {
                        Matcher m = TOML_LOGO.matcher(toml);
                        if (m.find() && !m.group(1).isBlank()) {
                            iconEntry = m.group(1).trim();
                        }
                    }
                }
            }

            if (name.isBlank() || description.isBlank()) {
                String mcmod = readText(zip, "mcmod.info");
                if (mcmod != null) {
                    try {
                        JsonElement parsed = JsonParser.parseString(mcmod);
                        JsonObject first = null;
                        if (parsed.isJsonArray() && parsed.getAsJsonArray().size() > 0
                                && parsed.getAsJsonArray().get(0).isJsonObject()) {
                            first = parsed.getAsJsonArray().get(0).getAsJsonObject();
                        } else if (parsed.isJsonObject()) {
                            JsonObject obj = parsed.getAsJsonObject();
                            if (obj.has("modList") && obj.get("modList").isJsonArray()
                                    && obj.getAsJsonArray("modList").size() > 0) {
                                first = obj.getAsJsonArray("modList").get(0).getAsJsonObject();
                            }
                        }
                        if (first != null) {
                            if (name.isBlank()) {
                                name = optString(first, "name", name);
                            }
                            if (description.isBlank()) {
                                description = optString(first, "description", "");
                            }
                            if (iconEntry == null) {
                                iconEntry = optString(first, "logoFile", "");
                                if (iconEntry.isBlank()) {
                                    iconEntry = null;
                                }
                            }
                        }
                    } catch (RuntimeException ignored) {
                        // 忽略损坏的 mcmod.info
                    }
                }
            }

            byte[] iconBytes = readIconBytes(zip, iconEntry,
                    "icon.png", "pack.png", "logo.png");
            BufferedImage icon = iconBytes == null ? null : decodeImage(iconBytes);
            return new ModInfo(name, description, icon);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static String matchDescription(Matcher matcher) {
        if (!matcher.find()) {
            return "";
        }
        for (int i = 1; i <= matcher.groupCount(); i++) {
            if (matcher.group(i) != null) {
                return matcher.group(i).trim();
            }
        }
        return "";
    }

    // ==================== 资源包 ====================

    private record PackInfo(String description, BufferedImage icon) {
    }

    private static PackInfo readResourcePack(Path path, boolean directory) {
        String description = "";
        byte[] iconBytes = null;
        if (directory) {
            description = readPackMetaDescription(readDirectoryText(path, "pack.mcmeta"));
            iconBytes = readDirectoryBytes(path, "pack.png", "icon.png");
        } else {
            try (ZipFile zip = new ZipFile(path.toFile())) {
                description = readPackMetaDescription(readText(zip, "pack.mcmeta"));
                iconBytes = readIconBytes(zip, null, "pack.png", "icon.png");
            } catch (IOException | RuntimeException e) {
                // 不是有效 zip，按无信息处理
            }
        }
        BufferedImage icon = iconBytes == null ? null : decodeImage(iconBytes);
        return new PackInfo(description, icon);
    }

    private static String readPackMetaDescription(String json) {
        if (json == null || json.isBlank()) {
            return "";
        }
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                return "";
            }
            JsonObject root = parsed.getAsJsonObject();
            JsonObject pack = root.has("pack") && root.get("pack").isJsonObject()
                    ? root.getAsJsonObject("pack") : root;
            JsonElement desc = pack.get("description");
            if (desc == null || desc.isJsonNull()) {
                return "";
            }
            if (desc.isJsonPrimitive()) {
                return desc.getAsString().trim();
            }
            if (desc.isJsonObject()) {
                JsonObject obj = desc.getAsJsonObject();
                if (obj.has("text")) {
                    return obj.get("text").getAsString().trim();
                }
                if (obj.has("translate")) {
                    return obj.get("translate").getAsString().trim();
                }
            }
            return desc.toString();
        } catch (RuntimeException e) {
            return "";
        }
    }

    // ==================== 光影 ====================

    private static PackInfo readShaderPack(Path path, boolean directory) {
        String description = "";
        byte[] iconBytes = null;
        if (directory) {
            description = firstParagraph(readDirectoryText(path, "README.md"));
            if (description.isBlank()) {
                description = firstParagraph(readDirectoryText(path, "README.txt"));
            }
            iconBytes = readDirectoryBytes(path, "icon.png", "pack.png");
        } else {
            try (ZipFile zip = new ZipFile(path.toFile())) {
                description = firstParagraph(readText(zip, "README.md"));
                if (description.isBlank()) {
                    description = firstParagraph(readText(zip, "README.txt"));
                }
                iconBytes = readIconBytes(zip, null, "icon.png", "pack.png");
            } catch (IOException | RuntimeException e) {
                // 不是有效 zip
            }
        }
        BufferedImage icon = iconBytes == null ? null : decodeImage(iconBytes);
        return new PackInfo(description, icon);
    }

    /** README 的第一段正文，去掉 Markdown / HTML 标记。 */
    private static String firstParagraph(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder body = new StringBuilder();
        for (String line : text.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                if (body.length() > 0) {
                    break;
                }
                continue;
            }
            if (trimmed.startsWith("#") || trimmed.startsWith("<") || trimmed.startsWith("!")
                    || trimmed.startsWith("---") || trimmed.startsWith("```")) {
                continue;
            }
            body.append(trimmed).append(' ');
            if (body.length() > MAX_DESCRIPTION) {
                break;
            }
        }
        return cleanText(body.toString());
    }

    // ==================== 存档 ====================

    private record WorldInfo(String levelName, BufferedImage icon) {
    }

    private static WorldInfo readWorld(Path dir) {
        String levelName = "";
        BufferedImage icon = null;
        Path level = dir.resolve("level.dat");
        if (Files.isRegularFile(level)) {
            try (InputStream in = Files.newInputStream(level)) {
                levelName = readLevelName(in);
            } catch (IOException | RuntimeException ignored) {
                // 读不到就退回目录名
            }
        }
        Path iconFile = dir.resolve("icon.png");
        if (Files.isRegularFile(iconFile)) {
            try {
                icon = decodeImage(Files.readAllBytes(iconFile));
            } catch (IOException | RuntimeException ignored) {
                // 图标损坏忽略
            }
        }
        return new WorldInfo(levelName == null ? "" : levelName, icon);
    }

    /** 从 level.dat（gzip NBT）里读 LevelName。 */
    private static String readLevelName(InputStream raw) {
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(raw))) {
            int type = in.readUnsignedByte();
            if (type != 10) {
                return "";
            }
            readNbtString(in); // 根名
            String[] found = {""};
            readNbtCompound(in, found);
            return found[0];
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    private static void readNbtCompound(DataInputStream in, String[] found) throws IOException {
        while (true) {
            int type = in.readUnsignedByte();
            if (type == 0) {
                return;
            }
            String name = readNbtString(in);
            if (type == 8) {
                String value = readNbtString(in);
                if ("LevelName".equals(name) && found[0].isEmpty() && !value.isEmpty()) {
                    found[0] = value;
                }
            } else if (type == 10) {
                readNbtCompound(in, found);
            } else {
                skipNbtPayload(in, type);
            }
        }
    }

    private static void skipNbtPayload(DataInputStream in, int type) throws IOException {
        switch (type) {
            case 1 -> in.skipBytes(1);
            case 2 -> in.skipBytes(2);
            case 3 -> in.skipBytes(4);
            case 4 -> in.skipBytes(8);
            case 5 -> in.skipBytes(4);
            case 6 -> in.skipBytes(8);
            case 7 -> in.skipBytes(in.readInt());
            case 8 -> readNbtString(in);
            case 9 -> {
                int elementType = in.readUnsignedByte();
                int length = in.readInt();
                for (int i = 0; i < length; i++) {
                    if (elementType == 10) {
                        readNbtCompound(in, new String[]{""});
                    } else {
                        skipNbtPayload(in, elementType);
                    }
                }
            }
            case 10 -> readNbtCompound(in, new String[]{""});
            case 11 -> in.skipBytes(in.readInt() * 4);
            case 12 -> in.skipBytes(in.readInt() * 8);
            default -> throw new IOException("未知 NBT 类型: " + type);
        }
    }

    private static String readNbtString(DataInputStream in) throws IOException {
        int length = in.readUnsignedShort();
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    // ==================== 公共小工具 ====================

    private static String optString(JsonObject object, String key, String fallback) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
            return fallback;
        }
        JsonElement element = object.get(key);
        if (!element.isJsonPrimitive()) {
            return fallback;
        }
        String value = element.getAsString().trim();
        return value.isEmpty() ? fallback : value;
    }

    /** fabric.mod.json 的 icon 可能是字符串，也可能是 {尺寸: 路径}。 */
    private static String iconPath(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return null;
        }
        try {
            if (element.isJsonPrimitive()) {
                String value = element.getAsString().trim();
                return value.isEmpty() ? null : value;
            }
            if (element.isJsonObject()) {
                String best = null;
                for (var entry : element.getAsJsonObject().entrySet()) {
                    if (entry.getValue().isJsonPrimitive()) {
                        String value = entry.getValue().getAsString().trim();
                        if (!value.isEmpty()) {
                            best = value;
                        }
                    }
                }
                return best;
            }
        } catch (RuntimeException ignored) {
            // 格式不对当没有
        }
        return null;
    }

    /** 从 zip 里读一个文本文件；不存在返回 null。 */
    private static String readText(ZipFile zip, String name) {
        ZipEntry entry = findEntry(zip, name);
        if (entry == null) {
            return null;
        }
        try (InputStream in = zip.getInputStream(entry)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static ZipEntry findEntry(ZipFile zip, String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        ZipEntry exact = zip.getEntry(name);
        if (exact != null && !exact.isDirectory()) {
            return exact;
        }
        String normalized = name.replace('\\', '/');
        if (!normalized.equals(name)) {
            ZipEntry alt = zip.getEntry(normalized);
            if (alt != null && !alt.isDirectory()) {
                return alt;
            }
        }
        String lower = normalized.toLowerCase(Locale.ROOT);
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (!entry.isDirectory()
                    && entry.getName().toLowerCase(Locale.ROOT).equals(lower)) {
                return entry;
            }
        }
        return null;
    }

    /** 按候选顺序找图标并读成字节；优先用元数据指定的路径。 */
    private static byte[] readIconBytes(ZipFile zip, String preferred, String... fallbacks) {
        String[] candidates = new String[fallbacks.length + (preferred == null ? 0 : 1)];
        int index = 0;
        if (preferred != null && !preferred.isBlank()) {
            candidates[index++] = preferred;
        }
        for (String fallback : fallbacks) {
            candidates[index++] = fallback;
        }
        for (String candidate : candidates) {
            ZipEntry entry = findEntry(zip, candidate);
            if (entry == null && preferred != null && candidate.equals(preferred)) {
                // 元数据写的路径可能带子目录前缀不同，兜底按文件名再找一次
                entry = findEntryByFileName(zip, preferred);
            }
            if (entry != null) {
                try (InputStream in = zip.getInputStream(entry)) {
                    return in.readAllBytes();
                } catch (IOException | RuntimeException ignored) {
                    // 换下一个候选
                }
            }
        }
        return null;
    }

    private static ZipEntry findEntryByFileName(ZipFile zip, String name) {
        String lower = Path.of(name).getFileName().toString().toLowerCase(Locale.ROOT);
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (!entry.isDirectory()
                    && Path.of(entry.getName()).getFileName().toString()
                    .toLowerCase(Locale.ROOT).equals(lower)) {
                return entry;
            }
        }
        return null;
    }

    private static byte[] readDirectoryBytes(Path dir, String... names) {
        for (String name : names) {
            Path file = dir.resolve(name);
            if (Files.isRegularFile(file)) {
                try {
                    return Files.readAllBytes(file);
                } catch (IOException ignored) {
                    // 换下一个候选
                }
            }
        }
        return null;
    }

    private static String readDirectoryText(Path dir, String name) {
        Path file = dir.resolve(name);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** 超过上限时按比例缩小，减少常驻内存。 */
    private static BufferedImage shrink(BufferedImage source, int max) {
        if (source == null) {
            return null;
        }
        int width = source.getWidth();
        int height = source.getHeight();
        if (width <= max && height <= max) {
            return source;
        }
        double scale = Math.min((double) max / width, (double) max / height);
        int targetWidth = Math.max(1, (int) Math.round(width * scale));
        int targetHeight = Math.max(1, (int) Math.round(height * scale));
        BufferedImage scaled = new BufferedImage(targetWidth, targetHeight,
                BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = scaled.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING,
                java.awt.RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        g.dispose();
        return scaled;
    }

    private static BufferedImage decodeImage(byte[] bytes) {
        return Images.decode(bytes);
    }

    /** 把多行简介压成一行并截断，供列表显示。 */
    private static String cleanText(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replaceAll("<[^>]+>", " ")
                .replaceAll("[#*`>]", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (text.length() > MAX_DESCRIPTION) {
            text = text.substring(0, MAX_DESCRIPTION) + "...";
        }
        return text;
    }

    // ==================== 展示 ====================

    /** 中文名优先，没有就用原名。 */
    public String displayTitle() {
        return titleZh == null || titleZh.isBlank() ? name : titleZh;
    }

    /** 中文名与原名不同时，原名为副标题。 */
    public String altTitle() {
        if (titleZh == null || titleZh.isBlank()) {
            return "";
        }
        return titleZh.equalsIgnoreCase(name) ? "" : name;
    }

    /** 中文简介优先。 */
    public String displayDescription() {
        return descriptionZh == null || descriptionZh.isBlank() ? description : descriptionZh;
    }

    /** 列表里的一行简介。 */
    public String shortDescription() {
        String source = cleanText(displayDescription());
        return source.isEmpty() ? "暂无简介" : source;
    }
}
