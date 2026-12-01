package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import com.zhishiku.kb.app.document.applicability.model.UntilKind;
import com.zhishiku.kb.app.document.diff.mapper.DocumentDiffMapper;
import com.zhishiku.kb.app.document.diff.model.SnapshotBlock;
import com.zhishiku.kb.app.document.diff.model.SnapshotHeader;
import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictSourceEntity;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.enums.conflict.ConflictSnapshotState;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictMaterialIdentity;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 发送材料前及执行许可轮询时重核固定来源、完整快照和当前访问资格。 */
@Service
@ConditionalOnProperty(prefix = "kb.document-conflict", name = "enabled", havingValue = "true")
public class ConflictPreflightService {
    private final ConflictAccess access;
    private final KnowledgeConflictMapper mapper;
    private final DocumentDiffMapper snapshots;
    private final ConflictSnapshotBinding binding;
    private final KnowledgeConflictProperties properties;

    public ConflictPreflightService(ConflictAccess access, KnowledgeConflictMapper mapper,
                                   DocumentDiffMapper snapshots, ObjectMapper json,
                                   KnowledgeConflictProperties properties) {
        this.access = access;
        this.mapper = mapper;
        this.snapshots = snapshots;
        this.binding = new ConflictSnapshotBinding(json);
        this.properties = properties;
    }

    @Transactional(timeout = 10)
    public PreparedPair prepare(String token, long checkId, long pairId) {
        try {
            LoadedPair loaded = load(token, checkId, pairId, false, null, null, null, null);
            var main = currentMaterial(loaded.mainAuthorization(), loaded.main());
            var reference = currentMaterial(loaded.referenceAuthorization(), loaded.reference());
            return new PreparedPair(checkId, pairId, loaded.pair().getExecutionId(), loaded.pair().getGeneration(),
                    loaded.pair().getDeadlineAt(), loaded.identity().userId(), loaded.identity().authEpoch(), main, reference);
        } catch (ConflictAccessFailure | ConflictPreflightFailure failed) {
            throw failed;
        } catch (RuntimeException unavailable) {
            throw dependencyFailure();
        }
    }

    /** 内部签名执行路径按检查持久化的本人及认证代次重新核验，不依赖原始用户令牌。 */
    @Transactional(timeout = 10)
    public PreparedPair prepare(long checkId, long pairId) {
        try {
            LoadedPair loaded = loadExecution(checkId, pairId, false, null, null);
            var main = currentMaterial(loaded.mainAuthorization(), loaded.main());
            var reference = currentMaterial(loaded.referenceAuthorization(), loaded.reference());
            return prepared(loaded, checkId, pairId, main, reference);
        } catch (ConflictAccessFailure | ConflictPreflightFailure failed) {
            throw failed;
        } catch (RuntimeException unavailable) {
            throw dependencyFailure();
        }
    }

    /** 模型生成期间周期调用；不返回正文，只确认原来源与许可仍成立。 */
    @Transactional(timeout = 10)
    public void requireCurrentPermit(String token, long checkId, long pairId, UUID executionId, long generation,
                                     long actorId, long authEpoch) {
        try {
            LoadedPair loaded = load(token, checkId, pairId, true, executionId, generation, actorId, authEpoch);
            currentMaterial(loaded.mainAuthorization(), loaded.main());
            currentMaterial(loaded.referenceAuthorization(), loaded.reference());
        } catch (ConflictAccessFailure | ConflictPreflightFailure failed) {
            throw failed;
        } catch (RuntimeException unavailable) {
            throw dependencyFailure();
        }
    }

    /** 每轮内部许可只用原 execution/generation、固定本人认证代次和当前资料授权核对。 */
    @Transactional(timeout = 10)
    public void requireCurrentPermit(long checkId, long pairId, UUID executionId, long generation) {
        try {
            LoadedPair loaded = loadExecution(checkId, pairId, true, executionId, generation);
            currentMaterial(loaded.mainAuthorization(), loaded.main());
            currentMaterial(loaded.referenceAuthorization(), loaded.reference());
        } catch (ConflictAccessFailure | ConflictPreflightFailure failed) {
            throw failed;
        } catch (RuntimeException unavailable) {
            throw dependencyFailure();
        }
    }

    private PreparedPair prepared(LoadedPair loaded, long checkId, long pairId, ConflictProtocol.Source main,
                                  ConflictProtocol.Source reference) {
        return new PreparedPair(checkId, pairId, loaded.pair().getExecutionId(), loaded.pair().getGeneration(),
                loaded.pair().getDeadlineAt(), loaded.identity().userId(), loaded.identity().authEpoch(), main, reference);
    }

    private LoadedPair loadExecution(long checkId, long pairId, boolean running,
                                     UUID executionId, Long generation) {
        ConflictCheckEntity check;
        try {
            check = mapper.lockForExecution(checkId, pairId);
        } catch (RuntimeException unavailable) {
            throw dependencyFailure();
        }
        if (check == null || check.getOwnerUserId() == null || check.getOwnerAuthEpoch() == null) {
            throw notReady();
        }
        ConflictAccess.CurrentIdentity identity = access.requireExecutionIdentity(check.getOwnerUserId(),
                check.getOwnerAuthEpoch());
        return loadExecution(identity, check, checkId, pairId, running, executionId, generation);
    }

    private LoadedPair loadExecution(ConflictAccess.CurrentIdentity identity, ConflictCheckEntity check,
                                     long checkId, long pairId, boolean running,
                                     UUID executionId, Long generation) {
        List<ConflictSourceEntity> sources;
        List<ConflictPairEntity> pairs;
        try {
            sources = mapper.sources(checkId);
            pairs = mapper.pairs(checkId);
        } catch (RuntimeException unavailable) {
            throw dependencyFailure();
        }
        return validateLoaded(identity, check, sources, pairs, checkId, pairId, running, executionId, generation);
    }

    private LoadedPair load(String token, long checkId, long pairId, boolean running,
                            UUID executionId, Long generation, Long expectedActorId, Long expectedAuthEpoch) {
        ConflictAccess.CurrentIdentity identity = access.currentIdentity(token);
        return load(identity, checkId, pairId, running, executionId, generation, expectedActorId, expectedAuthEpoch);
    }

    private LoadedPair load(ConflictAccess.CurrentIdentity identity, long checkId, long pairId, boolean running,
                            UUID executionId, Long generation, Long expectedActorId, Long expectedAuthEpoch) {
        if (expectedActorId != null && (identity.userId() != expectedActorId
                || identity.authEpoch() != expectedAuthEpoch)) {
            throw new ConflictAccessFailure(ConflictErrorCode.IDENTITY_INVALID, 401);
        }
        ConflictCheckEntity check;
        List<ConflictSourceEntity> sources;
        List<ConflictPairEntity> pairs;
        try {
            check = mapper.lockById(checkId, identity.userId());
            if (check == null) {
                throw new ConflictAccessFailure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404);
            }
            sources = mapper.sources(checkId);
            pairs = mapper.pairs(checkId);
        } catch (ConflictAccessFailure denied) {
            throw denied;
        } catch (RuntimeException unavailable) {
            throw dependencyFailure();
        }
        return validateLoaded(identity, check, sources, pairs, checkId, pairId, running, executionId, generation);
    }

    private LoadedPair validateLoaded(ConflictAccess.CurrentIdentity identity, ConflictCheckEntity check,
                                     List<ConflictSourceEntity> sources, List<ConflictPairEntity> pairs,
                                     long checkId, long pairId, boolean running,
                                     UUID executionId, Long generation) {
        if (check == null || check.getOwnerUserId() == null || check.getOwnerUserId() != identity.userId()) {
            throw new ConflictAccessFailure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404);
        }
        if (check.getOwnerAuthEpoch() == null || check.getOwnerAuthEpoch() != identity.authEpoch()) {
            throw new ConflictAccessFailure(ConflictErrorCode.IDENTITY_INVALID, 401);
        }
        if (check.getStatus() != ConflictCheckState.PENDING && check.getStatus() != ConflictCheckState.RUNNING) {
            throw notReady();
        }
        if (sources == null || pairs == null) {
            throw dependencyFailure();
        }
        ConflictPairEntity pair = pairs.stream().filter(row -> row.getId() != null && row.getId() == pairId)
                .findFirst().orElseThrow(ConflictPreflightService::notReady);
        if (pair.getCheckId() == null || pair.getCheckId() != checkId || pair.getExecutionId() == null
                || pair.getGeneration() == null) {
            throw dependencyFailure();
        }
        if (running) {
            if (pair.getStatus() != ConflictPairState.RUNNING || pair.getSendIntentAt() == null
                    || !pair.getExecutionId().equals(executionId) || !pair.getGeneration().equals(generation)) {
                throw notReady();
            }
        } else if (pair.getStatus() != ConflictPairState.PENDING || pair.getSendIntentAt() != null) {
            throw notReady();
        }

        ConflictSourceEntity main = sources.stream().filter(source -> source.getRole() == ConflictSourceRole.MAIN
                && source.getOrdinal() != null && source.getOrdinal() == 0).findFirst()
                .orElseThrow(ConflictPreflightService::dependencyFailure);
        ConflictSourceEntity reference = sources.stream().filter(source -> source.getId() != null
                        && source.getId().equals(pair.getReferenceSourceId())
                        && source.getRole() == ConflictSourceRole.REFERENCE)
                .findFirst().orElseThrow(ConflictPreflightService::dependencyFailure);
        if (main.getSnapshotState() != ConflictSnapshotState.AVAILABLE
                || reference.getSnapshotState() != ConflictSnapshotState.AVAILABLE) {
            throw sourceChanged();
        }
        List<ConflictAccess.AuthorizedSource> authorized = authorize(identity, main, reference);
        return new LoadedPair(identity, pair, main, reference, authorized.get(0), authorized.get(1));
    }

    private ConflictProtocol.Source currentMaterial(ConflictAccess.AuthorizedSource authorized,
                                                    ConflictSourceEntity expected) {
        SnapshotHeader header = readHeader(expected);
        if (snapshotState(header, expected.getVersionId()) != ConflictSnapshotState.AVAILABLE) {
            throw sourceChanged();
        }
        List<SnapshotBlock> blocks = readBlocks(expected.getVersionId());
        if (!validBlocks(blocks, header)) {
            throw sourceChanged();
        }
        ConflictSnapshotBinding.BoundSource bound;
        try {
            var origin = new ConflictSnapshotBinding.Origin(expected.getRole(), expected.getDocumentId(),
                    expected.getVersionId(), header.taskId(), header.executionGeneration(), header.parserName(),
                    header.parserVersion(), authorized.applicabilityRevision(),
                    applicabilityKind(authorized.untilKind()), authorized.effectiveFrom(), authorized.effectiveUntil());
            bound = binding.bind(origin, blocks);
        } catch (RuntimeException invalid) {
            throw sourceChanged();
        }
        if (bound.codePointCount() > properties.getSourceCodePointLimit()
                || !Objects.equals(expected.getParseTaskId(), header.taskId())
                || !Objects.equals(expected.getParseGeneration(), header.executionGeneration())
                || !Objects.equals(expected.getParserIdentity(),
                ConflictMaterialIdentity.parserIdentity(header.parserName(), header.parserVersion()))
                || !Objects.equals(expected.getStructureDigest(), bound.material().structureDigest())
                || !Objects.equals(expected.getInputDigest(), bound.inputDigest())) {
            throw sourceChanged();
        }
        return bound.material();
    }

    private List<ConflictAccess.AuthorizedSource> authorize(ConflictAccess.CurrentIdentity identity,
                                                            ConflictSourceEntity main,
                                                            ConflictSourceEntity reference) {
        try {
            List<ConflictAccess.AuthorizedSource> sources = access.authorizeCreate(identity, request(main),
                    List.of(request(reference)));
            if (sources.size() != 2) {
                throw dependencyFailure();
            }
            return sources;
        } catch (ConflictAccessFailure denied) {
            if (denied.errorCode() == ConflictErrorCode.SOURCE_CHANGED
                    || denied.errorCode() == ConflictErrorCode.NO_PUBLISHED_VERSION
                    || denied.errorCode() == ConflictErrorCode.SOURCE_UNAVAILABLE) {
                throw sourceChanged();
            }
            if (denied.errorCode() == ConflictErrorCode.DEPENDENCY_UNAVAILABLE) {
                throw dependencyFailure();
            }
            throw denied;
        } catch (ConflictPreflightFailure unavailable) {
            throw unavailable;
        } catch (RuntimeException unavailable) {
            throw dependencyFailure();
        }
    }

    private SnapshotHeader readHeader(ConflictSourceEntity source) {
        try {
            List<SnapshotHeader> rows = snapshots.headers(source.getDocumentId(), source.getVersionId(),
                    source.getVersionId());
            if (rows == null || rows.size() != 1 || rows.getFirst().versionId() != source.getVersionId()) {
                throw sourceChanged();
            }
            return rows.getFirst();
        } catch (ConflictPreflightFailure changed) {
            throw changed;
        } catch (RuntimeException unavailable) {
            throw dependencyFailure();
        }
    }

    private ConflictSnapshotState snapshotState(SnapshotHeader header, long versionId) {
        if (!header.available() || header.versionId() != versionId) {
            return ConflictSnapshotState.MISSING;
        }
        if (header.truncated()) {
            return ConflictSnapshotState.TRUNCATED;
        }
        if (header.blockCount() <= 0 || header.charCount() <= 0
                || header.blockCount() > properties.getSourceBlockLimit()
                || header.charCount() > properties.getSourceCodePointLimit() || header.taskId() <= 0
                || header.parserName() == null || header.parserName().isBlank()) {
            return ConflictSnapshotState.INVALID;
        }
        try {
            long bytes = snapshots.materialBytes(versionId);
            if (bytes < 0) {
                return ConflictSnapshotState.INVALID;
            }
            return bytes > properties.getRequestBytesLimit()
                    ? ConflictSnapshotState.TOO_LARGE : ConflictSnapshotState.AVAILABLE;
        } catch (RuntimeException unavailable) {
            throw dependencyFailure();
        }
    }

    private List<SnapshotBlock> readBlocks(long versionId) {
        try {
            return snapshots.blocks(versionId);
        } catch (RuntimeException unavailable) {
            throw dependencyFailure();
        }
    }

    private boolean validBlocks(List<SnapshotBlock> blocks, SnapshotHeader header) {
        if (blocks == null || blocks.size() != header.blockCount()) {
            return false;
        }
        long textCodePoints = 0;
        for (int index = 0; index < blocks.size(); index++) {
            SnapshotBlock block = blocks.get(index);
            if (block == null || block.index() != index || block.text() == null || block.text().isBlank()) {
                return false;
            }
            textCodePoints += block.text().codePointCount(0, block.text().length());
        }
        return textCodePoints == header.charCount();
    }

    private static ConflictAccess.SourceRequest request(ConflictSourceEntity source) {
        return new ConflictAccess.SourceRequest(source.getDocumentId(), source.getVersionId(),
                source.getApplicabilityRevision());
    }

    private static ConflictApplicabilityKind applicabilityKind(UntilKind kind) {
        return switch (kind) {
            case UNDECLARED -> ConflictApplicabilityKind.UNDECLARED;
            case OPEN_ENDED -> ConflictApplicabilityKind.OPEN_ENDED;
            case DATE -> ConflictApplicabilityKind.DATE;
        };
    }

    private static ConflictPreflightFailure sourceChanged() {
        return new ConflictPreflightFailure(ConflictPreflightFailure.Reason.SOURCE_CHANGED);
    }

    private static ConflictPreflightFailure notReady() {
        return new ConflictPreflightFailure(ConflictPreflightFailure.Reason.EXECUTION_NOT_READY);
    }

    private static ConflictPreflightFailure dependencyFailure() {
        return new ConflictPreflightFailure(ConflictPreflightFailure.Reason.DEPENDENCY_UNAVAILABLE);
    }

    public record PreparedPair(
            long checkId,
            long pairId,
            UUID executionId,
            long generation,
            java.time.OffsetDateTime deadline,
            long actorId,
            long authEpoch,
            ConflictProtocol.Source main,
            ConflictProtocol.Source reference
    ) {
        @Override
        public String toString() {
            return "PreparedConflictPair[checkId=" + checkId + ", pairId=" + pairId + "]";
        }
    }

    private record LoadedPair(
            ConflictAccess.CurrentIdentity identity,
            ConflictPairEntity pair,
            ConflictSourceEntity main,
            ConflictSourceEntity reference,
            ConflictAccess.AuthorizedSource mainAuthorization,
            ConflictAccess.AuthorizedSource referenceAuthorization
    ) {
    }
}
