package com.zhishiku.kb.app.domain.req.conflict;

import com.zhishiku.kb.common.enums.conflict.ConflictReviewDecision;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/** 冲突检查公开 API 的固定请求结构。 */
public final class ConflictRequests {
    private ConflictRequests() {
    }

    @Schema(description = "当前已发布版本及适用期修订的固定选择；ID 使用正十进制字符串")
    public record SourceSelection(
            @Schema(description = "固定文档正整数 ID 的规范十进制字符串", requiredMode = Schema.RequiredMode.REQUIRED)
            String documentId,
            @Schema(description = "当前已发布版本正整数 ID 的规范十进制字符串", requiredMode = Schema.RequiredMode.REQUIRED)
            String versionId,
            @Schema(description = "适用期声明修订号的非负十进制字符串；0表示该版本没有适用期声明行", requiredMode = Schema.RequiredMode.REQUIRED)
            String applicabilityRevision
    ) {
    }

    @Schema(description = "创建固定主文档与参考集合的一次个人检查")
    public record Create(
            @Schema(description = "本次创建请求 UUID；用于原请求核对和幂等", requiredMode = Schema.RequiredMode.REQUIRED, format = "uuid")
            UUID requestId,
            @Schema(description = "主文档当前已发布版本选择", requiredMode = Schema.RequiredMode.REQUIRED)
            SourceSelection main,
            @Schema(description = "1至5份不重复参考文档的当前已发布版本选择", requiredMode = Schema.RequiredMode.REQUIRED)
            List<SourceSelection> references
    ) {
    }

    @Schema(description = "取消检查或删除个人内容的幂等命令请求")
    public record Command(
            @Schema(description = "原命令请求 UUID；未知结果时用于核对同一命令", requiredMode = Schema.RequiredMode.REQUIRED, format = "uuid")
            UUID requestId
    ) {
    }

    @Schema(description = "追加保存本人对单条疑点的复核意见")
    public record Review(
            @Schema(description = "本次复核请求 UUID", requiredMode = Schema.RequiredMode.REQUIRED, format = "uuid")
            UUID requestId,
            @Schema(description = "预期当前复核修订号，非负十进制字符串；初次提交为0", requiredMode = Schema.RequiredMode.REQUIRED)
            String expectedRevision,
            @Schema(description = "CONFLICT确认存在冲突、REASONABLE_DIFFERENCE合理差异、NEEDS_REVIEW待核实", requiredMode = Schema.RequiredMode.REQUIRED)
            ConflictReviewDecision decision,
            @Schema(description = "本人复核原因，1至2000个Unicode code point 的纯文本", requiredMode = Schema.RequiredMode.REQUIRED)
            String reason
    ) {
        @Override
        public String toString() {
            return "ConflictReview[requestId=" + requestId + ", decision=" + decision + "]";
        }
    }

    @Schema(description = "合格文档候选分页查询")
    public record CandidateQuery(
            @Schema(description = "MAIN主文档候选要求view/edit；REFERENCE参考候选要求view", requiredMode = Schema.RequiredMode.REQUIRED)
            ConflictSourceRole role,
            @Schema(description = "可选标题关键词，纯文本", nullable = true)
            String keyword,
            @Schema(description = "不透明的服务端分页游标；首屏为null", nullable = true)
            String cursor,
            @Schema(description = "单页条数，1至100，默认20")
            int limit
    ) {
    }

    @Schema(description = "本人检查历史分页查询")
    public record PageQuery(
            @Schema(description = "不透明服务端分页游标；首屏为null", nullable = true)
            String cursor,
            @Schema(description = "单页条数，1至100，默认20")
            int limit
    ) {
    }
}
