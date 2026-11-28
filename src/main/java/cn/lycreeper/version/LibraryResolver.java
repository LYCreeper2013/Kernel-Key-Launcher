package cn.lycreeper.version;

import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.net.Http;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 解析版本 JSON 的 libraries，算清要下载什么、classpath 放什么、要解压哪些原生 jar。
 */
public final class LibraryResolver {

    /** 要解压到 natives 目录的原生 jar */
    public record NativeJar(VersionJson.Library library, VersionJson.Artifact artifact, String classifier) {
    }

    /** 依赖解析结果。 */
    public static final class Plan {

        /** 缺失或校验不过、需要下载的文件。 */
        public final List<Http.DownloadRequest> downloads;
        /** 要加进 -cp 的 jar，顺序跟版本 JSON 一样。 */
        public final List<Path> classpath;
        /** 需要解压的原生 jar。 */
        public final List<NativeJar> natives;
        /** 没下载地址、本地也没有的库，只能提示用户。 */
        public final List<String> unresolvable;

        Plan(List<Http.DownloadRequest> downloads, List<Path> classpath,
             List<NativeJar> natives, List<String> unresolvable) {
            this.downloads = downloads;
            this.classpath = classpath;
            this.natives = natives;
            this.unresolvable = unresolvable;
        }

        public boolean isComplete() {
            return unresolvable.isEmpty() && downloads.isEmpty();
        }
    }

    private LibraryResolver() {
    }

    public static Plan plan(VersionJson version, Path gameDir, Map<String, Boolean> features,
                            boolean verifyHashes) {
        Path librariesDir = LauncherPaths.librariesDir(gameDir);
        List<Http.DownloadRequest> downloads = new ArrayList<>();
        List<Path> classpath = new ArrayList<>();
        List<NativeJar> natives = new ArrayList<>();
        List<String> unresolvable = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (VersionJson.Library library : version.librariesOrEmpty()) {
            if (library == null || library.name == null) {
                continue;
            }
            if (!seen.add(library.name)) {
                continue;
            }
            if (!RuleEvaluator.isAllowed(library.rules, features)) {
                continue;
            }
            // Forge 旧元数据：clientreq=false 就跳过
            if (Boolean.FALSE.equals(library.clientreq)) {
                continue;
            }

            if (isPureNative(library)) {
                String nativeClass = nativeClassifier(library);
                if (!RuleEvaluator.isLocalArch(nativeClass)) {
                    // 不是本机架构的原生库，跳过
                    continue;
                }
                VersionJson.Artifact nativeArtifact = artifactFor(library, nativeClass);
                if (nativeArtifact == null) {
                    continue;
                }
                boolean ready = register(downloads, unresolvable, nativeArtifact, librariesDir,
                        library.name, verifyHashes);
                natives.add(new NativeJar(library, nativeArtifact, nativeClass));
                // 1.19+ 原生库从 classpath 加载，也要进 -cp
                if (nativeArtifact.path != null) {
                    Path nativeJarPath = librariesDir.resolve(nativeArtifact.path);
                    if (ready || Files.isRegularFile(nativeJarPath)) {
                        classpath.add(nativeJarPath);
                    }
                }
                continue;
            }

            VersionJson.Artifact artifact = artifactFor(library, null);
            if (artifact == null || artifact.path == null) {
                unresolvable.add(library.name);
                continue;
            }
            Path jarPath = librariesDir.resolve(artifact.path);
            boolean queued = register(downloads, unresolvable, artifact, librariesDir, library.name, verifyHashes);
            if (queued || Files.isRegularFile(jarPath)) {
                classpath.add(jarPath);
            }

            // 旧格式，主 jar 之外还带 natives 分类器
            String classifier = nativeClassifier(library);
            if (classifier != null && library.natives != null && !library.natives.isEmpty()) {
                VersionJson.Artifact nativeArtifact = artifactFor(library, classifier);
                if (nativeArtifact != null) {
                    register(downloads, unresolvable, nativeArtifact, librariesDir, library.name, verifyHashes);
                    natives.add(new NativeJar(library, nativeArtifact, classifier));
                }
            }
        }
        return new Plan(downloads, classpath, natives, unresolvable);
    }

    /**
     * 记一个待下载文件。
     * @return true 表示已进下载队列或本地校验过了
     */
    private static boolean register(List<Http.DownloadRequest> downloads, List<String> unresolvable,
                                    VersionJson.Artifact artifact, Path librariesDir,
                                    String owner, boolean verifyHashes) {
        if (artifact == null || artifact.path == null) {
            unresolvable.add(owner);
            return false;
        }
        Path target = librariesDir.resolve(artifact.path);
        if (Files.isRegularFile(target)) {
            boolean ok = !verifyHashes || !hasHash(artifact) || Http.sha1Matches(target, artifact.sha1);
            if (ok) {
                return true;
            }
        }
        if (!artifact.isUsable()) {
            unresolvable.add(owner + "（缺少下载地址）");
            return false;
        }
        downloads.add(new Http.DownloadRequest(artifact.url, target, artifact.sha1, artifact.size));
        return true;
    }

    private static boolean hasHash(VersionJson.Artifact artifact) {
        return artifact.sha1 != null && !artifact.sha1.isBlank();
    }

    /** 新版格式，名字带 natives-* 分类器的独立原生库 */
    public static boolean isPureNative(VersionJson.Library library) {
        String classifier = library.classifier();
        if (classifier != null && classifier.startsWith("natives")) {
            return true;
        }
        boolean hasNativesMap = library.natives != null && !library.natives.isEmpty();
        return !hasNativesMap && library.extract != null;
    }

    /**
     * 当前系统上这个库用的原生分类器。
     * @return 分类器名，不是原生库返回 null
     */
    public static String nativeClassifier(VersionJson.Library library) {
        if (library.natives != null && !library.natives.isEmpty()) {
            String classifier = library.natives.get(RuleEvaluator.osName());
            if (classifier == null) {
                return null;
            }
            return classifier.replace("${arch}", RuleEvaluator.archBits());
        }
        String classifier = library.classifier();
        if (classifier != null && classifier.startsWith("natives")) {
            return classifier;
        }
        return null;
    }

    /** 取库的下载信息。JSON 里没给 downloads 就按 maven 坐标拼一份。 */
    public static VersionJson.Artifact artifactFor(VersionJson.Library library, String classifierOverride) {
        if (library == null) {
            return null;
        }
        if (library.downloads != null) {
            if (classifierOverride == null) {
                if (library.downloads.artifact != null && library.downloads.artifact.isUsable()) {
                    return library.downloads.artifact;
                }
                if (isPureNative(library) && library.downloads.artifact != null) {
                    return library.downloads.artifact;
                }
            } else if (library.downloads.classifiers != null) {
                VersionJson.Artifact classifier = library.downloads.classifiers.get(classifierOverride);
                if (classifier != null && classifier.isUsable()) {
                    return classifier;
                }
            }
        }

        String path = mavenPath(library, classifierOverride);
        if (path == null) {
            return null;
        }
        VersionJson.Artifact synthesized = new VersionJson.Artifact();
        synthesized.path = path;
        synthesized.url = library.repository() + path;
        if (library.downloads != null) {
            VersionJson.Artifact base = library.downloads.artifact;
            if (base != null && classifierOverride == null) {
                synthesized.sha1 = base.sha1;
                synthesized.size = base.size;
            }
        }
        return synthesized;
    }

    /** 按 maven 坐标拼相对路径，可以换分类器。 */
    public static String mavenPath(VersionJson.Library library, String classifierOverride) {
        String[] parts = library.name.split(":");
        if (parts.length < 3) {
            return null;
        }
        String group = parts[0].replace('.', '/');
        String artifactId = parts[1];
        String version = parts[2];
        String classifier = classifierOverride;
        String extension = "jar";
        int at = version.indexOf('@');
        if (at >= 0) {
            extension = version.substring(at + 1);
            version = version.substring(0, at);
        }
        if (classifier == null && parts.length >= 4) {
            classifier = parts[3];
        }
        if (classifier != null) {
            int classifierAt = classifier.indexOf('@');
            if (classifierAt >= 0) {
                extension = classifier.substring(classifierAt + 1);
                classifier = classifier.substring(0, classifierAt);
            }
            if (classifier.isEmpty()) {
                classifier = null;
            }
        }
        StringBuilder file = new StringBuilder(artifactId).append('-').append(version);
        if (classifier != null) {
            file.append('-').append(classifier);
        }
        file.append('.').append(extension);
        return group + "/" + artifactId + "/" + version + "/" + file;
    }

    /** 把 classpath 拼成启动参数要的样子。 */
    public static String toClasspathString(List<Path> classpath) {
        StringBuilder sb = new StringBuilder();
        for (Path path : classpath) {
            if (sb.length() > 0) {
                sb.append(java.io.File.pathSeparatorChar);
            }
            sb.append(path.toAbsolutePath());
        }
        return sb.toString();
    }
}
