package com.zhishiku.kb.common.domain.dto.conflict;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

/** 冲突检查专用的服务间 HMAC；不接受或绑定用户会话令牌。 */
public final class ConflictRequestSignature {
    private static final String AUTHENTICATION_DOMAIN = "kb-document-conflict-auth-v1";

    private ConflictRequestSignature() {
    }

    /** 一次性 nonce 的原子存储边界；存储故障必须拒绝请求。 */
    public interface NonceStore {
        boolean claim(String caller, String nonce, long ttlSeconds);
    }

    /** 冲突检查内部请求专用头，不含用户令牌或 Cookie。 */
    public record Headers(
            String protocolVersion,
            String caller,
            long timestamp,
            String nonce,
            String signature
    ) {
    }

    public static Headers sign(String secret, String caller, String method, String path, byte[] body, Clock clock) {
        requireSecret(secret);
        long timestamp = clock.instant().getEpochSecond();
        String nonce = UUID.randomUUID().toString();
        String protocolVersion = ConflictProtocol.PROTOCOL_VERSION;
        return new Headers(protocolVersion, caller, timestamp, nonce,
                hmac(secret, canonical(protocolVersion, caller, method, path, timestamp, nonce, body)));
    }

    public static void verify(String secret, String expectedCaller, String method, String path, byte[] body,
                              Headers headers, Clock clock, long windowSeconds, long nonceTtlSeconds,
                              NonceStore nonces) {
        try {
            requireSecret(secret);
            if (headers == null || !ConflictProtocol.PROTOCOL_VERSION.equals(headers.protocolVersion())
                    || !expectedCaller.equals(headers.caller()) || windowSeconds < 0 || nonceTtlSeconds < 1
                    || headers.timestamp() < clock.instant().getEpochSecond() - windowSeconds
                    || headers.timestamp() > clock.instant().getEpochSecond() + windowSeconds) {
                throw new SecurityException();
            }
            String expected = hmac(secret, canonical(headers.protocolVersion(), headers.caller(), method, path,
                    headers.timestamp(), headers.nonce(), body));
            if (!constantEquals(expected, headers.signature())
                    || !nonces.claim(headers.caller(), headers.nonce(), nonceTtlSeconds)) {
                throw new SecurityException();
            }
        } catch (RuntimeException error) {
            throw new SecurityException("冲突检查内部请求身份无效");
        }
    }

    private static String canonical(String protocolVersion, String caller, String method, String path, long timestamp,
                                    String nonce, byte[] body) {
        if (!ConflictProtocol.PROTOCOL_VERSION.equals(protocolVersion) || caller == null
                || !caller.matches("kb-(app|ai)") || method == null || !method.matches("[A-Z]+")
                || path == null || !path.startsWith(ConflictProtocol.ROOT) || path.contains("\n")
                || path.contains("\r") || path.contains("?") || nonce == null
                || !nonce.matches("[a-zA-Z0-9-]{16,64}") || body == null) {
            throw new SecurityException("冲突检查内部请求身份无效");
        }
        return AUTHENTICATION_DOMAIN + "\n" + protocolVersion + "\n" + caller + "\n"
                + method.toUpperCase(Locale.ROOT) + "\n" + path + "\n" + timestamp + "\n" + nonce
                + "\n" + sha256(body);
    }

    private static void requireSecret(String secret) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new SecurityException("冲突检查内部请求身份无效");
        }
    }

    private static String hmac(String secret, String canonical) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new SecurityException("冲突检查内部请求身份无效");
        }
    }

    private static String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 不可用");
        }
    }

    private static boolean constantEquals(String first, String second) {
        return second != null && MessageDigest.isEqual(first.getBytes(StandardCharsets.UTF_8),
                second.getBytes(StandardCharsets.UTF_8));
    }
}
