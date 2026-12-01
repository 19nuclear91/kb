package com.zhishiku.kb.ai.config;

import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/** AI 冲突分析的默认关闭开关及独立内部认证配置。 */
@Component
@ConfigurationProperties(prefix = "kb.document-conflict")
public class KnowledgeConflictProperties {
    private boolean enabled;
    private String protocolVersion = ConflictProtocol.PROTOCOL_VERSION;
    private String secret = "";
    private int signatureWindowSeconds = 30;
    private int nonceTtlSeconds = 90;
    private int permitPollIntervalMs = 2000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getProtocolVersion() {
        return protocolVersion;
    }

    public void setProtocolVersion(String protocolVersion) {
        this.protocolVersion = protocolVersion;
    }

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public int getSignatureWindowSeconds() {
        return signatureWindowSeconds;
    }

    public void setSignatureWindowSeconds(int signatureWindowSeconds) {
        this.signatureWindowSeconds = signatureWindowSeconds;
    }

    public int getNonceTtlSeconds() {
        return nonceTtlSeconds;
    }

    public void setNonceTtlSeconds(int nonceTtlSeconds) {
        this.nonceTtlSeconds = nonceTtlSeconds;
    }

    public int getPermitPollIntervalMs() {
        return permitPollIntervalMs;
    }

    public void setPermitPollIntervalMs(int permitPollIntervalMs) {
        this.permitPollIntervalMs = permitPollIntervalMs;
    }

    @PostConstruct
    public void validate() {
        boolean secretInvalid = enabled && (secret == null
                || secret.getBytes(StandardCharsets.UTF_8).length < 32);
        boolean protocolInvalid = !ConflictProtocol.PROTOCOL_VERSION.equals(protocolVersion);
        boolean signatureInvalid = signatureWindowSeconds < 1 || signatureWindowSeconds > 120
                || nonceTtlSeconds <= signatureWindowSeconds || nonceTtlSeconds > 600;
        boolean pollingInvalid = permitPollIntervalMs < 250 || permitPollIntervalMs > 2000;
        if (secretInvalid || protocolInvalid || signatureInvalid || pollingInvalid) {
            throw new IllegalStateException("kb.document-conflict 配置无效");
        }
    }
}
