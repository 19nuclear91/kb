package com.zhishiku.kb.app.config;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;

import java.nio.charset.StandardCharsets;

/** 冲突检查 app 侧默认关闭开关及受限执行容量。 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "kb.document-conflict")
public class KnowledgeConflictProperties {
    private boolean enabled;
    private boolean accepting = true;
    private String aiBaseUrl;
    private int reservationTokens = 12000;
    private String secret = "";
    private String protocolVersion = ConflictProtocol.PROTOCOL_VERSION;
    private int signatureWindowSeconds = 30;
    private int nonceTtlSeconds = 90;
    private int referenceLimit = 5;
    private int sourceCodePointLimit = 250000;
    private int sourceBlockLimit = 4096;
    private int requestBytesLimit = 4 * 1024 * 1024;
    private int outputTokenLimit = 2048;
    private int responseBytesLimit = 4 * 1024 * 1024;
    private int resultBytesLimit = 128 * 1024;
    private int findingLimit = 32;
    private int pairTimeoutSeconds = 60;
    private int checkTimeoutSeconds = 300;
    private int activeExecutions = 4;
    private int queuedExecutions = 16;
    private int permitPollIntervalMs = 2000;

    @PostConstruct
    public void validate() {
        boolean capacityInvalid = referenceLimit < 1 || referenceLimit > 5
                || reservationTokens < 1 || reservationTokens > 12000
                || sourceCodePointLimit < 1 || sourceCodePointLimit > 250000
                || sourceBlockLimit < 1 || sourceBlockLimit > 4096
                || requestBytesLimit < 1 || requestBytesLimit > 4 * 1024 * 1024
                || outputTokenLimit < 1 || outputTokenLimit > 2048
                || responseBytesLimit < 1 || responseBytesLimit > 4 * 1024 * 1024
                || resultBytesLimit < 1 || resultBytesLimit > 128 * 1024
                || findingLimit < 1 || findingLimit > 32
                || pairTimeoutSeconds < 1 || pairTimeoutSeconds > 60
                || checkTimeoutSeconds < pairTimeoutSeconds || checkTimeoutSeconds > 300
                || activeExecutions < 1 || activeExecutions > 4
                || queuedExecutions < 0 || queuedExecutions > 16
                || permitPollIntervalMs < 250 || permitPollIntervalMs > 2000;
        boolean secretInvalid = enabled && (secret == null
                || secret.getBytes(StandardCharsets.UTF_8).length < 32);
        boolean protocolInvalid = !ConflictProtocol.PROTOCOL_VERSION.equals(protocolVersion);
        boolean signatureInvalid = signatureWindowSeconds < 1 || signatureWindowSeconds > 120
                || nonceTtlSeconds <= signatureWindowSeconds || nonceTtlSeconds > 600;
        if (capacityInvalid || secretInvalid || protocolInvalid || signatureInvalid) {
            throw new IllegalStateException("kb.document-conflict 配置无效或超出允许范围");
        }
    }
}
