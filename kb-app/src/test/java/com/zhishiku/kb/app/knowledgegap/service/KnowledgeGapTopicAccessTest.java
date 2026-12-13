package com.zhishiku.kb.app.knowledgegap.service;

import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.auth.service.AdminQueryAccess;
import com.zhishiku.kb.app.auth.service.PermissionService;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KnowledgeGapTopicAccessTest {
    @Test
    void directoryManagementUsesOnlyItsExactFunctionalPermissionAndClearsRequestCache() {
        var identities = mock(AdminQueryAccess.class);
        var sessions = mock(SqlSessionTemplate.class);
        var actor = mock(PermissionService.PrincipalHandle.class);
        when(identities.require(Permission.KNOWLEDGE_GAP_TOPIC_MANAGE)).thenReturn(actor);
        when(actor.userId()).thenReturn(17L);
        var access = new KnowledgeGapTopicAccess(identities, sessions);

        assertThat(access.requireManage()).isEqualTo(17L);

        verify(sessions).clearCache();
        verify(identities).require(Permission.KNOWLEDGE_GAP_TOPIC_MANAGE);
    }
}
