package com.zhishiku.kb.app.knowledgegap.service;

import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.document.service.DocumentScopeQueryService;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapInputs;
import com.zhishiku.kb.app.space.service.SpaceQueryService;
import org.springframework.stereotype.Component;

/** 创建问题时按当次主体核验明确空间与可选文档范围，并锁定归属行至事务结束。 */
@Component
public class KnowledgeGapScopeAccess {
    private final SpaceQueryService spaces;
    private final DocumentScopeQueryService documents;

    public KnowledgeGapScopeAccess(SpaceQueryService spaces, DocumentScopeQueryService documents) {
        this.spaces = spaces;
        this.documents = documents;
    }

    public void requireReadableScope(PermissionService.PrincipalHandle actor, KnowledgeGapInputs.Creation input) {
        Long spaceId = input.spaceId();
        if (spaceId == null) {
            return;
        }
        actor.requireEnabled();
        spaces.lockReadableUnarchived(actor, spaceId);
        Long documentId = input.documentId();
        if (documentId == null) {
            return;
        }
        documents.requireReadableInSpace(actor, spaceId, documentId);
    }
}
