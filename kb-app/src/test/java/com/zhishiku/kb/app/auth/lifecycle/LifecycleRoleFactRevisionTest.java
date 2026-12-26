package com.zhishiku.kb.app.auth.lifecycle;

import com.zhishiku.kb.app.auth.mapper.LifecycleMapper;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LifecycleRoleFactRevisionTest {

    @Test
    void deadlineChangesInvalidateProofsBoundToPriorRoleFacts() throws Exception {
        Select select = LifecycleMapper.class.getMethod("roleFactRevision", long.class)
                .getAnnotation(Select.class);
        String sql = String.join(" ", select.value());

        assertThat(sql).contains("USER_ROLE_ASSIGN", "USER_ROLE_REVOKE", "USER_ROLE_DEADLINE_CHANGE");
    }
}
