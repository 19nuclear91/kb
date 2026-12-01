package com.zhishiku.kb.common.domain.dto.conflict;

import com.zhishiku.kb.common.enums.conflict.ConflictAnalysisStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictBlockKind;
import com.zhishiku.kb.common.enums.conflict.ConflictEvidenceField;
import com.zhishiku.kb.common.enums.conflict.ConflictFindingType;
import com.zhishiku.kb.common.enums.conflict.ConflictSettlementStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** app 与 AI 间的有界冲突分析协议；该协议不包含用户会话令牌或数据库对象。 */
public final class ConflictProtocol {
    public static final String PROTOCOL_VERSION = "kb-document-conflict-v1";
    public static final String FORMAT_IDENTITY = PROTOCOL_VERSION;
    public static final String ROOT = "/internal/knowledge-conflicts/";
    public static final int MATERIAL_LIMIT_BYTES = 4 * 1024 * 1024;
    public static final int RESULT_LIMIT_BYTES = 128 * 1024;
    public static final int MAX_FINDINGS = 32;

    private ConflictProtocol() {
    }

    /** 单对完整分析请求，来源必须分别为 MAIN 和 REFERENCE。 */
    @Schema(description = "原比较对的完整模型分析请求，不含用户令牌")
    public record Run(
            @Schema(description = "原比较对唯一执行UUID")
            UUID executionId,
            @Schema(description = "原执行正整数代次，旧代次不得交付")
            long generation,
            @Schema(description = "共享额度所属部门正整数ID，仅内部服务使用")
            long departmentId,
            @Schema(description = "本对绝对截止时刻，UTC ISO-8601，不得超过60秒")
            Instant deadline,
            @Schema(description = "本对预留token数，1至12000")
            long reservationTokens,
            @Schema(description = "最大输出token数，1至2048")
            int maxOutputTokens,
            @Schema(description = "本对上游响应字节上限，1至4194304；与模型传输上限取较小值")
            int maxResponseBytes,
            @Schema(description = "固定MAIN来源的完整材料")
            Source main,
            @Schema(description = "固定REFERENCE来源的完整材料")
            Source reference
    ) {
    }

    /** 停止已登记的原执行身份，不创建新调用。 */
    @Schema(description = "停止原执行，禁止启动新生成")
    public record Stop(
            @Schema(description = "原比较对唯一执行UUID")
            UUID executionId,
            @Schema(description = "需停止的原执行正整数代次")
            long generation
    ) {
    }

    /** 对原执行的用量和额度回执进行幂等收尾。 */
    @Schema(description = "独立原用量核对命令，个人内容清理后仍可使用")
    public record Settle(
            @Schema(description = "原执行UUID的SHA-256小写十六进制摘要，64字符")
            String executionDigest,
            @Schema(description = "原独立用量随机UUID")
            UUID usageId,
            @Schema(description = "原部门额度主体正整数ID")
            long departmentId,
            @Schema(description = "原预留token数，1至12000")
            long reservationTokens,
            @Schema(description = "固定结算命令UUID，响应未知时保持不变")
            UUID settlementId,
            @Schema(description = "NOT_INVOKED未调用、KNOWN实际统计可靠、UNKNOWN实际统计未知")
            ConflictUsageStatus usageStatus,
            @Schema(description = "可靠输入token数，非KNOWN时为空", nullable = true)
            Long promptTokens,
            @Schema(description = "可靠输出token数，非KNOWN时为空", nullable = true)
            Long completionTokens,
            @Schema(description = "原结算状态：RESERVED已预留、PENDING待确认、REVIEW待核查")
            ConflictSettlementStatus settlementStatus
    ) {
    }

    /** 仅包含原执行用量和结算事实；不返回模型输出或个人来源。 */
    @Schema(description = "原结算确认回执与独立真实用量")
    public record Settlement(
            @Schema(description = "原独立用量UUID")
            UUID usageId,
            @Schema(description = "原结算命令UUID")
            UUID settlementId,
            @Schema(description = "SETTLED已确认、NOT_REQUIRED无需扣额、PENDING仍在执行、REVIEW证据不足或不一致")
            ConflictSettlementStatus status,
            @Schema(description = "NOT_INVOKED未调用、KNOWN可靠统计、UNKNOWN实际统计未知；结算确认不改变未知含义")
            ConflictUsageStatus usageStatus,
            @Schema(description = "实际输入token数，非KNOWN为空", nullable = true)
            Long promptTokens,
            @Schema(description = "实际输出token数，非KNOWN为空", nullable = true)
            Long completionTokens,
            @Schema(description = "绑定原身份及用量的无正文回执摘要，64位小写十六进制；未确认时为空", nullable = true)
            String receipt
    ) {
    }

    /** AI 向 app 查询原执行当前是否仍获准继续。 */
    @Schema(description = "原执行当前许可核验，不包含正文")
    public record PermitCheck(
            @Schema(description = "原比较对唯一执行UUID")
            UUID executionId,
            @Schema(description = "原执行正整数代次")
            long generation
    ) {
    }

    /** app 对单次许可核验的最小答复。 */
    @Schema(description = "原认证代次与来源资格的当前核验结果")
    public record PermitResult(
            @Schema(description = "当前是否允许原执行继续或交付")
            boolean permitted,
            @Schema(description = "拒绝原因：TIMEOUT、SOURCE_CHANGED_DURING_EXECUTION或DEPENDENCY_UNAVAILABLE；允许时为空", nullable = true)
            String safeReason,
            @Schema(description = "本次核验UTC时刻，ISO-8601")
            Instant checkedAt
    ) {
    }

    /** AI 单次分析终态；无可靠 token 统计时对应字段必须为 null。 */
    @Schema(description = "一次完整分析的结果与独立用量")
    public record Outcome(
            @Schema(description = "COMPLETED完成、UNAVAILABLE无法检查、FAILED失败、CANCELLED取消")
            ConflictAnalysisStatus status,
            @Schema(description = "固定安全失败原因；COMPLETED时为空，不含供应商错误", nullable = true)
            String failureCode,
            @Schema(description = "NOT_INVOKED未调用、KNOWN可靠统计、UNKNOWN实际统计未知")
            ConflictUsageStatus usageStatus,
            @Schema(description = "实际输入token数，非KNOWN为空", nullable = true)
            Long promptTokens,
            @Schema(description = "实际输出token数，非KNOWN为空", nullable = true)
            Long completionTokens,
            @Schema(description = "全部验证通过的完整结果，仅COMPLETED时存在", nullable = true)
            Result result
    ) {
    }

    /** 一个来源的固定身份及全部有序结构材料。 */
    @Schema(description = "固定发布版本的全部结构快照及原适用期")
    public record Source(
            @Schema(description = "MAIN主文档或REFERENCE参考文档")
            ConflictSourceRole role,
            @Schema(description = "固定文档正整数ID，内部数字格式")
            long documentId,
            @Schema(description = "固定发布版本正整数ID，内部数字格式")
            long versionId,
            @Schema(description = "原适用期修订号，0表示无声明行")
            long applicabilityRevision,
            @Schema(description = "UNDECLARED未声明截止、OPEN_ENDED长期有效、DATE明确截止日期")
            ConflictApplicabilityKind applicabilityKind,
            @Schema(description = "原生效日YYYY-MM-DD，未知时为空", nullable = true)
            LocalDate effectiveFrom,
            @Schema(description = "原截止日YYYY-MM-DD，非DATE时为空", nullable = true)
            LocalDate effectiveUntil,
            @Schema(description = "生成该快照的解析任务正整数ID")
            long parseTaskId,
            @Schema(description = "解析任务原执行代次，非负整数")
            long parseGeneration,
            @Schema(description = "解析器名称与版本的SHA-256摘要")
            String parserIdentity,
            @Schema(description = "全部有序正文及表格结构的SHA-256摘要")
            String structureDigest,
            @Schema(description = "来源的全部有序结构块，最多4096块，不得截断")
            List<Block> blocks
    ) {
        public Source {
            blocks = List.copyOf(blocks);
        }

        @Override
        public String toString() {
            return "ConflictSource[role=" + role + "]";
        }
    }

    /** 原结构快照中的一个完整有序块。 */
    @Schema(description = "一个可信解析结构块及其完整正文或表格")
    public record Block(
            @Schema(description = "来源内连续块序号，从0开始")
            int index,
            @Schema(description = "PARAGRAPH段落、HEADING标题、TABLE表格、LIST_ITEM列表项、CODE代码、UNKNOWN未知结构")
            ConflictBlockKind kind,
            @Schema(description = "可信标题路径，未知为空", nullable = true)
            String heading,
            @Schema(description = "原件页码，未知为空，不由模型生成", nullable = true)
            Integer page,
            @Schema(description = "完整原文，不作裁剪或摘要")
            String text,
            @Schema(description = "可信原件起始行，未知为空", nullable = true)
            Integer lineStart,
            @Schema(description = "可信原件结束行，未知为空", nullable = true)
            Integer lineEnd,
            @Schema(description = "解析器提供的原件起始字符定位，未知为空", nullable = true)
            Integer charStart,
            @Schema(description = "解析器提供的原件结束字符定位，未知为空", nullable = true)
            Integer charEnd,
            @Schema(description = "可信解析定位信息，未知为空", nullable = true)
            String locator,
            @Schema(description = "完整二维表格，每行为按列排序的单元格原文；非表格为空", nullable = true)
            List<List<String>> tableCells
    ) {
        public Block {
            tableCells = tableCells == null ? null : tableCells.stream().map(List::copyOf).toList();
        }

        @Override
        public String toString() {
            return "ConflictBlock[index=" + index + "]";
        }
    }

    /** 经服务端校验后仍绑定原输入来源的分析结果。 */
    @Schema(description = "经过双方证据及结构核验的完整分析结果")
    public record Result(
            @Schema(description = "0至32条疑点；空列表只表示本次未发现疑点")
            List<Finding> findings
    ) {
    }

    /** 单条疑点及其双方原文证据。 */
    @Schema(description = "需人工核实的数值或期限疑点，不代表已裁定冲突")
    public record Finding(
            @Schema(description = "AMOUNT金额、RATIO比例、QUANTITY数量、DATE日期、DEADLINE期限")
            ConflictFindingType type,
            @Schema(description = "双方共同涉及的事项，最多256码点")
            String subject,
            @Schema(description = "主文档规定与数值口径，最多1000码点")
            String mainStatement,
            @Schema(description = "参考文档规定与数值口径，最多1000码点")
            String referenceStatement,
            @Schema(description = "主文档数值原文，无法提取时为空", nullable = true)
            String mainRawValue,
            @Schema(description = "参考文档数值原文，无法提取时为空", nullable = true)
            String referenceRawValue,
            @Schema(description = "主文档单位原文，未知为空", nullable = true)
            String mainUnit,
            @Schema(description = "参考文档单位原文，未知为空", nullable = true)
            String referenceUnit,
            @Schema(description = "主文档约束方向原文，未知为空", nullable = true)
            String mainComparator,
            @Schema(description = "参考文档约束方向原文，未知为空", nullable = true)
            String referenceComparator,
            @Schema(description = "双方适用条件及来源侧，最多8项")
            List<String> conditions,
            @Schema(description = "待人工判断的疑点理由，最多1000码点")
            String reason,
            @Schema(description = "尚需核实的条件、单位或起算点，包含程序核验提示")
            List<String> needsReview,
            @Schema(description = "全部通过精确定位核验的双方证据，每侧至少1条，总共最多16条")
            List<Evidence> evidence
    ) {
        @Override
        public String toString() {
            return "ConflictFinding[type=" + type + "]";
        }
    }

    /** 引用一侧材料中的 Unicode code point 半开区间。 */
    @Schema(description = "固定来源中逐字可核验的证据区间")
    public record Evidence(
            @Schema(description = "MAIN主文档或REFERENCE参考文档")
            ConflictSourceRole side,
            @Schema(description = "原结构块序号，从0开始")
            int blockIndex,
            @Schema(description = "BODY正文或TABLE_CELL单元格")
            ConflictEvidenceField field,
            @Schema(description = "表格行号，从0开始，BODY时为空", nullable = true)
            Integer row,
            @Schema(description = "表格列号，从0开始，BODY时为空", nullable = true)
            Integer column,
            @Schema(description = "字段内Unicode码点起始偏移，包含该位置")
            int startCodePoint,
            @Schema(description = "字段内Unicode码点结束偏移，不包含该位置")
            int endCodePoint,
            @Schema(description = "指定区间逐字引文，最多512码点")
            String quote
    ) {
        @Override
        public String toString() {
            return "ConflictEvidence[side=" + side + ", blockIndex=" + blockIndex + "]";
        }
    }
}
