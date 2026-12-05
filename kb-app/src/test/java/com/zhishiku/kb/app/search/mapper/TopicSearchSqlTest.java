package com.zhishiku.kb.app.search.mapper;

import com.zhishiku.kb.app.domain.dto.topic.TopicSearchScope;
import com.zhishiku.kb.app.search.model.SearchFilters;
import com.zhishiku.kb.app.support.BoundValues;
import com.zhishiku.kb.app.support.MapperRowStub;
import com.zhishiku.kb.common.domain.dto.topic.TopicScope;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 两路SQL生成及参数绑定检查，不执行数据库召回。 */
class TopicSearchSqlTest {
    @Test
    void selectedSetIsAndedWithIndependentPermissionBeforeEachBranchLimit() throws Exception {
        var config = MapperRowStub.configuration("/mapper/SearchMapper.xml");
        for (var type : TopicScopeType.values()) {
            var parameters = new HashMap<String, Object>();
            parameters.put("filters", SearchFilters.empty());
            parameters.put("fileTypeRules", List.of());
            parameters.put("spaceIds", List.of(99L));
            parameters.put("principalKeys", List.of("1:7"));
            parameters.put("clearance", (short) 2);
            parameters.put("queryText", "query");
            parameters.put("queryVector", "[1,0]");
            parameters.put("profileId", "p");
            parameters.put("candidates", 10);
            parameters.put("topic", TopicSearchScope.from(new TopicScope(type, List.of(1L, Long.MAX_VALUE))));
            var statement = config.getMappedStatement(SearchMapper.class.getName() + ".topicSearch");
            String sql = statement.getBoundSql(parameters).getSql();
            int firstLimit = sql.indexOf("LIMIT ?");
            int secondLimit = sql.indexOf("LIMIT ?", firstLimit + 1);
            String predicate = type == TopicScopeType.SPACES ? "d.space_id IN" : "d.id IN";
            for (String branch : List.of(sql.substring(0, firstLimit), sql.substring(firstLimit, secondLimit))) {
                assertThat(branch).contains(predicate, "c.space_id IN", "a.permission = 'view'", "d.status = 'published'",
                        "d.current_version_id = c.version_id", "d.security_level <= ?", "c.security_level <= ?");
            }
            var bound = BoundValues.values(config, SearchMapper.class.getName() + ".topicSearch", parameters);
            assertThat(bound.stream().filter(value -> Long.valueOf(99).equals(value))).hasSize(2);
            assertThat(bound.stream().filter(value -> Long.valueOf(Long.MAX_VALUE).equals(value))).hasSize(2);
            parameters.put("queryVector", null);
            assertThat(statement.getBoundSql(parameters).getSql()).contains(predicate).doesNotContain(", vec AS");
            parameters.remove("topic");
            assertThat(statement.getBoundSql(parameters).getSql()).contains("FALSE");
            assertThat(config.getMappedStatement(SearchMapper.class.getName() + ".filteredSearch").getBoundSql(parameters).getSql())
                    .doesNotContain(predicate);
        }
    }
}
