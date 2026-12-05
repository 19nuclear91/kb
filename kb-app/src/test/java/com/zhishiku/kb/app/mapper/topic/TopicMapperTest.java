package com.zhishiku.kb.app.mapper.topic;

import com.zhishiku.kb.app.conversation.model.ConversationRow;
import com.zhishiku.kb.app.KbAppApplication;
import org.mybatis.spring.annotation.MapperScan;
import org.mybatis.spring.mapper.ClassPathMapperScanner;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import com.zhishiku.kb.app.domain.topic.TopicMemberRow;
import com.zhishiku.kb.app.domain.topic.TopicRow;
import com.zhishiku.kb.app.support.BoundValues;
import com.zhishiku.kb.app.support.MapperRowStub;
import com.zhishiku.kb.common.enums.topic.ConversationKind;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 仅构造 MyBatis 语句元数据和绑定值；不获取数据库连接。 */
class TopicMapperTest {
    @Test
    void actualMapperScanFindsTechnicalTopicSubpackages() {
        var registry = new DefaultListableBeanFactory();
        var scanner = new ClassPathMapperScanner(registry);
        scanner.registerFilters();
        scanner.scan(KbAppApplication.class.getAnnotation(MapperScan.class).value());
        for (Class<?> mapper : List.of(TopicMapper.class, TopicResourceMapper.class)) {
            String name = Character.toLowerCase(mapper.getSimpleName().charAt(0)) + mapper.getSimpleName().substring(1);
            assertThat(registry.containsBeanDefinition(name)).isTrue();
        }
    }

    @Test
    void exactIdentitiesAndOrdinalAreBoundWithoutInterpolation() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/topic/TopicMapper.xml");
        String namespace = TopicMapper.class.getName() + ".";
        assertThat(BoundValues.values(configuration, namespace + "insertMember",
                new TopicMemberRow(Long.MAX_VALUE, 1, Long.MAX_VALUE - 1)))
                .containsExactly(Long.MAX_VALUE, 1, Long.MAX_VALUE - 1);
        assertThat(BoundValues.values(configuration, namespace + "insert",
                new TopicRow(Long.MAX_VALUE, TopicScopeType.DOCUMENTS, 2, "a".repeat(64))))
                .containsExactly(Long.MAX_VALUE, TopicScopeType.DOCUMENTS, 2, "a".repeat(64));
        assertThat(configuration.getMappedStatement(namespace + "members").getBoundSql(Map.of("conversationId", 9L)).getSql())
                .contains("ORDER BY ordinal");
        assertThat(configuration.hasStatement(namespace + "update", false)).isFalse();
    }

    @Test
    void conversationInsertBindsKindAndLifecycleUpdateCannotConvertIt() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/ConversationMapper.xml");
        String namespace = "com.zhishiku.kb.app.conversation.mapper.ConversationMapper.";
        var row = new ConversationRow();
        row.setId(Long.MAX_VALUE);
        assertThat(row.getKind()).isEqualTo(ConversationKind.CHAT);
        row.setKind(ConversationKind.TOPIC);
        assertThat(BoundValues.values(configuration, namespace + "insertConversation", row)).contains(ConversationKind.TOPIC);
        assertThat(configuration.getMappedStatement(namespace + "updateConversation").getBoundSql(row).getSql())
                .doesNotContain("kind =");
        assertThat(configuration.getResultMap(namespace + "ConversationRow").getResultMappings())
                .anySatisfy(mapping -> {
                    assertThat(mapping.getProperty()).isEqualTo("kind");
                    assertThat(mapping.getJavaType()).isEqualTo(ConversationKind.class);
                });
    }
}
