package com.zhishiku.kb.ai.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgeConflictModuleBoundaryTest {
    @Test
    void aiRuntimeDoesNotContainDatabaseDriverOrMapperRuntime() {
        assertThat(present("org.postgresql.Driver")).isFalse();
        assertThat(present("org.springframework.jdbc.core.JdbcTemplate")).isFalse();
        assertThat(present("org.apache.ibatis.session.SqlSession")).isFalse();
    }

    private static boolean present(String className) {
        try {
            Class.forName(className, false, KnowledgeConflictModuleBoundaryTest.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException missing) {
            return false;
        }
    }
}
