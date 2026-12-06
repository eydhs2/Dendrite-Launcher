package org.dendrite.core.java;

/**
 * 启动时的 Java 路径解析（纯函数，无 IO / 无环境依赖）。
 *
 * <p>为什么要单独一个类：Java 的来源现在有三层（启动请求的临时覆盖、实例自己的 pin、
 * 启动器全局默认），再加第四层「按游戏版本自动挑选」。优先级一旦写进 200 行的
 * {@code buildLaunch} 里，就只能靠人眼保证顺序，而且很难在不启动游戏的前提下验证。
 * 这里把「谁优先」收敛成一处，并带上来源标签，让日志能说清「这次到底用了哪一层」。
 *
 * <p><b>优先级</b>（高 → 低）：
 * <ol>
 *   <li>{@link Source#REQUEST}：本次启动请求显式指定的 Java（临时覆盖）；</li>
 *   <li>{@link Source#INSTANCE}：实例自己的 {@code javaPath}；</li>
 *   <li>{@link Source#DEFAULT}：启动器全局默认 Java；</li>
 *   <li>{@link Source#AUTO}：都没有 → 交给 {@link JavaSuitability} 按目标版本自动挑选。</li>
 * </ol>
 *
 * <p>空串与纯空白一律视为「没设置」，因此「清空后恢复自动选择」只需要把对应字段
 * 置空即可，不需要额外的哨兵值。
 */
public final class JavaPathResolver {

    private JavaPathResolver() {
    }

    /** Java 路径的来源（用来记日志，也用来告诉 UI「为什么是它」）。 */
    public enum Source {
        /** 本次启动请求显式指定（最高优先级）。 */
        REQUEST("启动请求"),
        /** 实例自己的 javaPath。 */
        INSTANCE("实例配置"),
        /** 启动器全局默认 Java。 */
        DEFAULT("全局默认"),
        /** 没有指定 → 按目标游戏版本自动挑选。 */
        AUTO("自动选择");

        private final String label;

        Source(String label) {
            this.label = label;
        }

        /** 中文短标签（可直接拼进面向用户的日志）。 */
        public String label() {
            return label;
        }
    }

    /**
     * 解析结果。
     *
     * @param javaPath 生效的 java 可执行文件路径；{@link Source#AUTO} 时为空串
     *                 （调用方需要自己去扫描并评分挑选）
     * @param source   这个路径来自哪一层
     */
    public record Resolution(String javaPath, Source source) {

        public Resolution {
            javaPath = javaPath == null ? "" : javaPath.trim();
        }

        /** 是否需要调用方自己按目标版本挑选运行时。 */
        public boolean automatic() {
            return source == Source.AUTO;
        }
    }

    /**
     * 按优先级解析 Java 路径。
     *
     * @param requestJavaPath  启动请求里的 java_path（可空）
     * @param instanceJavaPath 实例的 javaPath（可空）
     * @param defaultJavaPath  全局默认 Java（可空）
     * @return 生效路径与来源；三层都为空时返回 {@link Source#AUTO} + 空路径
     */
    public static Resolution resolve(String requestJavaPath,
                                     String instanceJavaPath,
                                     String defaultJavaPath) {
        if (isSet(requestJavaPath)) {
            return new Resolution(requestJavaPath, Source.REQUEST);
        }
        if (isSet(instanceJavaPath)) {
            return new Resolution(instanceJavaPath, Source.INSTANCE);
        }
        if (isSet(defaultJavaPath)) {
            return new Resolution(defaultJavaPath, Source.DEFAULT);
        }
        return new Resolution("", Source.AUTO);
    }

    private static boolean isSet(String value) {
        return value != null && !value.isBlank();
    }
}
