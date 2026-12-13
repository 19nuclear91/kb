package com.zhishiku.kb.app.knowledgegap.service;

import com.zhishiku.kb.app.auth.service.AuditScope;
import com.zhishiku.kb.app.auth.service.IdentityAuditService;
import com.zhishiku.kb.app.knowledgegap.mapper.KnowledgeGapTopicMapper;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicInputs;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicRows;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicViews;
import com.zhishiku.kb.common.api.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/** 全局主题目录写入在一个短事务内完成权限复核、版本推进、幂等回执和安全审计。 */
@Service
public class KnowledgeGapTopicCatalogService {
    private final KnowledgeGapTopicAccess access;
    private final KnowledgeGapTopicMapper mapper;
    private final IdentityAuditService audit;

    public KnowledgeGapTopicCatalogService(KnowledgeGapTopicAccess access, KnowledgeGapTopicMapper mapper,
                                           IdentityAuditService audit) {
        this.access = access;
        this.mapper = mapper;
        this.audit = audit;
    }

    @Transactional(readOnly = true, timeout = 3)
    public List<KnowledgeGapTopicViews.Topic> list() {
        return KnowledgeGapFailures.guarded(() -> {
            access.requireManage();
            List<KnowledgeGapTopicRows.Topic> rows = mapper.list();
            if (rows == null) {
                throw KnowledgeGapFailures.unavailable();
            }
            return rows.stream().map(KnowledgeGapTopicCatalogService::view).toList();
        });
    }

    @Transactional(timeout = 5)
    public KnowledgeGapTopicViews.Receipt create(KnowledgeGapTopicInputs.Create input, String rawRequestId) {
        return KnowledgeGapFailures.guarded(() -> {
            if (input == null) {
                throw KnowledgeGapTopicInputs.invalid();
            }
            long actor = access.requireManage();
            String requestId = KnowledgeGapTopicInputs.requestId(rawRequestId);
            long catalogRevision = lockCatalog(actor);

            String operation = "CREATE";
            String digest = digest(operation, actor, null, null, input.name(), null);
            KnowledgeGapTopicRows.Command previous = mapper.command(requestId);
            if (previous != null) {
                return replay(previous, actor, operation, null, null, digest);
            }
            requireCatalogCanAdvance(catalogRevision);

            KnowledgeGapTopicRows.Topic topic = mapper.insertTopic(input.name(), actor);
            if (topic == null) {
                throw ApiException.conflict("该主题名称已被启用或停用主题使用");
            }
            requireCreatedTopic(topic, actor, input.name());
            advanceCatalogRevision(catalogRevision);
            var receipt = new KnowledgeGapTopicViews.Receipt(topic.id(), topic.version(), false);
            saveCommand(requestId, actor, operation, null, null, digest, receipt);
            audit.appendSuccess(AuditScope.KNOWLEDGE_GAP_TOPIC_CREATE, requestId, actor, topic.id(), "create",
                    "{}", auditState(topic, true));
            return receipt;
        });
    }

    @Transactional(timeout = 5)
    public KnowledgeGapTopicViews.Receipt rename(long topicId, KnowledgeGapTopicInputs.Rename input,
                                                  String rawRequestId) {
        return KnowledgeGapFailures.guarded(() -> {
            KnowledgeGapTopicInputs.positiveId(Long.toString(topicId));
            if (input == null) {
                throw KnowledgeGapTopicInputs.invalid();
            }
            long actor = access.requireManage();
            String requestId = KnowledgeGapTopicInputs.requestId(rawRequestId);
            long catalogRevision = lockCatalog(actor);

            String operation = "RENAME";
            String digest = digest(operation, actor, topicId, input.expectedVersion(), input.name(), null);
            KnowledgeGapTopicRows.Command previous = mapper.command(requestId);
            if (previous != null) {
                return replay(previous, actor, operation, topicId, input.expectedVersion(), digest);
            }

            KnowledgeGapTopicRows.Topic before = mapper.lock(topicId);
            requireCurrent(before, topicId, input.expectedVersion());
            if (before.name().equals(input.name())) {
                throw ApiException.conflict("主题名称没有变化");
            }
            KnowledgeGapTopicRows.Topic owner = mapper.findByName(input.name());
            if (owner != null && owner.id() != topicId) {
                throw ApiException.conflict("该主题名称已被启用或停用主题使用");
            }
            requireCatalogCanAdvance(catalogRevision);
            long nextVersion = nextVersion(before.version());
            KnowledgeGapTopicRows.Topic after = mapper.rename(topicId, input.expectedVersion(), input.name());
            requireUpdatedTopic(after, before, input.name(), nextVersion, before.enabled());
            advanceCatalogRevision(catalogRevision);
            var receipt = new KnowledgeGapTopicViews.Receipt(topicId, nextVersion, false);
            saveCommand(requestId, actor, operation, topicId, input.expectedVersion(), digest, receipt);
            audit.appendSuccess(AuditScope.KNOWLEDGE_GAP_TOPIC_UPDATE, requestId, actor, topicId, "rename",
                    auditState(before, false), auditState(after, true));
            return receipt;
        });
    }

    @Transactional(timeout = 5)
    public KnowledgeGapTopicViews.Receipt setEnabled(long topicId, KnowledgeGapTopicInputs.Enabled input,
                                                      String rawRequestId) {
        return KnowledgeGapFailures.guarded(() -> {
            KnowledgeGapTopicInputs.positiveId(Long.toString(topicId));
            if (input == null) {
                throw KnowledgeGapTopicInputs.invalid();
            }
            long actor = access.requireManage();
            String requestId = KnowledgeGapTopicInputs.requestId(rawRequestId);
            long catalogRevision = lockCatalog(actor);

            String operation = input.enabled() ? "ENABLE" : "DISABLE";
            String digest = digest(operation, actor, topicId, input.expectedVersion(), null, input.enabled());
            KnowledgeGapTopicRows.Command previous = mapper.command(requestId);
            if (previous != null) {
                return replay(previous, actor, operation, topicId, input.expectedVersion(), digest);
            }

            KnowledgeGapTopicRows.Topic before = mapper.lock(topicId);
            requireCurrent(before, topicId, input.expectedVersion());
            if (before.enabled() == input.enabled()) {
                throw ApiException.conflict("主题当前状态与请求一致");
            }
            requireCatalogCanAdvance(catalogRevision);
            long nextVersion = nextVersion(before.version());
            KnowledgeGapTopicRows.Topic after = mapper.setEnabled(topicId, input.expectedVersion(), input.enabled());
            requireUpdatedTopic(after, before, before.name(), nextVersion, input.enabled());
            advanceCatalogRevision(catalogRevision);
            var receipt = new KnowledgeGapTopicViews.Receipt(topicId, nextVersion, false);
            saveCommand(requestId, actor, operation, topicId, input.expectedVersion(), digest, receipt);
            audit.appendSuccess(AuditScope.KNOWLEDGE_GAP_TOPIC_UPDATE, requestId, actor, topicId,
                    input.enabled() ? "enable" : "disable", auditState(before, false), auditState(after, false));
            return receipt;
        });
    }

    private void recheck(long expectedActor) {
        if (access.requireManage() != expectedActor) {
            throw ApiException.forbidden("主题目录管理资格已变化");
        }
    }

    private long lockCatalog(long actor) {
        if (mapper.lockCatalog() != 1) {
            throw KnowledgeGapFailures.unavailable();
        }
        recheck(actor);
        Long revision = mapper.catalogRevision();
        if (revision == null || revision < 0) {
            throw KnowledgeGapFailures.unavailable();
        }
        return revision;
    }

    private static void requireCatalogCanAdvance(long revision) {
        if (revision == Long.MAX_VALUE) {
            throw ApiException.conflict("全局主题目录修订无法继续递增");
        }
    }

    private void advanceCatalogRevision(long expectedRevision) {
        if (mapper.advanceCatalogRevision(expectedRevision) != 1) {
            throw KnowledgeGapFailures.unavailable();
        }
    }

    private static void requireCreatedTopic(KnowledgeGapTopicRows.Topic topic, long actor, String name) {
        if (topic.id() <= 0 || topic.version() != 0 || !topic.enabled() || topic.createdBy() != actor
                || !Objects.equals(topic.name(), name) || topic.createdAt() == null || topic.updatedAt() == null) {
            throw KnowledgeGapFailures.unavailable();
        }
    }

    private static void requireCurrent(KnowledgeGapTopicRows.Topic topic, long topicId, long expectedVersion) {
        if (topic == null || topic.id() != topicId) {
            throw ApiException.notFound("知识问题主题不存在");
        }
        if (topic.version() != expectedVersion) {
            throw ApiException.conflict("主题目录版本已变化，请重新读取");
        }
    }

    private static void requireUpdatedTopic(KnowledgeGapTopicRows.Topic after, KnowledgeGapTopicRows.Topic before,
                                            String expectedName, long expectedVersion, boolean expectedEnabled) {
        if (after == null || after.id() != before.id() || !Objects.equals(after.name(), expectedName)
                || after.version() != expectedVersion || after.enabled() != expectedEnabled
                || after.createdBy() != before.createdBy() || !Objects.equals(after.createdAt(), before.createdAt())
                || after.updatedAt() == null || after.updatedAt().isBefore(before.updatedAt())) {
            throw KnowledgeGapFailures.unavailable();
        }
    }

    private static long nextVersion(long version) {
        if (version < 0 || version == Long.MAX_VALUE) {
            throw ApiException.conflict("主题目录版本无法继续递增");
        }
        return version + 1;
    }

    private static KnowledgeGapTopicViews.Receipt replay(KnowledgeGapTopicRows.Command previous, long actor,
                                                          String operation, Long topicId, Long expectedVersion,
                                                          String digest) {
        if (previous.actorUserId() != actor || !Objects.equals(previous.operation(), operation)
                || !Objects.equals(previous.topicId(), topicId)
                || !Objects.equals(previous.expectedVersion(), expectedVersion)
                || !Objects.equals(previous.inputDigest(), digest) || previous.resultTopicId() <= 0
                || previous.resultVersion() < 0) {
            throw ApiException.conflict("请求标识已绑定其他主题目录操作");
        }
        return new KnowledgeGapTopicViews.Receipt(previous.resultTopicId(), previous.resultVersion(), true);
    }

    private void saveCommand(String requestId, long actor, String operation, Long topicId, Long expectedVersion,
                             String digest, KnowledgeGapTopicViews.Receipt receipt) {
        var command = new KnowledgeGapTopicRows.Command(requestId, actor, operation, topicId, expectedVersion, digest,
                receipt.topicId(), receipt.resultVersion());
        if (mapper.insertCommand(command) != 1) {
            throw KnowledgeGapFailures.unavailable();
        }
    }

    private static String digest(String operation, long actor, Long topicId, Long expectedVersion,
                                 String name, Boolean enabled) {
        String value = String.join("\u0000", "KNOWLEDGE_GAP_TOPIC_V1", operation, Long.toString(actor),
                topicId == null ? "" : topicId.toString(), expectedVersion == null ? "" : expectedVersion.toString(),
                name == null ? "" : name, enabled == null ? "" : enabled.toString());
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException unavailable) {
            throw KnowledgeGapFailures.unavailable();
        }
    }

    private static String auditState(KnowledgeGapTopicRows.Topic topic, boolean nameChanged) {
        return "{\"topicId\":" + topic.id() + ",\"enabled\":" + topic.enabled()
                + ",\"version\":" + topic.version() + ",\"nameChanged\":" + nameChanged + "}";
    }

    private static KnowledgeGapTopicViews.Topic view(KnowledgeGapTopicRows.Topic topic) {
        if (topic == null || topic.id() <= 0 || topic.version() < 0 || topic.createdBy() <= 0
                || topic.createdAt() == null || topic.updatedAt() == null) {
            throw KnowledgeGapFailures.unavailable();
        }
        String name = KnowledgeGapTopicInputs.normalizeName(topic.name());
        if (!name.equals(topic.name()) || topic.updatedAt().isBefore(topic.createdAt())) {
            throw KnowledgeGapFailures.unavailable();
        }
        return new KnowledgeGapTopicViews.Topic(topic.id(), name, topic.enabled(), topic.version(),
                topic.createdAt(), topic.updatedAt());
    }
}
