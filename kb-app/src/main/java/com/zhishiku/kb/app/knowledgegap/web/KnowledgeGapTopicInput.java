package com.zhishiku.kb.app.knowledgegap.web;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicInputs;
import com.zhishiku.kb.app.query.QueryException;
import jakarta.servlet.http.HttpServletRequest;

import java.io.IOException;
import java.io.InputStream;
import java.util.Enumeration;
import java.util.Set;

/** 主题目录公开输入的有界严格 JSON 解码；错误不回显主题名称或请求正文。 */
public final class KnowledgeGapTopicInput {
    public static final int MAX_BODY_BYTES = 16 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(2)
                    .maxStringLength(MAX_BODY_BYTES).maxNumberLength(19).build())
            .build()).enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    private KnowledgeGapTopicInput() {
    }

    public static KnowledgeGapTopicInputs.Create create(InputStream input) {
        JsonNode body = body(input, Set.of("name"));
        return new KnowledgeGapTopicInputs.Create(text(body, "name"));
    }

    public static KnowledgeGapTopicInputs.Rename rename(InputStream input) {
        JsonNode body = body(input, Set.of("name", "expectedVersion"));
        return new KnowledgeGapTopicInputs.Rename(text(body, "name"), version(body, "expectedVersion"));
    }

    public static KnowledgeGapTopicInputs.Enabled enabled(InputStream input) {
        JsonNode body = body(input, Set.of("enabled", "expectedVersion"));
        JsonNode enabled = body.get("enabled");
        if (enabled == null || !enabled.isBoolean()) {
            throw KnowledgeGapTopicInputs.invalid();
        }
        return new KnowledgeGapTopicInputs.Enabled(enabled.booleanValue(), version(body, "expectedVersion"));
    }

    public static KnowledgeGapTopicInputs.Classification classification(InputStream input) {
        JsonNode body = body(input, Set.of("topicId", "expectedTopicRevision"));
        if (!body.has("topicId")) {
            throw KnowledgeGapTopicInputs.invalid();
        }
        JsonNode topicId = body.get("topicId");
        Long parsedTopicId = null;
        if (topicId != null && !topicId.isNull()) {
            if (!topicId.isIntegralNumber() || !topicId.canConvertToLong() || topicId.longValue() <= 0) {
                throw KnowledgeGapTopicInputs.invalid();
            }
            parsedTopicId = topicId.longValue();
        }
        return new KnowledgeGapTopicInputs.Classification(parsedTopicId, version(body, "expectedTopicRevision"));
    }

    public static long topicId(String raw) {
        return KnowledgeGapTopicInputs.positiveId(raw);
    }

    public static String requestId(HttpServletRequest request) {
        Enumeration<String> headers = request.getHeaders("X-Request-Id");
        if (headers == null || !headers.hasMoreElements()) {
            throw KnowledgeGapTopicInputs.invalid();
        }
        String value = headers.nextElement();
        if (headers.hasMoreElements()) {
            throw KnowledgeGapTopicInputs.invalid();
        }
        return KnowledgeGapTopicInputs.requestId(value);
    }

    public static void noQuery(HttpServletRequest request) {
        if (request.getQueryString() != null || !request.getParameterMap().isEmpty()) {
            throw KnowledgeGapTopicInputs.invalid();
        }
    }

    private static JsonNode body(InputStream input, Set<String> allowed) {
        try {
            byte[] bytes = input.readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) {
                throw new QueryException(413, "知识问题主题目录请求过大");
            }
            if (bytes.length == 0) {
                throw KnowledgeGapTopicInputs.invalid();
            }
            try (JsonParser parser = JSON.createParser(bytes)) {
                JsonNode value = JSON.readTree(parser);
                if (value == null || !value.isObject() || parser.nextToken() != null) {
                    throw KnowledgeGapTopicInputs.invalid();
                }
                var names = value.fieldNames();
                while (names.hasNext()) {
                    if (!allowed.contains(names.next())) {
                        throw KnowledgeGapTopicInputs.invalid();
                    }
                }
                return value;
            }
        } catch (IOException malformed) {
            throw KnowledgeGapTopicInputs.invalid();
        }
    }

    private static String text(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isTextual()) {
            throw KnowledgeGapTopicInputs.invalid();
        }
        return value.textValue();
    }

    private static long version(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
            throw KnowledgeGapTopicInputs.invalid();
        }
        return KnowledgeGapTopicInputs.version(value.longValue());
    }
}
