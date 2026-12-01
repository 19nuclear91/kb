package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.auth.service.AuthService;
import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import com.zhishiku.kb.app.document.applicability.model.UntilKind;
import com.zhishiku.kb.app.document.diff.mapper.DocumentDiffMapper;
import com.zhishiku.kb.app.document.diff.model.SnapshotBlock;
import com.zhishiku.kb.app.document.diff.model.SnapshotHeader;
import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictCommandReceiptEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictRequestTombstoneEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictSourceEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictUsageEntity;
import com.zhishiku.kb.app.domain.dto.conflict.ConflictAcceptedEvent;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandType;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.enums.conflict.ConflictResultReason;
import com.zhishiku.kb.app.enums.conflict.ConflictSnapshotState;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.api.ApiException;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictMaterialIdentity;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictSettlementStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import com.zhishiku.kb.common.security.IdentityException;
import org.springframework.stereotype.Service;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 原子受理固定比较范围；同一创建意图只创建一组来源、执行对和用量事实。 */
@Service
public class ConflictCreateService {
    private final ConflictAccess access;
    private final KnowledgeConflictMapper mapper;
    private final DocumentDiffMapper snapshots;
    private final ConflictSnapshotBinding binding;
    private final AuthService auth;
    private final KnowledgeConflictProperties properties;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    public ConflictCreateService(ConflictAccess access, KnowledgeConflictMapper mapper, DocumentDiffMapper snapshots,
                                 ObjectMapper json, AuthService auth, KnowledgeConflictProperties properties,
                                 ApplicationEventPublisher events) {
        this.access = access;
        this.mapper = mapper;
        this.snapshots = snapshots;
        this.binding = new ConflictSnapshotBinding(json);
        this.auth = auth;
        this.properties = properties;
        this.clock = Clock.systemUTC();
        this.events = events;
    }

    @Transactional(timeout = 10)
    public ConflictViews.Accepted create(String token, ConflictRequests.Create request) {
        try {
            return createBound(token, request);
        } catch (ConflictAccessFailure denied) {
            throw denied;
        } catch (RuntimeException unavailable) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
    }

    private ConflictViews.Accepted createBound(String token, ConflictRequests.Create request) {
        if (!properties.isEnabled()) {
            throw failure(ConflictErrorCode.FEATURE_DISABLED, 503);
        }
        ParsedCreate parsed = parse(request);
        ConflictAccess.CurrentIdentity identity = access.currentIdentity(token);
        String requestHash = ConflictCommandDigest.request(request.requestId());
        String payloadHash = ConflictCommandDigest.create(identity.userId(), parsed.main(), parsed.references());
        lockRequest(requestHash);

        ConflictAccess.CurrentIdentity current = access.currentIdentity(token);
        if (!identity.equals(current)) {
            throw failure(ConflictErrorCode.IDENTITY_INVALID, 401);
        }
        ConflictRequestTombstoneEntity tombstone = mapper.tombstone(requestHash);
        if (tombstone != null) {
            throw failure(ConflictErrorCode.REQUEST_RETIRED, 409);
        }
        ConflictCheckEntity previous = mapper.findByCreateRequest(requestHash);
        if (previous != null) {
            return replay(previous, identity.userId(), requestHash, payloadHash);
        }
        if (!properties.isAccepting()) {
            throw failure(ConflictErrorCode.FEATURE_DISABLED, 503);
        }
        if (mapper.commandExists(requestHash)) {
            throw failure(ConflictErrorCode.IDEMPOTENCY_CONFLICT, 409);
        }

        List<ConflictAccess.AuthorizedSource> authorized = access.authorizeCreate(current, parsed.main(),
                parsed.references());
        long departmentId = quotaDepartment(identity.userId());
        OffsetDateTime now = now();
        ConflictCheckEntity check = newCheck(identity.userId(), identity.authEpoch(), requestHash, payloadHash, now);
        if (mapper.insertCheck(check) != 1 || check.getId() == null) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }

        List<ConflictSourceEntity> sources = captureSources(check.getId(), authorized, now);
        if (sources.size() != authorized.size()) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
        for (ConflictSourceEntity source : sources) {
            if (mapper.insertSource(source) != 1 || source.getId() == null) {
                throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
            }
        }

        ConflictSourceEntity main = sources.getFirst();
        boolean allPairsUnavailable = true;
        for (int index = 1; index < sources.size(); index++) {
            ConflictResultReason unavailable = unavailableReason(main, sources.get(index));
            allPairsUnavailable &= unavailable != null;
            persistPair(check.getId(), sources.get(index), departmentId, now, unavailable);
        }
        if (allPairsUnavailable) {
            OffsetDateTime finishedAt = now();
            if (mapper.finishUnavailableCheck(check.getId(), finishedAt, finishedAt.plusDays(180)) != 1) {
                throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
            }
            check.setStatus(ConflictCheckState.INCOMPLETE);
            check.setFinishedAt(finishedAt);
            check.setContentExpiresAt(finishedAt.plusDays(180));
        }
        persistCreateReceipt(requestHash, payloadHash, identity.userId(), check.getId(), now);
        if (!allPairsUnavailable) {
            events.publishEvent(new ConflictAcceptedEvent(check.getId()));
        }
        return accepted(check);
    }

    private void lockRequest(String requestHash) {
        try {
            if (mapper.lockRequest("knowledge-conflict:request:" + requestHash) != 1) {
                throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
            }
        } catch (ConflictAccessFailure denied) {
            throw denied;
        } catch (RuntimeException unavailable) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
    }

    private ConflictViews.Accepted replay(ConflictCheckEntity previous, long actorId, String requestHash,
                                          String payloadHash) {
        if (!actorIdEquals(previous, actorId)) {
            throw failure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404);
        }
        if (!payloadHash.equals(previous.getPayloadHash())) {
            throw failure(ConflictErrorCode.IDEMPOTENCY_CONFLICT, 409);
        }
        ConflictCommandReceiptEntity receipt;
        try {
            receipt = mapper.commandReceipt(requestHash, actorId);
        } catch (RuntimeException unavailable) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
        if (receipt == null || receipt.getCommandType() != ConflictCommandType.CREATE
                || !payloadHash.equals(receipt.getPayloadHash()) || !previous.getId().toString().equals(
                receipt.getTargetOpaqueId())) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
        return accepted(previous);
    }

    private List<ConflictSourceEntity> captureSources(long checkId,
                                                      List<ConflictAccess.AuthorizedSource> authorized,
                                                      OffsetDateTime now) {
        List<ConflictSourceEntity> result = new ArrayList<>(authorized.size());
        for (ConflictAccess.AuthorizedSource source : authorized) {
            SnapshotHeader header = snapshotHeader(source);
            ConflictSnapshotState state = snapshotState(source, header);
            ConflictSnapshotBinding.BoundSource bound = null;
            if (state == ConflictSnapshotState.AVAILABLE) {
                List<SnapshotBlock> blocks = snapshotBlocks(source, header);
                if (!validBlocks(blocks, header)) {
                    state = ConflictSnapshotState.INVALID;
                } else {
                    ConflictSnapshotBinding.Origin origin = new ConflictSnapshotBinding.Origin(source.role(),
                            source.documentId(), source.versionId(), header.taskId(), header.executionGeneration(),
                            header.parserName(), header.parserVersion(), source.applicabilityRevision(),
                            applicabilityKind(source.untilKind()), source.effectiveFrom(), source.effectiveUntil());
                    try {
                        bound = binding.bind(origin, blocks);
                        if (bound.codePointCount() > properties.getSourceCodePointLimit()) {
                            state = ConflictSnapshotState.TOO_LARGE;
                            bound = null;
                        }
                    } catch (RuntimeException invalid) {
                        state = ConflictSnapshotState.INVALID;
                    }
                }
            }
            ConflictSourceEntity row = sourceRow(checkId, source, header, state, bound, now);
            result.add(row);
        }
        return result;
    }

    private SnapshotHeader snapshotHeader(ConflictAccess.AuthorizedSource source) {
        try {
            List<SnapshotHeader> headers = snapshots.headers(source.documentId(), source.versionId(),
                    source.versionId());
            if (headers == null || headers.size() != 1) {
                throw failure(ConflictErrorCode.SOURCE_UNAVAILABLE, 409);
            }
            SnapshotHeader header = headers.getFirst();
            if (header.versionId() != source.versionId()) {
                throw failure(ConflictErrorCode.SOURCE_UNAVAILABLE, 409);
            }
            return header;
        } catch (ConflictAccessFailure denied) {
            throw denied;
        } catch (RuntimeException unavailable) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
    }

    private ConflictSnapshotState snapshotState(ConflictAccess.AuthorizedSource source, SnapshotHeader header) {
        if (!header.available()) {
            return ConflictSnapshotState.MISSING;
        }
        if (header.truncated()) {
            return ConflictSnapshotState.TRUNCATED;
        }
        if (header.blockCount() == 0 && header.charCount() == 0) {
            return ConflictSnapshotState.EMPTY;
        }
        if (header.blockCount() == 0 || header.charCount() == 0) {
            return ConflictSnapshotState.INVALID;
        }
        if (header.blockCount() < 0 || header.blockCount() > properties.getSourceBlockLimit()
                || header.charCount() < 0 || header.charCount() > properties.getSourceCodePointLimit()
                || header.taskId() <= 0 || header.parserName() == null || header.parserName().isBlank()) {
            return header.blockCount() > properties.getSourceBlockLimit()
                    || header.charCount() > properties.getSourceCodePointLimit()
                    ? ConflictSnapshotState.TOO_LARGE : ConflictSnapshotState.INVALID;
        }
        long materialBytes;
        try {
            materialBytes = snapshots.materialBytes(source.versionId());
        } catch (RuntimeException unavailable) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
        if (materialBytes < 0) {
            return ConflictSnapshotState.INVALID;
        }
        if (materialBytes > properties.getRequestBytesLimit()) {
            return ConflictSnapshotState.TOO_LARGE;
        }
        return ConflictSnapshotState.AVAILABLE;
    }

    private List<SnapshotBlock> snapshotBlocks(ConflictAccess.AuthorizedSource source, SnapshotHeader header) {
        try {
            return snapshots.blocks(source.versionId());
        } catch (RuntimeException unavailable) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
    }

    private static boolean validBlocks(List<SnapshotBlock> blocks, SnapshotHeader header) {
        if (blocks == null || blocks.size() != header.blockCount()) {
            return false;
        }
        long codePoints = 0;
        for (int index = 0; index < blocks.size(); index++) {
            SnapshotBlock block = blocks.get(index);
            if (block == null || block.index() != index || block.text() == null || block.text().isBlank()) {
                return false;
            }
            codePoints += block.text().codePointCount(0, block.text().length());
        }
        return codePoints == header.charCount();
    }

    private ConflictSourceEntity sourceRow(long checkId, ConflictAccess.AuthorizedSource source,
                                           SnapshotHeader header, ConflictSnapshotState state,
                                           ConflictSnapshotBinding.BoundSource bound,
                                           OffsetDateTime now) {
        var row = new ConflictSourceEntity();
        row.setCheckId(checkId);
        row.setRole(source.role());
        row.setOrdinal(source.ordinal());
        row.setDocumentId(source.documentId());
        row.setVersionId(source.versionId());
        row.setSnapshotState(state);
        if (state == ConflictSnapshotState.AVAILABLE) {
            row.setParseTaskId(header.taskId());
            row.setParseGeneration(header.executionGeneration());
            row.setParserIdentity(ConflictMaterialIdentity.parserIdentity(header.parserName(), header.parserVersion()));
            row.setStructureDigest(bound.material().structureDigest());
            row.setInputDigest(bound.inputDigest());
        }
        row.setApplicabilityRevision(source.applicabilityRevision());
        row.setApplicabilityKind(applicabilityKind(source.untilKind()));
        row.setEffectiveFrom(source.effectiveFrom());
        row.setEffectiveUntil(source.effectiveUntil());
        row.setCreatedAt(now);
        return row;
    }

    private void persistPair(long checkId, ConflictSourceEntity reference, long departmentId, OffsetDateTime now,
                             ConflictResultReason unavailableReason) {
        UUID executionId = UUID.randomUUID();
        UUID usageId = UUID.randomUUID();
        var usage = new ConflictUsageEntity();
        usage.setUsageId(usageId);
        usage.setExecutionDigest(ConflictCommandDigest.request(executionId));
        usage.setDepartmentId(departmentId);
        usage.setFormatIdentity(ConflictProtocol.FORMAT_IDENTITY);
        usage.setReservationTokens(0L);
        usage.setUsageStatus(ConflictUsageStatus.NOT_INVOKED);
        usage.setSettlementStatus(ConflictSettlementStatus.NOT_REQUIRED);
        usage.setCreatedAt(now);
        if (unavailableReason != null) {
            usage.setExecutionFinalizedAt(now);
        }
        if (mapper.insertUsage(usage) != 1) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }

        var pair = new ConflictPairEntity();
        pair.setCheckId(checkId);
        pair.setReferenceSourceId(reference.getId());
        pair.setExecutionId(executionId);
        pair.setUsageId(usageId);
        pair.setGeneration(1L);
        pair.setStatus(unavailableReason == null ? ConflictPairState.PENDING : ConflictPairState.UNAVAILABLE);
        pair.setFailureCode(unavailableReason);
        // 排队时保存整次检查的最迟截止时间，实际发送时再缩短至单对期限。
        pair.setDeadlineAt(now.plusSeconds(properties.getCheckTimeoutSeconds()));
        if (unavailableReason != null) {
            pair.setFinishedAt(now);
        }
        if (mapper.insertPair(pair) != 1) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
    }

    private static ConflictResultReason unavailableReason(ConflictSourceEntity main,
                                                          ConflictSourceEntity reference) {
        ConflictResultReason mainReason = unavailableReason(main.getSnapshotState());
        return mainReason == null ? unavailableReason(reference.getSnapshotState()) : mainReason;
    }

    private static ConflictResultReason unavailableReason(ConflictSnapshotState state) {
        return switch (state) {
            case AVAILABLE -> null;
            case MISSING -> ConflictResultReason.SNAPSHOT_MISSING;
            case TRUNCATED -> ConflictResultReason.SNAPSHOT_TRUNCATED;
            case EMPTY -> ConflictResultReason.SNAPSHOT_EMPTY;
            case TOO_LARGE -> ConflictResultReason.INPUT_TOO_LARGE;
            case INVALID -> ConflictResultReason.SNAPSHOT_INVALID;
        };
    }

    private void persistCreateReceipt(String requestHash, String payloadHash, long actorId, long checkId,
                                      OffsetDateTime now) {
        var receipt = new ConflictCommandReceiptEntity();
        receipt.setRequestHash(requestHash);
        receipt.setCommandType(ConflictCommandType.CREATE);
        receipt.setPayloadHash(payloadHash);
        receipt.setState(ConflictCommandState.ACCEPTED);
        receipt.setTargetOpaqueId(Long.toString(checkId));
        receipt.setCheckId(checkId);
        receipt.setOwnerUserId(actorId);
        receipt.setCreatedAt(now);
        if (mapper.insertCommandReceipt(receipt) != 1) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
    }

    private ConflictCheckEntity newCheck(long actorId, long authEpoch, String requestHash, String payloadHash,
                                         OffsetDateTime now) {
        var check = new ConflictCheckEntity();
        check.setOwnerUserId(actorId);
        check.setOwnerAuthEpoch(authEpoch);
        check.setCreateRequestHash(requestHash);
        check.setPayloadHash(payloadHash);
        check.setStatus(ConflictCheckState.PENDING);
        check.setCreatedAt(now);
        check.setConfigFingerprint(configurationFingerprint());
        return check;
    }

    private long quotaDepartment(long actorId) {
        try {
            return auth.quotaPrincipal(actorId).departmentId();
        } catch (IdentityException invalid) {
            throw new ConflictAccessFailure(ConflictErrorCode.IDENTITY_INVALID, invalid.httpStatus());
        } catch (ApiException unavailable) {
            throw failure(unavailable.httpStatus() == 403 ? ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND
                    : ConflictErrorCode.DEPENDENCY_UNAVAILABLE, unavailable.httpStatus());
        } catch (RuntimeException unavailable) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
    }

    private ParsedCreate parse(ConflictRequests.Create request) {
        if (request == null || request.requestId() == null || request.main() == null
                || request.references() == null || request.references().isEmpty()) {
            throw failure(ConflictErrorCode.VALIDATION_FAILED, 400);
        }
        if (request.references().size() > properties.getReferenceLimit()) {
            throw failure(ConflictErrorCode.REFERENCE_LIMIT_EXCEEDED, 400);
        }
        ConflictAccess.SourceRequest main = parse(request.main());
        List<ConflictAccess.SourceRequest> references = request.references().stream().map(this::parse).toList();
        return new ParsedCreate(main, references);
    }

    private ConflictAccess.SourceRequest parse(ConflictRequests.SourceSelection source) {
        if (source == null) {
            throw failure(ConflictErrorCode.VALIDATION_FAILED, 400);
        }
        return new ConflictAccess.SourceRequest(positiveId(source.documentId()), positiveId(source.versionId()),
                nonNegativeId(source.applicabilityRevision()));
    }

    private static long positiveId(String value) {
        long parsed = decimal(value, false);
        if (parsed <= 0) {
            throw failure(ConflictErrorCode.VALIDATION_FAILED, 400);
        }
        return parsed;
    }

    private static long nonNegativeId(String value) {
        return decimal(value, true);
    }

    private static long decimal(String value, boolean allowZero) {
        if (value == null || !(allowZero ? value.matches("0|[1-9][0-9]{0,18}")
                : value.matches("[1-9][0-9]{0,18}"))) {
            throw failure(ConflictErrorCode.VALIDATION_FAILED, 400);
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            throw failure(ConflictErrorCode.VALIDATION_FAILED, 400);
        }
    }

    private String configurationFingerprint() {
        String input = String.join("|", ConflictProtocol.PROTOCOL_VERSION,
                Integer.toString(properties.getReservationTokens()),
                Integer.toString(properties.getReferenceLimit()),
                Integer.toString(properties.getSourceCodePointLimit()), Integer.toString(properties.getSourceBlockLimit()),
                Integer.toString(properties.getRequestBytesLimit()), Integer.toString(properties.getOutputTokenLimit()),
                Integer.toString(properties.getResponseBytesLimit()), Integer.toString(properties.getResultBytesLimit()),
                Integer.toString(properties.getFindingLimit()), Integer.toString(properties.getPairTimeoutSeconds()),
                Integer.toString(properties.getCheckTimeoutSeconds()), Integer.toString(properties.getPermitPollIntervalMs()));
        return ConflictCommandDigest.text(input);
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static ConflictApplicabilityKind applicabilityKind(UntilKind kind) {
        return switch (kind) {
            case UNDECLARED -> ConflictApplicabilityKind.UNDECLARED;
            case OPEN_ENDED -> ConflictApplicabilityKind.OPEN_ENDED;
            case DATE -> ConflictApplicabilityKind.DATE;
        };
    }

    private static ConflictViews.Accepted accepted(ConflictCheckEntity check) {
        return new ConflictViews.Accepted(Long.toString(check.getId()), check.getStatus(), check.getCreatedAt());
    }

    private static boolean actorIdEquals(ConflictCheckEntity check, long actorId) {
        return check.getOwnerUserId() != null && check.getOwnerUserId() == actorId;
    }

    private static ConflictAccessFailure failure(ConflictErrorCode code, int status) {
        return new ConflictAccessFailure(code, status);
    }

    private record ParsedCreate(
            ConflictAccess.SourceRequest main,
            List<ConflictAccess.SourceRequest> references
    ) {
    }
}
