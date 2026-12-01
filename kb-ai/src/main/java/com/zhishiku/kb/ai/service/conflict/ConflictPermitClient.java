package com.zhishiku.kb.ai.service.conflict;

import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import reactor.core.publisher.Mono;

/** app 当前授权和认证代次许可核验边界。 */
@FunctionalInterface
public interface ConflictPermitClient {
    Mono<ConflictProtocol.PermitResult> check(ConflictProtocol.PermitCheck request);
}
