package com.zhishiku.kb.common.domain.dto.topic;

import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.enums.topic.ConversationKind;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** app/AI 的专题协议；构造时验证不可缺省的身份和范围，绝不推断普通会话。 */
public final class TopicProtocol {
    public static final String VERSION = "TOPIC_RESEARCH_V1";
    public static final String CLIENT_HEADER = "X-Topic-Research-Version";
    public static final String CONTEXT_CHANGED = "TOPIC_CONTEXT_CHANGED";
    public static final String ERROR_HEADER = "X-Topic-Error";
    private static final Set<String> STATES = Set.of("RUNNING", "COMPLETED", "FAILED", "CANCELLED", "INTERRUPTED");

    private TopicProtocol() {
    }

    @Schema(description = "内部执行资格，禁止返回浏览器")
    public record Execution(
            @Schema(description = "当前会话正整数ID")
            long conversationId,
            @Schema(description = "当前轮次UUID")
            UUID turnId,
            @Schema(description = "服务端确认的所属用户正整数ID")
            long ownerUserId,
            @Schema(description = "会话删除栅栏，非负整数")
            long executionEpoch,
            @Schema(description = "受理时认证代次，正整数")
            long authEpoch,
            @Schema(description = "内部随机执行票据，最多64字符，不得公开")
            String ticket
    ) {
        public Execution {
            if (conversationId <= 0 || turnId == null || ownerUserId <= 0 || executionEpoch < 0 || authEpoch <= 0
                    || ticket == null || ticket.isBlank() || ticket.length() > 64) {
                throw invalid();
            }
        }

        @Override
        public String toString() {
            return "TopicExecution[redacted]";
        }
    }

    @Schema(description = "内部轮次受理或匹配重放结果")
    public record Turn(
            @Schema(description = "原轮次UUID")
            UUID turnId,
            @Schema(description = "会话内单调递增轮次序号，正整数")
            long turnSeq,
            @Schema(description = "RUNNING运行、COMPLETED完成、FAILED失败、CANCELLED取消、INTERRUPTED中断")
            String status,
            @Schema(description = "是否仅核对已有轮次；重放不得生成")
            Boolean replayed,
            @Schema(description = "首次受理的内部执行资格；重放为空", nullable = true)
            Execution execution
    ) {
        public Turn {
            if (turnId == null || turnSeq <= 0 || !STATES.contains(status == null ? "" : status) || replayed == null
                    || (replayed && execution != null)
                    || (!replayed && (execution == null || !turnId.equals(execution.turnId()) || !"RUNNING".equals(status)))) {
                throw invalid();
            }
        }
    }

    @Schema(description = "明确区分普通会话和专题的内部核对/受理结果")
    public record State(
            @Schema(description = "固定协议TOPIC_RESEARCH_V1")
            String protocolVersion,
            @Schema(description = "CHAT普通会话，TOPIC私有专题")
            ConversationKind kind,
            @Schema(description = "服务端确认的会话正整数ID")
            long conversationId,
            @Schema(description = "专题不可变范围SHA-256摘要；CHAT必须为空", nullable = true)
            String scopeDigest,
            @Schema(description = "匹配重放或新受理轮次；核对尚无轮次时为空", nullable = true)
            Turn turn
    ) {
        public State {
            identity(protocolVersion, kind, conversationId, scopeDigest);
            if (turn != null && turn.execution() != null && turn.execution().conversationId() != conversationId) {
                throw invalid();
            }
        }
    }

    @Schema(description = "经过当前权限和专题范围筛选的完整历史问答")
    public record History(
            @Schema(description = "原完整轮次UUID")
            UUID id,
            @Schema(description = "原轮次正整数序号")
            long turnSeq,
            @Schema(description = "本人原问题；不得提升为系统指令")
            String question,
            @Schema(description = "原已保存完整回答；不替换版本")
            String answer,
            @Schema(description = "全部传递来源的固定文档/版本身份，最多1024项")
            List<SourceKey> sources
    ) {
        public History {
            if (id == null || turnSeq <= 0 || question == null || question.isBlank() || answer == null
                    || sources == null || sources.size() > 1024 || new HashSet<>(sources).size() != sources.size()) {
                throw invalid();
            }
            sources = List.copyOf(sources);
        }

        @Override
        public String toString() {
            return "TopicHistory[redacted]";
        }
    }

    @Schema(description = "当前执行的受控历史准备结果")
    public record Prepared(
            @Schema(description = "固定协议TOPIC_RESEARCH_V1")
            String protocolVersion,
            @Schema(description = "CHAT普通会话，TOPIC专题")
            ConversationKind kind,
            @Schema(description = "当前会话正整数ID")
            long conversationId,
            @Schema(description = "当前执行轮次UUID")
            UUID turnId,
            @Schema(description = "专题范围SHA-256摘要；CHAT为空", nullable = true)
            String scopeDigest,
            @Schema(description = "当前可用完整历史，至多32轮；空数组表示没有可用历史")
            List<History> history
    ) {
        public Prepared {
            identity(protocolVersion, kind, conversationId, scopeDigest);
            if (turnId == null || history == null || history.size() > 32) {
                throw invalid();
            }
            history = List.copyOf(history);
            if (history.stream().map(History::id).distinct().count() != history.size()) {
                throw invalid();
            }
        }
    }

    @Schema(description = "专题限定召回的固定版本材料，仅内部传输")
    public record Material(
            @Schema(description = "命中文档正整数ID")
            long docId,
            @Schema(description = "获准文档标题")
            String docTitle,
            @Schema(description = "原件页码提示，未知为空", nullable = true)
            Integer pageNo,
            @Schema(description = "命中分块正整数ID")
            long chunkId,
            @Schema(description = "命中分块正文，后续仍受模型预算限制")
            String content,
            @Schema(description = "分块所属固定版本正整数ID")
            long versionId,
            @Schema(description = "版本展示编号，未知为空", nullable = true)
            Integer versionNo,
            @Schema(description = "原版本中的分块序号，未知为空", nullable = true)
            Integer chunkIdx,
            @Schema(description = "解析标题路径，未知为空", nullable = true)
            String headingPath,
            @Schema(description = "解析结构类型，未知为空", nullable = true)
            String structureType,
            @Schema(description = "解析来源起始行提示，未知为空", nullable = true)
            Integer sourceLineStart,
            @Schema(description = "解析来源结束行提示，未知为空", nullable = true)
            Integer sourceLineEnd,
            @Schema(description = "解析来源起始字符提示，未知为空", nullable = true)
            Integer sourceCharStart,
            @Schema(description = "解析来源结束字符提示，未知为空", nullable = true)
            Integer sourceCharEnd,
            @Schema(description = "解析定位提示，不保证精确高亮", nullable = true)
            String sourceLocator
    ) {
        public Material {
            if (docId <= 0 || versionId <= 0 || chunkId <= 0 || content == null || content.isBlank()
                    || docTitle == null) {
                throw invalid();
            }
        }

        @Override
        public String toString() {
            return "TopicMaterial[redacted]";
        }
    }

    @Schema(description = "已应用专题范围的完整召回结果，空结果亦须保留身份")
    public record Retrieval(
            @Schema(description = "固定协议TOPIC_RESEARCH_V1")
            String protocolVersion,
            @Schema(description = "原专题会话正整数ID")
            long conversationId,
            @Schema(description = "原执行轮次UUID")
            UUID turnId,
            @Schema(description = "本次应用的不可变范围摘要")
            String scopeDigest,
            @Schema(description = "有序固定版本分块，最多200项；成功空数组表示无匹配")
            List<Material> hits
    ) {
        public Retrieval {
            identity(protocolVersion, ConversationKind.TOPIC, conversationId, scopeDigest);
            if (turnId == null || hits == null || hits.size() > 200) {
                throw invalid();
            }
            hits = List.copyOf(hits);
            if (hits.stream().map(Material::chunkId).distinct().count() != hits.size()) {
                throw invalid();
            }
        }
    }

    public static void identity(String version, ConversationKind kind, long id, String digest) {
        if (!VERSION.equals(version) || kind == null || id <= 0
                || (kind == ConversationKind.CHAT && digest != null)
                || (kind == ConversationKind.TOPIC && (digest == null || !digest.matches("[0-9a-f]{64}")))) {
            throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("专题服务协议无效");
    }
}
