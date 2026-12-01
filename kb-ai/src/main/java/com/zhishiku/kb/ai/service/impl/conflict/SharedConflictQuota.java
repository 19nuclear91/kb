package com.zhishiku.kb.ai.service.impl.conflict;

import com.zhishiku.kb.ai.chat.ChatQuotaAuditService;
import com.zhishiku.kb.ai.service.conflict.ConflictQuota;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import org.springframework.stereotype.Component;

/** 将每对分析绑定至既有聊天共享的部门请求、并发及 token 额度池。 */
@Component
public class SharedConflictQuota implements ConflictQuota {
    private final ChatQuotaAuditService quotas;

    public SharedConflictQuota(ChatQuotaAuditService quotas) {
        this.quotas = quotas;
    }

    @Override
    public Lease reserve(ConflictProtocol.Run run) {
        ChatQuotaAuditService.ConflictLease lease = quotas.reserveConflict(run);
        return lease == null ? null : new Lease() {
            @Override
            public boolean renew() {
                return lease.renew();
            }

            @Override
            public boolean finish(ConflictProtocol.Outcome outcome) {
                return lease.finish(outcome);
            }

            @Override
            public long reservationTokens() {
                return lease.reservationTokens();
            }

            @Override
            public String toString() {
                return "ConflictQuotaLease[departmentId=" + lease.departmentId() + "]";
            }
        };
    }

    @Override
    public ConflictProtocol.Settlement settle(ConflictProtocol.Settle command) {
        return quotas.settleConflict(command);
    }
}
