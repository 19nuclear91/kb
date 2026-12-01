package com.zhishiku.kb.ai.model;

import com.zhishiku.kb.ai.budget.BudgetGuard;
import com.zhishiku.kb.ai.budget.BudgetKind;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictMaterialIdentity;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictAnalysisStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/** 为一对完整材料准备唯一的模型发送视图。 */
public final class ConflictAnalysisModel {
    static final String RESPONSE_LIMIT_KEY = "kb.conflict.response-limit";
    private static final int MAX_SOURCE_CODE_POINTS = 250_000;
    private static final int MAX_SOURCE_BLOCKS = 4_096;
    private static final int MAX_OUTPUT_TOKENS = 2_048;
    private static final int MAX_RESERVATION_TOKENS = 12_000;

    private final String model;
    private final String outputTokenField;
    private final boolean requestUsage;
    private final int byteLimit;
    private final int outputLimit;
    private final long reservationLimit;
    private final ChatBudgetPolicy budget;
    private final OpenAiChatTransport transport;

    ConflictAnalysisModel(ChatModelProperties settings, OpenAiChatTransport transport,
                          List<ChatTokenBudget> verifiedPolicies, long reservationLimit) {
        var identity = new ChatModelIdentity(settings.rootUri(), settings.getModel(), ConflictProtocol.FORMAT_IDENTITY);
        model = identity.model();
        outputTokenField = settings.getOutputTokenField();
        requestUsage = settings.isRequestUsage();
        byteLimit = Math.min(settings.getMaxRequestBytes(), ConflictProtocol.MATERIAL_LIMIT_BYTES);
        outputLimit = Math.min(settings.getSingleMaxOutputTokens(), MAX_OUTPUT_TOKENS);
        this.reservationLimit = Math.min(reservationLimit, MAX_RESERVATION_TOKENS);
        this.transport = transport;
        budget = switch (settings.getBudget().getMode()) {
            case "verified" -> new ChatBudgetBinding(identity, verifiedPolicies);
            case "estimated" -> new ConfiguredEstimatedTokenBudget(identity, settings.getBudget());
            default -> throw ChatModelProperties.invalid();
        };
    }

    public Plan prepare(ConflictProtocol.Run run) {
        if (run == null || run.main() == null || run.reference() == null
                || run.main().documentId() == run.reference().documentId()) {
            throw invalidMaterial();
        }
        if (run.reservationTokens() < 1 || run.reservationTokens() > reservationLimit
                || run.maxOutputTokens() < 1 || run.maxOutputTokens() > outputLimit
                || run.maxResponseBytes() < 1 || run.maxResponseBytes() > ConflictProtocol.MATERIAL_LIMIT_BYTES) {
            throw new ChatModelFailure(ChatModelFailure.Kind.BUDGET_UNAVAILABLE);
        }
        var material = new LinkedHashMap<String, Object>();
        material.put("main", sourceView(run.main(), ConflictSourceRole.MAIN));
        material.put("reference", sourceView(run.reference(), ConflictSourceRole.REFERENCE));
        var data = new String(ChatJson.encode(material, byteLimit), StandardCharsets.UTF_8);
        var request = new PreparedChatRequest(model, List.of(
                new PreparedChatRequest.Message("system", ConflictModelOutput.INSTRUCTION),
                new PreparedChatRequest.Message("user", data)), run.maxOutputTokens(), outputTokenField,
                requestUsage, byteLimit, ConflictProtocol.FORMAT_IDENTITY);
        request.encode();
        var capability = budget.capability();
        if (capability.kind() == BudgetKind.UNAVAILABLE) {
            throw new ChatModelFailure(ChatModelFailure.Kind.BUDGET_UNAVAILABLE);
        }
        if (!BudgetGuard.fits(capability, budget.count(request), run.reservationTokens(), run.maxOutputTokens())) {
            throw new ChatModelFailure(ChatModelFailure.Kind.PAYLOAD_LIMIT);
        }
        return new Plan(this, run, request);
    }

    public Mono<ConflictProtocol.Outcome> analyze(Plan plan) {
        return Mono.defer(() -> {
            if (plan == null || plan.owner != this) {
                return Mono.error(invalidMaterial());
            }
            if (!plan.sent.compareAndSet(false, true)) {
                return Mono.just(failure(ChatModelFailure.Kind.ALREADY_SUBSCRIBED, null));
            }
            return ConflictModelOutput.read(transport.stream(plan.request).doOnNext(event -> {
                if (event instanceof ModelEvent.FinalUsage usage) {
                    plan.usage.set(usage);
                }
            }), plan.request.maxOutputTokens(), plan.run)
                    .map(result -> outcome(result))
                    .contextWrite(context -> context.put(RESPONSE_LIMIT_KEY, plan.run.maxResponseBytes()));
        });
    }

    private static ConflictProtocol.Outcome outcome(ConflictModelOutput.Read result) {
        if (result.failure() != null) {
            return failure(result.failure(), result.usage());
        }
        ConflictUsageStatus usageStatus = result.usage() == null ? ConflictUsageStatus.UNKNOWN
                : ConflictUsageStatus.KNOWN;
        return new ConflictProtocol.Outcome(ConflictAnalysisStatus.COMPLETED, null, usageStatus,
                result.usage() == null ? null : result.usage().promptTokens(),
                result.usage() == null ? null : result.usage().completionTokens(), result.result());
    }

    private static ConflictProtocol.Outcome failure(ChatModelFailure.Kind failure, ModelEvent.FinalUsage usage) {
        String code = switch (failure) {
            case PROTOCOL_INVALID, UNSUPPORTED_OUTPUT -> "OUTPUT_INVALID";
            case OUTPUT_TRUNCATED, INCOMPLETE_STREAM, PAYLOAD_LIMIT -> "OUTPUT_TRUNCATED";
            case TIMEOUT -> "TIMEOUT";
            case BUDGET_UNAVAILABLE -> "BUDGET_UNAVAILABLE";
            default -> "MODEL_UNAVAILABLE";
        };
        return new ConflictProtocol.Outcome(ConflictAnalysisStatus.FAILED, code,
                usage == null ? ConflictUsageStatus.UNKNOWN : ConflictUsageStatus.KNOWN,
                usage == null ? null : usage.promptTokens(), usage == null ? null : usage.completionTokens(), null);
    }

    private static Map<String, Object> sourceView(ConflictProtocol.Source source, ConflictSourceRole expected) {
        if (source.role() != expected || source.documentId() < 1 || source.versionId() < 1
                || source.parseTaskId() < 1 || source.parseGeneration() < 0 || !isDigest(source.parserIdentity())
                || source.applicabilityKind() == null || source.applicabilityRevision() < 0
                || (source.applicabilityKind() == ConflictApplicabilityKind.DATE) != (source.effectiveUntil() != null)
                || (source.applicabilityRevision() == 0 && (source.effectiveFrom() != null
                    || source.applicabilityKind() != ConflictApplicabilityKind.UNDECLARED))
                || (source.effectiveFrom() != null && source.effectiveUntil() != null
                    && source.effectiveFrom().isAfter(source.effectiveUntil())) || source.blocks().isEmpty()) {
            throw invalidMaterial();
        }
        if (source.blocks().size() > MAX_SOURCE_BLOCKS) {
            throw new ChatModelFailure(ChatModelFailure.Kind.PAYLOAD_LIMIT);
        }
        long count = 0;
        boolean hasText = false;
        for (var block : source.blocks()) {
            if (block.text() == null) {
                throw invalidMaterial();
            }
            count += length(block.text()) + length(block.heading()) + length(block.locator());
            hasText |= !block.text().isBlank();
            if (block.tableCells() != null) {
                for (var row : block.tableCells()) {
                    for (String cell : row) {
                        count += length(cell);
                        hasText |= !cell.isBlank();
                    }
                }
            }
            if (count > MAX_SOURCE_CODE_POINTS) {
                throw new ChatModelFailure(ChatModelFailure.Kind.PAYLOAD_LIMIT);
            }
        }
        try {
            if (!hasText || !ConflictMaterialIdentity.structureDigest(source.blocks()).equals(source.structureDigest())) {
                throw invalidMaterial();
            }
        } catch (IllegalArgumentException failure) {
            throw invalidMaterial();
        }
        var view = new LinkedHashMap<String, Object>();
        view.put("role", source.role());
        view.put("documentId", Long.toString(source.documentId()));
        view.put("versionId", Long.toString(source.versionId()));
        view.put("parseTaskId", Long.toString(source.parseTaskId()));
        view.put("parseGeneration", Long.toString(source.parseGeneration()));
        view.put("parserIdentity", source.parserIdentity());
        view.put("structureDigest", source.structureDigest());
        view.put("applicabilityRevision", Long.toString(source.applicabilityRevision()));
        view.put("applicabilityKind", source.applicabilityKind());
        view.put("effectiveFrom", Objects.toString(source.effectiveFrom(), null));
        view.put("effectiveUntil", Objects.toString(source.effectiveUntil(), null));
        view.put("blocks", source.blocks());
        return view;
    }

    private static boolean isDigest(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }

    private static long length(String text) {
        return text == null ? 0 : text.codePointCount(0, text.length());
    }

    private static ChatModelFailure invalidMaterial() {
        return new ChatModelFailure(ChatModelFailure.Kind.PROTOCOL_INVALID);
    }

    /** 预算通过后只允许发送一次；保留用于核对结果的原始固定材料。 */
    public static final class Plan {
        private final ConflictAnalysisModel owner;
        private final ConflictProtocol.Run run;
        private final PreparedChatRequest request;
        private final AtomicBoolean sent = new AtomicBoolean();
        private final java.util.concurrent.atomic.AtomicReference<ModelEvent.FinalUsage> usage = new java.util.concurrent.atomic.AtomicReference<>();

        private Plan(ConflictAnalysisModel owner, ConflictProtocol.Run run, PreparedChatRequest request) {
            this.owner = owner;
            this.run = run;
            this.request = request;
        }

        public long reservationTokens() {
            return run.reservationTokens();
        }

        /** 最终统计已收到但流尚未关闭时，取消仍可独立保存该统计。 */
        public ConflictProtocol.Outcome observedUsage() {
            var value = usage.get();
            return value == null ? null : failure(ChatModelFailure.Kind.TIMEOUT, value);
        }
    }
}
