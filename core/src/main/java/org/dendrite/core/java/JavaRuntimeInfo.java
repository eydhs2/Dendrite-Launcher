package org.dendrite.core.java;

import org.dendrite.proto.v1.JavaArch;
import org.dendrite.proto.v1.JavaDiscoverySource;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 一个被探测到的 Java 运行时。
 *
 * @param executable   java / java.exe 的绝对路径
 * @param home         JAVA_HOME 等价目录
 * @param vendor       发行商（Oracle / Eclipse Adoptium / Microsoft / Azul / OpenJ9 …）
 * @param versionString 完整版本串，如 {@code 21.0.10+8-LTS-217}
 * @param majorVersion 主版本号，21 / 17 / 8
 * @param arch         架构
 * @param is64Bit      是否 64 位
 * @param source       发现来源
 * @param features     特性标记（openj9 / ea / debug …）
 * @param probeMillis  探测耗时
 */
public record JavaRuntimeInfo(
        Path executable,
        Path home,
        String vendor,
        String versionString,
        int majorVersion,
        JavaArch arch,
        boolean is64Bit,
        JavaDiscoverySource source,
        List<String> features,
        long probeMillis) {

    private static final Pattern VERSION_QUOTED = Pattern.compile("version\\s+\"([^\"]+)\"");
    private static final Pattern VERSION_BARE = Pattern.compile("(?:openjdk|java)\\s+([0-9][0-9._+\\-a-zA-Z]*)");

    /**
     * 解析 {@code java -version} 的输出。
     *
     * <p>典型输出（注意 JDK 8 的版本串带 {@code 1.} 前缀）：
     * <pre>
     * openjdk version "21.0.10" 2026-01-20 LTS
     * OpenJDK Runtime Environment Temurin-21.0.10+8 (build 21.0.10+8-LTS)
     * OpenJDK 64-Bit Server VM Temurin-21.0.10+8 (build ..., mixed mode, sharing)
     * </pre>
     *
     * @param output {@code java -version} 的 stderr 文本
     * @return 解析结果；完全无法识别时返回 {@code null}
     */
    public static ParsedVersion parseVersionOutput(String output) {
        if (output == null || output.isBlank()) {
            return null;
        }
        String text = output.replace("\r\n", "\n");

        String versionString = null;
        Matcher quoted = VERSION_QUOTED.matcher(text);
        if (quoted.find()) {
            versionString = quoted.group(1).trim();
        } else {
            Matcher bare = VERSION_BARE.matcher(text.toLowerCase(Locale.ROOT));
            if (bare.find()) {
                versionString = bare.group(1).trim();
            }
        }
        if (versionString == null) {
            return null;
        }

        int major = parseMajor(versionString);
        if (major <= 0) {
            return null;
        }

        String lower = text.toLowerCase(Locale.ROOT);

        // 架构：优先看明确的架构字样，其次看 64-Bit 标记
        JavaArch arch;
        if (lower.contains("aarch64") || lower.contains("arm64")) {
            arch = JavaArch.JAVA_ARCH_AARCH64;
        } else if (lower.contains("x86_64") || lower.contains("amd64") || lower.contains("64-bit")) {
            arch = JavaArch.JAVA_ARCH_X86_64;
        } else if (lower.contains("32-bit") || lower.contains("i386") || lower.contains("i686")) {
            arch = JavaArch.JAVA_ARCH_X86;
        } else {
            arch = JavaArch.JAVA_ARCH_UNSPECIFIED;
        }
        boolean is64Bit = arch == JavaArch.JAVA_ARCH_X86_64 || arch == JavaArch.JAVA_ARCH_AARCH64;

        String vendor = detectVendor(lower);
        java.util.List<String> features = new java.util.ArrayList<>(3);
        if (lower.contains("openj9") || lower.contains("ibm j9") || lower.contains(".j9vm")) {
            features.add("openj9");
        }
        if (lower.contains("early-access") || lower.contains("-ea")) {
            features.add("ea");
        }
        if (!lower.contains("server vm")) {
            features.add("client_vm");
        }

        return new ParsedVersion(versionString, major, vendor, arch, is64Bit, List.copyOf(features));
    }

    /**
     * 从版本串推导主版本号。
     * <ul>
     *   <li>{@code 1.8.0_402} → 8（旧式命名）</li>
     *   <li>{@code 21.0.10} → 21</li>
     *   <li>{@code 17} → 17</li>
     * </ul>
     */
    public static int parseMajor(String versionString) {
        if (versionString == null || versionString.isBlank()) {
            return -1;
        }
        String value = versionString.trim();
        // 允许 "1.8.0_402" / "1.7" 这类
        if (value.startsWith("1.")) {
            String rest = value.substring(2);
            int end = 0;
            while (end < rest.length() && Character.isDigit(rest.charAt(end))) {
                end++;
            }
            if (end == 0) {
                return -1;
            }
            return Integer.parseInt(rest.substring(0, end));
        }
        int end = 0;
        while (end < value.length() && Character.isDigit(value.charAt(end))) {
            end++;
        }
        if (end == 0) {
            return -1;
        }
        try {
            return Integer.parseInt(value.substring(0, end));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String detectVendor(String lower) {
        if (lower.contains("temurin") || lower.contains("adoptium") || lower.contains("adoptopenjdk")) {
            return "Eclipse Adoptium";
        }
        if (lower.contains("zulu") || lower.contains("azul")) {
            return "Azul Zulu";
        }
        if (lower.contains("microsoft")) {
            return "Microsoft";
        }
        if (lower.contains("corretto") || lower.contains("amazon")) {
            return "Amazon Corretto";
        }
        if (lower.contains("liberica") || lower.contains("bellsoft")) {
            return "BellSoft Liberica";
        }
        if (lower.contains("semeru") || lower.contains("openj9")) {
            return "IBM Semeru / OpenJ9";
        }
        if (lower.contains("graalvm")) {
            return "GraalVM";
        }
        if (lower.contains("dragonwell") || lower.contains("alibaba")) {
            return "Alibaba Dragonwell";
        }
        if (lower.contains("java(tm) se runtime") || lower.contains("java(tm) se development")) {
            return "Oracle";
        }
        if (lower.contains("openjdk")) {
            return "OpenJDK";
        }
        return "Unknown";
    }

    /** {@link #parseVersionOutput} 的结果。 */
    public record ParsedVersion(
            String versionString,
            int majorVersion,
            String vendor,
            JavaArch arch,
            boolean is64Bit,
            List<String> features) {
    }
}
