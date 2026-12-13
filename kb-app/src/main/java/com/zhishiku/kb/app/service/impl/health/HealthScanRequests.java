package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.service.health.HealthFailure;

import java.util.UUID;

/** 扫描命令只接受标准 UUID 请求标识，不接收客户端扫描预算或来源列表。 */
public final class HealthScanRequests {
    private HealthScanRequests() {
    }

    public static UUID requestId(String value) {
        if (value == null || !value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
            throw HealthFailure.invalid();
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            throw HealthFailure.invalid();
        }
    }
}
