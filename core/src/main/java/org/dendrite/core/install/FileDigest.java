package org.dendrite.core.install;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 文件摘要（SHA-256 / SHA-1）与外部期望值的规整。
 *
 * <p>为什么单独抽一个类：GitHub Releases 的资产校验值放在 API 的 {@code assets[].digest}
 * 里，形如 {@code sha256:<64 位十六进制>}；而 maven 生态惯用 {@code .sha1} 旁文件。
 * 这两种"期望值"都必须先在**下载之前**解析成规范形式，下载后本地计算再比对。
 * 把解析和计算放在一处，可以避免某个调用点顺手写成"下载完自己算一遍哈希就当校验过了"。
 *
 * <p>硬规矩：这里的 {@code expected*} 参数永远来自**外部权威来源**
 * （GitHub API 的 digest / 官方清单 / maven 旁文件），绝不接受本地下载结果自证。
 */
public final class FileDigest {

    /** GitHub digest 字段的前缀写法。 */
    private static final String GITHUB_SHA256_PREFIX = "sha256:";

    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Pattern SHA1 = Pattern.compile("[0-9a-fA-F]{40}");

    private FileDigest() {
    }

    /**
     * 解析 GitHub 资产的 {@code digest} 字段。
     *
     * <p>只认 {@code sha256:...}：GitHub 以后可能加别的算法，这里宁可返回空串让调用方
     * 明确"没有可用校验值"，也不要把一个不认识的算法当成"已校验"。
     *
     * @param digest API 原始值（可能是 {@code null}、空串或其它算法）
     * @return 64 位小写十六进制；无法用作校验时返回空串
     */
    public static String parseGithubSha256(String digest) {
        if (digest == null) {
            return "";
        }
        String value = digest.trim();
        if (value.isEmpty()) {
            return "";
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (!lower.startsWith(GITHUB_SHA256_PREFIX)) {
            return "";
        }
        return parseSha256(lower.substring(GITHUB_SHA256_PREFIX.length()));
    }

    /**
     * 解析一段裸 SHA-256 文本（允许首尾空白、大写）。
     *
     * @return 64 位小写十六进制；不是合法 SHA-256 时返回空串
     */
    public static String parseSha256(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        return SHA256.matcher(value).matches() ? value.toLowerCase(Locale.ROOT) : "";
    }

    /** 同上，SHA-1 版本（maven 旁文件常用）。 */
    public static String parseSha1(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        return SHA1.matcher(value).matches() ? value.toLowerCase(Locale.ROOT) : "";
    }

    /**
     * 从 maven {@code .sha1} 旁文件正文里抠出哈希。
     *
     * <p>旁文件格式不统一：有的是裸哈希，有的是"{@code <hash>  <文件名>}"（{@code sha1sum} 输出）。
     * 这里只取正文里第一个 40 位十六进制串，其余一律忽略；正文完全不含哈希时返回空串。
     */
    public static String parseSha1Sidecar(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        Matcher matcher = SHA1.matcher(text);
        if (!matcher.find()) {
            return "";
        }
        return matcher.group().toLowerCase(Locale.ROOT);
    }

    /** 计算文件的 SHA-256（小写十六进制）。 */
    public static String sha256(Path file) throws IOException {
        return hex(digest(file, "SHA-256"));
    }

    /** 计算文件的 SHA-1（小写十六进制）。 */
    public static String sha1(Path file) throws IOException {
        return hex(digest(file, "SHA-1"));
    }

    /**
     * 校验文件的 SHA-256 是否等于**外部给出的**期望值。
     *
     * @param expected 期望值（必须非空；空值意味着"没有可信校验值"，调用方应拒绝安装）
     * @throws IllegalArgumentException 期望值不是合法 SHA-256
     */
    public static boolean matchesSha256(Path file, String expected) throws IOException {
        String normalized = parseSha256(expected);
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("期望 SHA-256 不是 64 位十六进制：" + expected);
        }
        return normalized.equals(sha256(file));
    }

    private static byte[] digest(Path file, String algorithm) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("JVM 不支持算法 " + algorithm, e);
        }
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                md.update(buffer, 0, read);
            }
        }
        return md.digest();
    }

    private static String hex(byte[] bytes) {
        return HexFormat.of().formatHex(bytes);
    }
}
