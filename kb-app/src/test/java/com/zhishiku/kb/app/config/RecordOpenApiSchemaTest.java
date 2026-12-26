package com.zhishiku.kb.app.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.domain.req.subscription.SubscriptionRequests;
import com.zhishiku.kb.app.domain.vo.subscription.KnowledgeViews;
import com.zhishiku.kb.app.domain.vo.subscription.SubscriptionViews;
import com.zhishiku.kb.app.document.model.DocumentSecurityLevelChange;
import com.zhishiku.kb.app.document.model.DocumentSecurityLevelResult;
import com.zhishiku.kb.app.document.model.DocumentSecurityLevelState;
import com.zhishiku.kb.app.embedding.model.EmbeddingProfileView;
import com.zhishiku.kb.app.embedding.model.EmbeddingReceipt;
import com.zhishiku.kb.app.embedding.model.EmbeddingViews;
import com.zhishiku.kb.app.auth.model.RoleBindingDeadlineResult;
import com.zhishiku.kb.app.auth.model.PermissionSummary;
import com.zhishiku.kb.app.auth.model.RoleDetail;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewItem;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewCommandRequest;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewCommandResult;
import com.zhishiku.kb.app.auth.model.UserRoleBindingSummary;
import com.zhishiku.kb.app.auth.web.dto.RoleAssignmentRequest;
import com.zhishiku.kb.app.auth.web.dto.RoleBindingDeadlineRequest;
import com.zhishiku.kb.app.search.embedding.EmbeddingInstanceReadiness;
import com.zhishiku.kb.app.space.model.DocumentAdminDeleteResult;
import com.zhishiku.kb.app.space.model.SpaceAclBatchGrantResult;
import com.zhishiku.kb.app.space.model.SpaceAclPrincipal;
import com.zhishiku.kb.app.space.web.dto.SpaceAclBatchGrantRequest;
import com.zhishiku.kb.common.embedding.EmbeddingProfile;
import com.zhishiku.kb.common.api.R;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证补齐的接口 record 经真实 Swagger 转换器处理后仍保留字段名和说明。
 */
class RecordOpenApiSchemaTest {

    @Test
    void profileViewPreservesTheExistingJsonContract() {
        var profile = new EmbeddingProfile("local-v1", "local", "local", "hash", "1", 1024,
                "cosine", "1", "1", "query", "document", "1");
        var mapper = new ObjectMapper();
        JsonNode actual = mapper.valueToTree(EmbeddingProfileView.from(profile));
        JsonNode expected = mapper.valueToTree(profile);
        assertThat(actual).isEqualTo(expected);
    }

    @Test
    void subscriptionPageSchemasKeepTheirConcreteElementAndResponseWrapper() {
        var model = ModelConverters.getInstance().resolveAsResolvedSchema(new AnnotatedType(
                new TypeReference<R<SubscriptionViews.Page<KnowledgeViews.Update>>>() { }.getType()));
        Schema<?> data = (Schema<?>) model.schema.getProperties().get("data");
        Schema<?> page = model.referencedSchemas.get(data.get$ref().substring(data.get$ref().lastIndexOf('/') + 1));
        Schema<?> items = (Schema<?>) page.getProperties().get("items");
        assertThat(items.getItems().get$ref()).endsWith("/KnowledgeUpdate");
        assertThat(model.schema.getProperties()).containsKeys("code", "message", "data");
    }

    @Test
    void subscriptionSchemasHaveDistinctNamesAndDescribeEachPublicField() {
        var names = new java.util.HashSet<String>();
        for (Class<?> container : List.of(SubscriptionRequests.class, SubscriptionViews.class, KnowledgeViews.class)) {
            for (Class<?> type : container.getDeclaredClasses()) {
                var resolved = ModelConverters.getInstance().resolveAsResolvedSchema(new AnnotatedType(type));
                assertThat(resolved.schema.getDescription()).isNotBlank();
                assertThat(names.add(type.getAnnotation(io.swagger.v3.oas.annotations.media.Schema.class).name())).isTrue();
                for (var component : type.getRecordComponents()) {
                    Schema<?> property = (Schema<?>) resolved.schema.getProperties().get(component.getName());
                    assertThat(property).isNotNull();
                    if (property.get$ref() == null) {
                        assertThat(property.getDescription()).isNotBlank();
                    }
                }
            }
        }
    }

    @Test
    void recordSchemasExposeDescriptionsWithoutChangingPropertyNames() {
        for (Class<?> type : List.of(DocumentSecurityLevelChange.class, DocumentSecurityLevelResult.class,
                DocumentSecurityLevelState.class, EmbeddingReceipt.class, EmbeddingViews.Profile.class,
                EmbeddingViews.Status.class, EmbeddingViews.Run.class, EmbeddingInstanceReadiness.Snapshot.class,
                EmbeddingProfileView.class, DocumentAdminDeleteResult.class, SpaceAclPrincipal.class,
                SpaceAclBatchGrantRequest.class, SpaceAclBatchGrantResult.class, SpaceAclBatchGrantResult.Item.class,
                RoleBindingDeadlineResult.class, UserRoleBindingSummary.class, RoleAssignmentRequest.class,
                RoleBindingDeadlineRequest.class, RoleDetail.class, PermissionSummary.class,
                AuthorizationReviewItem.class, AuthorizationReviewCommandRequest.class,
                AuthorizationReviewCommandResult.class)) {
            var resolved = ModelConverters.getInstance().resolveAsResolvedSchema(new AnnotatedType(type));
            assertThat(resolved.schema.getDescription()).as(type.getName()).isNotBlank();
            for (var component : type.getRecordComponents()) {
                Schema<?> property = (Schema<?>) resolved.schema.getProperties().get(component.getName());
                assertThat(property).as(type.getName() + "." + component.getName()).isNotNull();
                if (property.get$ref() != null) {
                    String reference = property.get$ref();
                    property = resolved.referencedSchemas.get(reference.substring(reference.lastIndexOf('/') + 1));
                }
                assertThat(property.getDescription()).as(component.getName()).isNotBlank();
            }
            assertThat(resolved.schema.getProperties()).hasSize(type.getRecordComponents().length);
        }
    }
}
