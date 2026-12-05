package com.zhishiku.kb.app.controller.topic;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.conversation.service.ConversationService;
import com.zhishiku.kb.app.conversation.service.TurnExecutionService;
import com.zhishiku.kb.app.domain.req.topic.TopicRequests;
import com.zhishiku.kb.app.enums.topic.TopicError;
import com.zhishiku.kb.app.service.topic.TopicFailure;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 专题公开输入的实际字节限界及严格 JSON 解码；错误不携带原输入。 */
public final class TopicInput {
    public static final int MAX_BYTES = 16384;
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(8).maxStringLength(MAX_BYTES).build())
            .build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private TopicInput() {
    }

    public static TopicRequests.Create create(InputStream input, String requestHeader) {
        JsonNode root = body(input);
        fields(root, Set.of("title", "requestId", "scopeType", "spaceIds", "documentIds"));
        try {
            TopicScopeType type = TopicScopeType.valueOf(text(root.get("scopeType")));
            String memberField = type == TopicScopeType.SPACES ? "spaceIds" : "documentIds";
            if (root.has(type == TopicScopeType.SPACES ? "documentIds" : "spaceIds")) {
                throw invalid();
            }
            String title = root.has("title") ? text(root.get("title")).strip() : "专题研究";
            if (title.isEmpty() || title.codePointCount(0, title.length()) > 200) {
                throw invalid();
            }
            String request = ConversationService.requestId(root.has("requestId") ? text(root.get("requestId")) : null,
                    requestHeader);
            var ids = ids(root.get(memberField));
            var result = new TopicRequests.Create(title, request, type,
                    type == TopicScopeType.SPACES ? ids : null, type == TopicScopeType.DOCUMENTS ? ids : null);
            result.scope();
            return result;
        } catch (IllegalArgumentException invalidInput) {
            throw invalid();
        }
    }

    public static TopicRequests.Candidates candidates(InputStream input) {
        JsonNode root = body(input);
        fields(root, Set.of("keyword", "limit", "cursor"));
        String keyword = root.has("keyword") ? text(root.get("keyword")).strip() : "";
        if (keyword.codePointCount(0, keyword.length()) > 100) {
            throw invalid();
        }
        int limit = 20;
        if (root.has("limit")) {
            JsonNode value = root.get("limit");
            if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 1 || value.intValue() > 100) {
                throw invalid();
            }
            limit = value.intValue();
        }
        String cursor = root.has("cursor") ? text(root.get("cursor")) : null;
        if (cursor != null && (cursor.isEmpty() || cursor.length() > 4096)) {
            throw invalid();
        }
        return new TopicRequests.Candidates(keyword, limit, cursor);
    }

    public static long id(String raw) {
        if (raw == null || !raw.matches("[1-9][0-9]{0,18}")) {
            throw invalid();
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException malformed) {
            throw invalid();
        }
    }

    private static List<String> ids(JsonNode node) {
        if (node == null || !node.isArray() || node.isEmpty() || node.size() > 50) {
            throw invalid();
        }
        var ids = new ArrayList<String>();
        for (JsonNode entry : node) {
            String value = text(entry);
            id(value);
            ids.add(value);
        }
        return ids;
    }

    private static JsonNode body(InputStream input) {
        try {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw new TopicFailure(TopicError.PAYLOAD_TOO_LARGE);
            }
            var root = JSON.readTree(bytes);
            if (root == null || !root.isObject()) {
                throw invalid();
            }
            return root;
        } catch (IOException malformed) {
            throw invalid();
        }
    }

    private static void fields(JsonNode node, Set<String> allowed) {
        node.fieldNames().forEachRemaining(field -> {
            if (!allowed.contains(field)) {
                throw invalid();
            }
        });
    }

    private static String text(JsonNode node) {
        if (node == null || !node.isTextual() || !TurnExecutionService.validUnicode(node.textValue())) {
            throw invalid();
        }
        return node.textValue();
    }

    private static TopicFailure invalid() {
        return new TopicFailure(TopicError.INVALID_INPUT);
    }
}
