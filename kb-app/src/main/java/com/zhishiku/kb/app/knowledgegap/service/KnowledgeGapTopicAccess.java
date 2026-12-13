package com.zhishiku.kb.app.knowledgegap.service;

import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.auth.service.AdminQueryAccess;
import com.zhishiku.kb.app.query.QueryException;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.stereotype.Component;

/** 主题目录管理资格只由精确功能权限授予，不由问题或空间角色推导。 */
@Component
public class KnowledgeGapTopicAccess {
    private final AdminQueryAccess identities;
    private final SqlSessionTemplate sessions;

    public KnowledgeGapTopicAccess(AdminQueryAccess identities, SqlSessionTemplate sessions) {
        this.identities = identities;
        this.sessions = sessions;
    }

    public long requireManage() {
        sessions.clearCache();
        var actor = identities.require(Permission.KNOWLEDGE_GAP_TOPIC_MANAGE);
        if (actor.userId() <= 0) {
            throw QueryException.forbidden();
        }
        return actor.userId();
    }

}
