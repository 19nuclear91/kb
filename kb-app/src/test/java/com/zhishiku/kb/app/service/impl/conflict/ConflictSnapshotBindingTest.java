package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.document.diff.model.SnapshotBlock;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictMaterialIdentity;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConflictSnapshotBindingTest {
    private final ConflictSnapshotBinding binding = new ConflictSnapshotBinding(new ObjectMapper());

    @Test
    void preservesUnicodeAndBindsBlockOrderAndTrustedLocation() {
        var first = binding.bind(origin(2, 0), List.of(paragraph(0, "😀e\u0301", 1), paragraph(1, "期限", 2)));
        var swapped = binding.bind(origin(2, 0), List.of(paragraph(0, "期限", 2), paragraph(1, "😀e\u0301", 1)));
        var relocated = binding.bind(origin(2, 0), List.of(paragraph(0, "😀e\u0301", 3), paragraph(1, "期限", 2)));
        var normalized = binding.bind(origin(2, 0), List.of(paragraph(0, "😀é", 1), paragraph(1, "期限", 2)));

        assertThat(first.material().blocks().getFirst().text()).isEqualTo("😀e\u0301");
        assertThat(first.inputDigest()).isEqualTo(ConflictMaterialIdentity.inputDigest(first.material()))
                .isNotIn(swapped.inputDigest(), relocated.inputDigest(), normalized.inputDigest());
        assertThat(first.material().toString()).doesNotContain("😀e\u0301", "期限");
        assertThat(first.material().blocks().getFirst().toString()).doesNotContain("😀e\u0301");
        assertThatThrownBy(() -> binding.bind(origin(2, 0), List.of(paragraph(1, "期限", 2))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void preservesRaggedTablesAndHashesCellsWithoutDependingOnJsonSpacing() {
        var original = binding.bind(origin(2, 0), List.of(table("[[\"金额\",\"\"],[],[\"500\"]]")));
        var spaced = binding.bind(origin(2, 0), List.of(table("[ [\"金额\", \"\"], [], [\"500\"] ]")));
        var reshaped = binding.bind(origin(2, 0), List.of(table("[[\"金额\",\"\"],[\"500\"]]")));
        var changed = binding.bind(origin(2, 0), List.of(table("[[\"金额\",\"\"],[],[\"800\"]]")));

        assertThat(original.material().blocks().getFirst().tableCells())
                .containsExactly(List.of("金额", ""), List.of(), List.of("500"));
        assertThat(original.inputDigest()).isEqualTo(spaced.inputDigest())
                .isNotIn(reshaped.inputDigest(), changed.inputDigest());
        assertThatThrownBy(() -> binding.bind(origin(2, 0), List.of(table("[[500]]"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void dateCorrectionAndParserGenerationChangeInputEvenWithIdenticalText() {
        var blocks = List.of(paragraph(0, "5个工作日", 1));
        var original = binding.bind(origin(2, 3), blocks);
        var corrected = binding.bind(origin(2, 4), blocks);
        var reparsed = binding.bind(origin(3, 3), blocks);

        assertThat(original.material().structureDigest())
                .isEqualTo(corrected.material().structureDigest()).isEqualTo(reparsed.material().structureDigest());
        assertThat(original.inputDigest()).isNotIn(corrected.inputDigest(), reparsed.inputDigest());
        assertThat(original.material().effectiveFrom()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(original.material().effectiveUntil()).isNull();
    }

    @Test
    void rejectsUnpairedSurrogatesInsteadOfHashingReplacementCharacters() {
        assertThatThrownBy(() -> binding.bind(origin(2, 0), List.of(paragraph(0, "\uD800", 1))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static ConflictSnapshotBinding.Origin origin(long generation, long revision) {
        return new ConflictSnapshotBinding.Origin(ConflictSourceRole.MAIN, 11, 12, 13, generation, "parser", "v2",
                revision, ConflictApplicabilityKind.UNDECLARED, revision == 0 ? null : LocalDate.of(2026, 1, 1), null);
    }

    private static SnapshotBlock paragraph(int index, String text, int page) {
        return new SnapshotBlock(index, "PARAGRAPH", text, "制度", page, null, null, null, null, null, null);
    }

    private static SnapshotBlock table(String cells) {
        return new SnapshotBlock(0, "TABLE", "金额表", null, null, null, null, null, null, null, cells);
    }
}
