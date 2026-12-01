package com.zhishiku.kb.ai.service.conflict;

import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;

/** 冲突用途的一对一额度租约；由适配器复用部门共享额度池。 */
public interface ConflictQuota {
    Lease reserve(ConflictProtocol.Run run);

    ConflictProtocol.Settlement settle(ConflictProtocol.Settle command);

    interface Lease {
        boolean renew();

        boolean finish(ConflictProtocol.Outcome outcome);

        long reservationTokens();
    }
}
