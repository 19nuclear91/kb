package com.zhishiku.kb.app.mapper.health;

import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HealthScanMapperTest {
    @Test
    void admissionRequiresCurrentPublishedVectorsAtExactProfileAndEpochWithoutReadingContent() throws Exception {
        var method = HealthScanMapper.class.getMethod("hasMatchingCurrentIndex", long.class, String.class,
                String.class, long.class);
        String sql = String.join(" ", method.getAnnotation(Select.class).value()).toLowerCase();

        assertThat(sql).contains("d.current_version_id", "d.status = 'published'", "v.index_status = 'indexed'")
                .contains("v.indexed_profile_id = #{profileid}", "v.indexed_fingerprint = #{fingerprint}",
                        "v.indexed_epoch = #{epoch}", "c.embedding_profile_id = #{profileid}")
                .contains("c.embedding is not null", "vector_dims(c.embedding) = 1024")
                .doesNotContain("bm25", "c.content", "similarity_score")
                .startsWith("select exists");
    }
}
