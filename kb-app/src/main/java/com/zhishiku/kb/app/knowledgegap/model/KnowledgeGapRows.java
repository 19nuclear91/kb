package com.zhishiku.kb.app.knowledgegap.model;

import java.time.Instant;
import java.util.UUID;
import io.swagger.v3.oas.annotations.media.Schema;

/** 本模块持久化投影；包含正文的行不得进入日志或通用审计。 */
public final class KnowledgeGapRows {
    private KnowledgeGapRows() {
    }

    public record Gap(long id, long reporterUserId, KnowledgeGapCategory category, KnowledgeGapSource source,
                      String description, String consentVersion, KnowledgeGapState state, long version,
                      Long assigneeUserId, long assignmentEpoch, UUID pendingSolutionId, UUID queueEventId,
                      Instant createdAt, Instant updatedAt) {
        public KnowledgeGapWorkflow workflow() {
            return new KnowledgeGapWorkflow(state, version, assigneeUserId, assignmentEpoch,
                    pendingSolutionId, queueEventId);
        }

        @Override
        public String toString() {
            return "Gap[redacted]";
        }
    }

    public record Entry(UUID entryId, long gapId, long position, String kind, long authorUserId,
                        String body, Long documentId, Long versionId, Instant createdAt) {
        @Override
        public String toString() {
            return "Entry[redacted]";
        }
    }

    public record Event(UUID eventId, long gapId, String kind, long resultVersion, long actorUserId,
                        Long assigneeUserId, long assignmentEpoch, UUID entryId, UUID solutionId,
                        Instant occurredAt) {
    }

    /** 绑定输入只保存摘要；结果只保存必要身份与状态，不复制正文和文档身份。 */
    public record Command(String requestId, long actorUserId, KnowledgeGapAction operation, Long gapId,
                          Long expectedVersion, String inputDigest, Long resultGapId, Long resultVersion,
                          KnowledgeGapState resultState, UUID resultEventId, UUID resultSolutionId) {
    }

    public record Binding(String requestId, long actorUserId, KnowledgeGapAction operation, Long gapId,
                          Long expectedVersion, String inputDigest) {
    }

    @Schema(name = "KnowledgeGapReceipt", description = "问题创建或操作成功后的最小回执，不含问题描述或文档身份")
    public record Receipt(
            @Schema(description = "已创建问题单的精确整数身份", example = "11")
            long gapId,
            @Schema(description = "创建结果对应的问题工作流版本", example = "0")
            long resultVersion,
            @Schema(description = "创建后的状态；初次创建固定为 SUBMITTED")
            KnowledgeGapState state,
            @Schema(description = "创建事件UUID，仅用于回执核对，不包含问题正文")
            UUID eventId,
            @Schema(description = "方案操作身份；创建问题时为空")
            UUID solutionId,
            @Schema(description = "是否命中相同请求标识与载荷的幂等重放")
            boolean replayed
    ) {
    }
}
