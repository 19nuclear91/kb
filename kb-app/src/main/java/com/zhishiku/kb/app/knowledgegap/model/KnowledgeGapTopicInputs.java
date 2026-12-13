package com.zhishiku.kb.app.knowledgegap.model;

import com.zhishiku.kb.common.api.ApiException;
import io.swagger.v3.oas.annotations.media.Schema;

import java.text.Normalizer;

/** 知识问题主题目录的规范化请求对象；错误及字符串投影不回显主题名称。 */
public final class KnowledgeGapTopicInputs {
    private KnowledgeGapTopicInputs() {
    }

    public static ApiException invalid() {
        return ApiException.badRequest("知识问题主题目录输入无效");
    }

    public static String normalizeName(String raw) {
        validateUnicode(raw);
        int start = 0;
        int end = raw.length();
        while (start < end && whitespace(raw.codePointAt(start))) {
            start += Character.charCount(raw.codePointAt(start));
        }
        while (end > start && whitespace(raw.codePointBefore(end))) {
            end -= Character.charCount(raw.codePointBefore(end));
        }
        String normalized = Normalizer.normalize(raw.substring(start, end), Normalizer.Form.NFC);
        int length = normalized.codePointCount(0, normalized.length());
        if (length < 1 || length > 64 || normalized.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid();
        }
        return normalized;
    }

    public static long positiveId(String raw) {
        if (raw == null || !raw.matches("[1-9][0-9]{0,18}")) {
            throw invalid();
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException malformed) {
            throw invalid();
        }
    }

    public static long version(long value) {
        if (value < 0) {
            throw invalid();
        }
        return value;
    }

    public static String requestId(String value) {
        validateUnicode(value);
        int length = value.codePointCount(0, value.length());
        if (length < 1 || length > 128 || value.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid();
        }
        return value;
    }

    private static void validateUnicode(String value) {
        if (value == null) {
            throw invalid();
        }
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current == '\0' || Character.isLowSurrogate(current)) {
                throw invalid();
            }
            if (Character.isHighSurrogate(current)) {
                if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(index + 1))) {
                    throw invalid();
                }
                index++;
            }
        }
    }

    private static boolean whitespace(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
    }

    @Schema(name = "KnowledgeGapTopicCreate", description = "创建跨空间统一的知识问题主题")
    public record Create(
            @Schema(description = "主题名称；去首尾空白并 NFC 规范化后为1至64个 Unicode code point，启用和停用主题均全局唯一")
            String name
    ) {
        public Create {
            name = normalizeName(name);
        }

        @Override
        public String toString() {
            return "KnowledgeGapTopicCreate[redacted]";
        }
    }

    @Schema(name = "KnowledgeGapTopicRename", description = "按当前目录版本改名，主题稳定身份不变")
    public record Rename(
            @Schema(description = "新主题名称；规范化规则与主题创建一致")
            String name,
            @Schema(description = "提交时读取的主题目录版本，非负64位整数")
            long expectedVersion
    ) {
        public Rename {
            name = normalizeName(name);
            expectedVersion = version(expectedVersion);
        }

        @Override
        public String toString() {
            return "KnowledgeGapTopicRename[redacted]";
        }
    }

    @Schema(name = "KnowledgeGapTopicEnabled", description = "按当前目录版本启用或停用主题")
    public record Enabled(
            @Schema(description = "主题是否可供后续分类选择；停用不删除既有分类")
            boolean enabled,
            @Schema(description = "提交时读取的主题目录版本，非负64位整数")
            long expectedVersion
    ) {
        public Enabled {
            expectedVersion = version(expectedVersion);
        }
    }

    @Schema(name = "KnowledgeGapTopicClassification", description = "按独立主题修订设置或清除问题单主主题")
    public record Classification(
            @Schema(description = "可选的启用主题稳定ID；null 表示明确改为未分类", nullable = true)
            Long topicId,
            @Schema(description = "提交时读取的问题单主题修订号，非负64位整数")
            long expectedTopicRevision
    ) {
        public Classification {
            if (topicId != null && topicId <= 0) {
                throw invalid();
            }
            expectedTopicRevision = version(expectedTopicRevision);
        }

        @Override
        public String toString() {
            return "KnowledgeGapTopicClassification[redacted]";
        }
    }
}
