package com.zhishiku.kb.app.mapper.topic;

import com.zhishiku.kb.app.support.BoundValues;
import com.zhishiku.kb.app.support.MapperRowStub;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.domain.dto.topic.TopicScope;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TopicResourceMapperTest {
    @Test
    void bothCandidateModesAuthorizePublishedChunksBeforeStablePagination() throws Exception {
        var config = configuration();
        for (var type : TopicScopeType.values()) {
            var values = new HashMap<String, Object>();
            values.put("type", type);
            values.put("selectedIds", List.of(2L, Long.MAX_VALUE));
            values.put("spaceIds", List.of(99L));
            values.put("principalKeys", List.of("1:7"));
            values.put("clearance", (short) 1);
            values.put("pattern", "%\\%\\_%");
            values.put("afterId", 1L);
            values.put("limit", 21);
            String sql = config.getMappedStatement(TopicResourceMapper.class.getName() + ".candidates").getBoundSql(values).getSql();
            assertThat(sql).contains("EXISTS", "d.status = 'published'", "d.current_version_id = c.version_id",
                    "c.space_id = d.space_id", "c.security_level <= ?", "d.security_level <= ?", "a.permission = 'view'",
                    "s.archived = false", "ILIKE ?", "LIMIT ?").doesNotContain("permission = 'edit'", "permission = 'manage'");
            assertThat(sql.indexOf("a.permission = 'view'")).isLessThan(sql.indexOf("LIMIT ?"));
            assertThat(BoundValues.values(config, TopicResourceMapper.class.getName() + ".candidates", values))
                    .contains(99L, 2L, Long.MAX_VALUE, "1:7", "%\\%\\_%").endsWith(21);
        }
    }

    @Test
    void historicalMembershipDoesNotRequireCurrentVersionAndEmptyInputsFailClosed() throws Exception {
        var config = configuration();
        var parameters = Map.of("topic", new TopicScope(TopicScopeType.SPACES, List.of(1L, 2L)),
                "sources", List.of(new SourceKey(11, 101)));
        var statement = config.getMappedStatement(TopicResourceMapper.class.getName() + ".inScope");
        assertThat(statement.getBoundSql(parameters).getSql()).contains("d.space_id IN", "v.id = ?", "NOT IN ('deleted', 'archived')")
                .doesNotContain("current_version_id");
        assertThat(statement.getBoundSql(Map.of("sources", List.of())).getSql()).contains("FALSE");
    }

    static Configuration configuration() throws Exception {
        var config = MapperRowStub.configuration("/mapper/DocumentMapper.xml");
        for (String path : List.of("/mapper/SearchMapper.xml", "/mapper/topic/TopicResourceMapper.xml")) {
            try (var input = TopicResourceMapperTest.class.getResourceAsStream(path)) {
                new XMLMapperBuilder(input, config, path, config.getSqlFragments()).parse();
            }
        }
        return config;
    }
}
