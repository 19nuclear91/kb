package com.zhishiku.kb.worker.parse;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;

/**
 * Docling Serve 解析服务配置。
 *
 * @param baseUrl 服务根地址，不包含具体 API 路径
 * @param apiKey 解析服务 API 密钥，不写入日志
 * @param connectTimeoutSeconds 建立连接超时时间，单位为秒
 * @param readTimeoutSeconds 读取响应超时时间，单位为秒
 * @param maxResponseBytes 单次响应正文最大字节数
 * @param maxRequestBytes 单次上传原件最大字节数
 * @param maxJsonDepth 响应 JSON 最大嵌套深度
 * @param parserVersion 固定的 Docling Serve 版本标识
 */
@ConfigurationProperties(prefix = "kb.worker.docling")
public record DoclingProperties(
        String baseUrl,
        String apiKey,
        Integer connectTimeoutSeconds,
        Integer readTimeoutSeconds,
        Long maxResponseBytes,
        Long maxRequestBytes,
        Integer maxJsonDepth,
        String parserVersion) {

    public static final int DEFAULT_CONNECT_TIMEOUT_SECONDS = 10;
    public static final int DEFAULT_READ_TIMEOUT_SECONDS = 900;
    public static final long DEFAULT_MAX_RESPONSE_BYTES = 32L * 1024 * 1024;
    public static final long DEFAULT_MAX_REQUEST_BYTES = 50L * 1024 * 1024;
    public static final int DEFAULT_MAX_JSON_DEPTH = 64;
    public static final String DEFAULT_PARSER_VERSION = "1.43.0";

    public DoclingProperties {
        baseUrl = baseUrl == null ? "" : baseUrl.trim();
        apiKey = apiKey == null ? "" : apiKey;
        parserVersion = parserVersion == null || parserVersion.isBlank()
                ? DEFAULT_PARSER_VERSION : parserVersion.trim();
        if (!DEFAULT_PARSER_VERSION.equals(parserVersion)) {
            throw new IllegalArgumentException("仅支持 Docling Serve v1.43.0");
        }
        if (!baseUrl.isBlank()) {
            validateBaseUrl(baseUrl);
        }
        if (connectTimeoutSeconds == null) {
            connectTimeoutSeconds = DEFAULT_CONNECT_TIMEOUT_SECONDS;
        }
        if (readTimeoutSeconds == null) {
            readTimeoutSeconds = DEFAULT_READ_TIMEOUT_SECONDS;
        }
        if (maxResponseBytes == null) {
            maxResponseBytes = DEFAULT_MAX_RESPONSE_BYTES;
        }
        if (maxRequestBytes == null) {
            maxRequestBytes = DEFAULT_MAX_REQUEST_BYTES;
        }
        if (maxJsonDepth == null) {
            maxJsonDepth = DEFAULT_MAX_JSON_DEPTH;
        }
        if (connectTimeoutSeconds <= 0 || connectTimeoutSeconds > 900) {
            throw new IllegalArgumentException("kb.worker.docling.connect-timeout-seconds 必须在 1 到 900 之间");
        }
        if (readTimeoutSeconds <= 0 || readTimeoutSeconds > 900) {
            throw new IllegalArgumentException("kb.worker.docling.read-timeout-seconds 必须在 1 到 900 之间");
        }
        if (maxResponseBytes < 1024 || maxResponseBytes > 256L * 1024 * 1024) {
            throw new IllegalArgumentException(
                    "kb.worker.docling.max-response-bytes 必须在 1024 到 268435456 之间");
        }
        if (maxRequestBytes < 1024 || maxRequestBytes > 256L * 1024 * 1024) {
            throw new IllegalArgumentException(
                    "kb.worker.docling.max-request-bytes 必须在 1024 到 268435456 之间");
        }
        if (maxJsonDepth < 1 || maxJsonDepth > 128) {
            throw new IllegalArgumentException("kb.worker.docling.max-json-depth 必须在 1 到 128 之间");
        }
    }

    public DoclingProperties() {
        this("", "", DEFAULT_CONNECT_TIMEOUT_SECONDS, DEFAULT_READ_TIMEOUT_SECONDS,
                DEFAULT_MAX_RESPONSE_BYTES, DEFAULT_MAX_REQUEST_BYTES, DEFAULT_MAX_JSON_DEPTH,
                DEFAULT_PARSER_VERSION);
    }

    public DoclingProperties(String baseUrl, String apiKey, int connectTimeoutSeconds,
                             int readTimeoutSeconds, long maxResponseBytes, int maxJsonDepth,
                             String parserVersion) {
        this(baseUrl, apiKey, Integer.valueOf(connectTimeoutSeconds),
                Integer.valueOf(readTimeoutSeconds), Long.valueOf(maxResponseBytes),
                DEFAULT_MAX_REQUEST_BYTES, Integer.valueOf(maxJsonDepth), parserVersion);
    }

    public boolean isConfigured() {
        return !baseUrl.isBlank() && !apiKey.isBlank();
    }

    private static void validateBaseUrl(String value) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("kb.worker.docling.base-url 必须是合法 HTTP 地址", error);
        }
        if (!("http".equalsIgnoreCase(uri.getScheme())
                || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException(
                    "kb.worker.docling.base-url 必须是无用户信息、查询参数和片段的 HTTP 地址");
        }
    }
}
