package cn.lycreeper.util;

import cn.lycreeper.core.LauncherPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Kernel 素材目录：KKMCL.exe 同级的 Kernel 文件夹，放背景图、背景音乐和自定义主页。
 *
 * <p>配置里存的是文件名（相对 Kernel），这样整个启动器搬目录也能用；
 * 老版本存的绝对路径仍然认。</p>
 */
public final class KernelAssets {

    private static final String[] IMAGE_EXT = {"png", "jpg", "jpeg", "bmp", "gif"};
    private static final String[] AUDIO_EXT = {"wav", "au", "aiff", "aif", "mp3"};
    private static final String[] LAYOUT_EXT = {"xaml", "xml"};

    private static final String README_NAME = "说明.txt";
    private static final String SAMPLE_HOME = "home.xaml";

    private KernelAssets() {
    }

    /** Kernel 目录，不存在就建 */
    public static Path dir() {
        Path dir = LauncherPaths.kernelDir();
        try {
            Files.createDirectories(dir);
        } catch (IOException ignored) {
            // 建不出来后面读列都会返回空，不额外报错
        }
        return dir;
    }

    /** 首次运行铺一份示例布局和说明，已存在的不覆盖 */
    public static void ensure() {
        Path dir = dir();
        Path readme = dir.resolve(README_NAME);
        if (!Files.exists(readme)) {
            try {
                Files.writeString(readme, """
                        Kernel 文件夹
                        =============
                        背景图、背景音乐、自定义主页都放这里，设置页里能直接选到。

                        背景图：png / jpg / bmp / gif
                        音乐  ：wav / au / aiff / mp3
                        主页  ：xaml / xml，示例见 home.xaml
                        联机  ：陶瓦由联机页自动下载到 terracotta 子目录，不用手动放

                        子文件夹会被忽略，放在这一层就好。
                        """, StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                // 写不了就算了
            }
        }
        Path home = dir.resolve(SAMPLE_HOME);
        if (!Files.exists(home)) {
            try {
                Files.writeString(home, sampleHomeText(), StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                // 同上
            }
        }
    }

    /** 默认的自定义主页示例 */
    public static String sampleHomeText() {
        return """
                <!-- KKMCL 自定义主页示例，改完保存再点「重新加载」 -->
                <!--
                  可用标签：
                  布局 panel / column / row / card / center / space / divider
                  文字 text / heading / subtitle / code / quote / html / pill / kbd
                  媒体 image / imageUrl / avatar / icon
                  交互 button / link / action / input / checkbox / combo / progress / log
                  数据 clock / memory / version
                -->
                <panel padding="2">

                  <row>
                    <heading size="20">欢迎回来</heading>
                    <space width="1"/>
                    <pill color="#374151" fill="#E5E7EB">KKMCL</pill>
                  </row>
                  <space height="4"/>
                  <subtitle>右栏内容由这份布局决定，放自己想要的卡片就行</subtitle>
                  <space height="10"/>
                  <divider/>
                  <space height="10"/>

                  <card>
                    <text bold="true" size="14">快捷入口</text>
                    <space height="6"/>
                    <row>
                      <button text="Modrinth" href="https://modrinth.com"/>
                      <space width="1"/>
                      <button text="项目主页" href="https://github.com/LYCreeper2013/Kernel-Key-Launcher"/>
                      <space width="1"/>
                      <button text="问题反馈" href="https://github.com/LYCreeper2013/Kernel-Key-Launcher/issues"/>
                    </row>
                    <space height="4"/>
                    <row>
                      <action do="settings" text="打开设置"/>
                      <space width="1"/>
                      <action do="download" text="去下载"/>
                      <space width="1"/>
                      <action do="folder" text="打开 Kernel"/>
                    </row>
                  </card>

                  <space height="10"/>

                  <card>
                    <text bold="true" size="14">运行状态</text>
                    <space height="6"/>
                    <row>
                      <clock/>
                      <space width="2"/>
                      <memory/>
                      <space width="2"/>
                      <version/>
                    </row>
                    <space height="8"/>
                    <text size="12">界面缩放</text>
                    <progress value="60"/>
                  </card>

                  <space height="10"/>

                  <card>
                    <text bold="true" size="14">小部件</text>
                    <space height="6"/>
                    <row>
                      <icon glyph="gear" size="16"/>
                      <space width="1"/>
                      <text size="12">齿轮</text>
                      <space width="2"/>
                      <icon glyph="download" size="16"/>
                      <space width="1"/>
                      <text size="12">下载</text>
                      <space width="2"/>
                      <kbd>Ctrl</kbd>
                      <space width="1"/>
                      <kbd>Enter</kbd>
                    </row>
                    <space height="6"/>
                    <quote>日志里的错误会直接显示在下面，方便对照</quote>
                    <space height="6"/>
                    <checkbox bind="showGameLog">把游戏日志同步到日志区</checkbox>
                    <space height="4"/>
                    <row>
                      <text size="12">离线玩家名</text>
                      <space width="2"/>
                      <input bind="offlineUsername" hint="写一个名字"/>
                    </row>
                    <space height="4"/>
                    <row>
                      <text size="12">收藏的版本</text>
                      <space width="2"/>
                      <combo items="最新正式版,最新快照,指定版本" selected="最新正式版"/>
                    </row>
                  </card>

                  <space height="10"/>
                  <divider/>
                  <space height="10"/>

                  <!-- 本地图片示例：把文件放进 Kernel 再取消注释 -->
                  <!-- <image src="logo.png" width="120" height="120"/> -->
                  <!-- 玩家头像：写 uuid 或名字 -->
                  <!-- <avatar uuid="Notch" size="48"/> -->

                  <log/>
                </panel>
                """;
    }

    /** Kernel 里的图片，按名字排序 */
    public static List<Path> images() {
        return list(IMAGE_EXT);
    }

    public static List<Path> musicFiles() {
        return list(AUDIO_EXT);
    }

    public static List<Path> layouts() {
        return list(LAYOUT_EXT);
    }

    /** 按扩展名筛文件，只取 Kernel 这一层，跳过子目录 */
    public static List<Path> list(String... extensions) {
        Path dir = dir();
        List<Path> result = new ArrayList<>();
        try (var stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> matches(path, extensions))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .forEach(result::add);
        } catch (IOException ignored) {
            return result;
        }
        return result;
    }

    private static boolean matches(Path path, String[] extensions) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        for (String ext : extensions) {
            if (name.endsWith("." + ext)) {
                return true;
            }
        }
        return false;
    }

    /** 配置里的值转成绝对路径；空串返回 null，绝对路径原样返回 */
    public static Path resolve(String stored) {
        if (stored == null || stored.isBlank()) {
            return null;
        }
        try {
            Path path = Path.of(stored);
            return path.isAbsolute() ? path : dir().resolve(stored);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 绝对路径压成相对 Kernel 的文件名，方便搬目录 */
    public static String store(Path file) {
        if (file == null) {
            return "";
        }
        Path absolute = file.toAbsolutePath().normalize();
        Path base = dir().toAbsolutePath().normalize();
        if (absolute.startsWith(base)) {
            return base.relativize(absolute).toString();
        }
        return absolute.toString();
    }

    /** 把外部文件复制进 Kernel，返回配置里该存的值 */
    public static String importFile(Path source) throws IOException {
        Path target = dir().resolve(source.getFileName().toString());
        Files.createDirectories(target.getParent());
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
        return store(target);
    }

    /**
     * 把老配置里的绝对路径搬进 Kernel，改存文件名。
     *
     * <p>上一版是随便选路径，现在统一收进 Kernel；搬不动（文件不在了、类型不对）
     * 就保留原值，不至于把用户设置清空。</p>
     *
     * @return 配置有没有被改过
     */
    public static boolean migrateConfig() {
        cn.lycreeper.core.LauncherConfig config = cn.lycreeper.core.LauncherConfig.get();
        boolean changed = false;

        String image = migratePath(config.getBackgroundImage(), IMAGE_EXT);
        if (!image.equals(config.getBackgroundImage())) {
            config.setBackgroundImage(image);
            changed = true;
        }
        String music = migratePath(config.getBackgroundMusic(), AUDIO_EXT);
        if (!music.equals(config.getBackgroundMusic())) {
            config.setBackgroundMusic(music);
            changed = true;
        }
        String home = migratePath(config.getCustomHomeXaml(), LAYOUT_EXT);
        if (!home.equals(config.getCustomHomeXaml())) {
            config.setCustomHomeXaml(home);
            changed = true;
        }
        if (changed) {
            try {
                config.save();
            } catch (RuntimeException ignored) {
                // 存不了也不影响本次运行
            }
        }
        return changed;
    }

    private static String migratePath(String stored, String[] extensions) {
        if (stored == null || stored.isBlank()) {
            return "";
        }
        Path raw;
        try {
            raw = Path.of(stored);
        } catch (RuntimeException e) {
            return "";
        }
        if (!raw.isAbsolute()) {
            return stored;
        }
        if (!Files.isRegularFile(raw) || !matches(raw, extensions)) {
            return stored;
        }
        try {
            return importFile(raw);
        } catch (IOException e) {
            return stored;
        }
    }
}