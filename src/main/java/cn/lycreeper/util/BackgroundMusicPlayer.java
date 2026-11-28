package cn.lycreeper.util;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.UnsupportedAudioFileException;
import javax.sound.sampled.spi.AudioFileReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * 背景音乐播放器。
 *
 * <p>走 JDK 自带的 javax.sound：wav / au / aiff 原生支持，
 * mp3 靠 mp3spi + jlayer 两个库（已打进胖 jar）注册解码器。
 * 播放失败不抛给界面，返回 false，失败原因放在 {@link #lastError()} 里。</p>
 */
public final class BackgroundMusicPlayer {

    private static final String[] EXTENSIONS = {".wav", ".au", ".aiff", ".aif", ".mp3"};

    private static Clip clip;
    private static FloatControl gain;
    private static Path current;
    private static String lastError = "";

    private BackgroundMusicPlayer() {
    }

    /** 这个后缀能不能播；mp3 要看解码库在不在 */
    public static boolean isSupported(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String name = path.toLowerCase(Locale.ROOT);
        boolean known = false;
        for (String ext : EXTENSIONS) {
            if (name.endsWith(ext)) {
                known = true;
                break;
            }
        }
        if (!known) {
            return false;
        }
        if (name.endsWith(".mp3")) {
            return hasMp3Decoder();
        }
        return true;
    }

    /**
     * mp3 解码器是否已注册。
     *
     * <p>不能用 {@code AudioSystem.getAudioFileTypes()} 判断：mp3spi 解得出音频流，
     * 但它报的文件类型不在那个列表里。这里直接扫 SPI 的实现类，
     * 另外再兜底试一下常见类名。</p>
     */
    public static boolean hasMp3Decoder() {
        try {
            for (AudioFileReader reader
                    : java.util.ServiceLoader.load(AudioFileReader.class)) {
                String name = reader.getClass().getName().toLowerCase(Locale.ROOT);
                if (name.contains("mpeg") || name.contains("mp3")) {
                    return true;
                }
            }
        } catch (RuntimeException | LinkageError ignored) {
            // 继续用下面的类名检查
        }
        for (String className : new String[]{
                "javazoom.spi.mpeg.sampled.file.MpegAudioFileReader",
                "javazoom.jl.player.Player"}) {
            try {
                Class.forName(className);
                return true;
            } catch (ClassNotFoundException | LinkageError ignored) {
                // 试下一个
            }
        }
        return false;
    }

    /** 最近一次播放失败的原因，成功时清空 */
    public static synchronized String lastError() {
        return lastError == null ? "" : lastError;
    }

    /** 当前支持的格式说明，用于设置页提示 */
    public static String supportedSummary() {
        return hasMp3Decoder() ? "wav / au / aiff / mp3" : "wav / au / aiff（mp3 解码库没加载到）";
    }

    /** 开始播放；volumn 0~100，loop 是否循环 */
    public static synchronized boolean play(String path, int volume, boolean loop) {
        stop();
        lastError = "";
        if (!isSupported(path)) {
            lastError = path != null && path.toLowerCase(Locale.ROOT).endsWith(".mp3")
                    ? "没有 mp3 解码库" : "不支持的音频格式";
            return false;
        }
        Path file;
        try {
            file = Path.of(path);
        } catch (RuntimeException e) {
            lastError = "路径不对";
            return false;
        }
        if (!Files.isRegularFile(file)) {
            lastError = "文件不存在";
            return false;
        }
        try {
            AudioInputStream raw = AudioSystem.getAudioInputStream(file.toFile());
            // mp3 解出来的格式 frameSize 是 NOT_SPECIFIED，Clip 不接受，
            // 先转成 16 位 PCM 再开
            AudioInputStream pcm = toPcm(raw);
            Clip newClip = AudioSystem.getClip();
            newClip.open(pcm);
            clip = newClip;
            current = file;
            applyVolume(volume);
            if (loop) {
                newClip.loop(Clip.LOOP_CONTINUOUSLY);
            } else {
                newClip.start();
            }
            return true;
        } catch (Exception e) {
            lastError = describe(e);
            stop();
            return false;
        }
    }

    /** 非 PCM 的流转成 16 位 PCM；本来就是 PCM 的原样返回 */
    private static AudioInputStream toPcm(AudioInputStream raw) throws Exception {
        AudioFormat format = raw.getFormat();
        if (AudioFormat.Encoding.PCM_SIGNED.equals(format.getEncoding())
                || AudioFormat.Encoding.PCM_UNSIGNED.equals(format.getEncoding())) {
            return raw;
        }
        AudioFormat target = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED,
                format.getSampleRate(),
                16,
                format.getChannels(),
                format.getChannels() * 2,
                format.getSampleRate(),
                false);
        return AudioSystem.getAudioInputStream(target, raw);
    }

    /** 把异常翻译成人话，设置页直接显示 */
    private static String describe(Exception e) {
        String message = e.getMessage() == null ? "" : e.getMessage();
        String lower = message.toLowerCase(Locale.ROOT);
        if (lower.contains("invalid frame size") || lower.contains("not_specified")) {
            return "音频格式转换失败";
        }
        if (lower.contains("line") || lower.contains("mixer") || lower.contains("audio device")) {
            return "没有可用的音频输出设备";
        }
        if (e instanceof UnsupportedAudioFileException) {
            return "无法解码这个音频文件";
        }
        return e.getClass().getSimpleName() + (message.isBlank() ? "" : ": " + message);
    }

    /** 停止并释放 */
    public static synchronized void stop() {
        if (clip != null) {
            try {
                clip.stop();
                clip.close();
            } catch (RuntimeException ignored) {
                // 关掉失败也无所谓
            }
        }
        clip = null;
        gain = null;
        current = null;
    }

    public static synchronized boolean isPlaying() {
        return clip != null && clip.isRunning();
    }

    public static synchronized String currentFile() {
        return current == null ? "" : current.toString();
    }

    /** 音量 0~100，没在播放时也能调，下次播放生效 */
    public static synchronized void setVolume(int volume) {
        applyVolume(volume);
    }

    private static void applyVolume(int volume) {
        if (clip == null) {
            return;
        }
        try {
            if (gain == null) {
                if (!clip.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                    return;
                }
                gain = (FloatControl) clip.getControl(FloatControl.Type.MASTER_GAIN);
            }
            int v = Math.max(0, Math.min(100, volume));
            if (v == 0) {
                gain.setValue(gain.getMinimum());
                return;
            }
            float db = (float) (20 * Math.log10(v / 100.0));
            db = Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), db));
            gain.setValue(db);
        } catch (RuntimeException ignored) {
            // 某些声卡没有 MASTER_GAIN，静默跳过
        }
    }
}