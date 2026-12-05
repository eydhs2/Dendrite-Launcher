package org.dendrite.core.grpc;

import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 令牌拦截器 —— 对应风险 R3：**本地端口越权调用**。
 *
 * <p>Core 监听的是 loopback，但**任何本机进程**都能连上它。若不鉴权，一个恶意进程
 * 就能调用 {@code LaunchGame} 传入任意 JVM 参数，等价于以用户身份执行任意代码。
 *
 * <p>因此 Rust 侧在拉起 Core 时生成 256bit 随机令牌（见 {@code DENDRITE_CORE_TOKEN}），
 * 每次 RPC 都必须带上 {@code dendrite-token} metadata，校验用常量时间比较避免时序侧信道，
 * 失败直接 {@code UNAUTHENTICATED}。
 */
public final class TokenInterceptor implements ServerInterceptor {

    /** 协议约定的 metadata 键。 */
    public static final Metadata.Key<String> TOKEN_KEY =
            Metadata.Key.of("dendrite-token", Metadata.ASCII_STRING_MARSHALLER);

    private final byte[] expected;

    public TokenInterceptor(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Core 访问令牌不能为空");
        }
        this.expected = token.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call,
            Metadata headers,
            ServerCallHandler<ReqT, RespT> next) {

        String provided = headers.get(TOKEN_KEY);
        if (provided == null || !constantTimeEquals(provided)) {
            Metadata trailers = new Metadata();
            trailers.put(Metadata.Key.of("dendrite-error", Metadata.ASCII_STRING_MARSHALLER),
                    "invalid_token");
            call.close(Status.UNAUTHENTICATED
                    .withDescription("无效的 Core 访问令牌：请通过 DENDRITE_CORE_TOKEN 提供"), trailers);
            return new ServerCall.Listener<>() {
            };
        }
        return next.startCall(call, headers);
    }

    private boolean constantTimeEquals(String provided) {
        try {
            return MessageDigest.isEqual(expected, provided.getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            // MessageDigest.isEqual 在 Sun 实现中不抛异常，这里仅作兜底
            return false;
        }
    }

    /** 生成一个 256bit 随机令牌（十六进制）。Rust 侧可用同等方式生成。 */
    public static String newToken() {
        byte[] bytes = new byte[32];
        new java.security.SecureRandom().nextBytes(bytes);
        return java.util.HexFormat.of().formatHex(bytes);
    }

    /** 保留给单元测试：验证常量时间比较在长度不等时也不会短路报错。 */
    static boolean digestEquals(byte[] a, byte[] b) {
        try {
            return MessageDigest.isEqual(a, b);
        } catch (RuntimeException e) {
            return false;
        }
    }

    static {
        // 触发一次算法可用性检查，避免运行时才发现 JDK 裁剪问题
        try {
            MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256（jlink 裁剪不当？）", e);
        }
    }
}
