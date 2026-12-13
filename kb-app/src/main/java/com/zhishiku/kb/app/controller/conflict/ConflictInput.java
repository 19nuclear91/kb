package com.zhishiku.kb.app.controller.conflict;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.query.QueryParameters;
import com.zhishiku.kb.app.service.impl.conflict.ConflictAccessFailure;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.util.MultiValueMap;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;

/** 有界且严格的冲突检查公开接口解码。 */
final class ConflictInput {
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(6).maxStringLength(8000).build())
            .build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private ConflictInput() {
    }

    static ConflictRequests.Create create(HttpServletRequest request) {
        if (request.getQueryString() != null) {
            throw invalid();
        }
        try {
            byte[] bytes = request.getInputStream().readNBytes(ConflictAdmissionController.CREATE_BODY_LIMIT_BYTES + 1);
            if (bytes.length > ConflictAdmissionController.CREATE_BODY_LIMIT_BYTES) {
                throw new ConflictAccessFailure(ConflictErrorCode.VALIDATION_FAILED, 413);
            }
            JsonNode body = JSON.readTree(bytes);
            requireFields(body, Set.of("requestId", "main", "references"));
            UUID id = requestId(text(body.get("requestId")));
            JsonNode references = body.get("references");
            if (!references.isArray() || references.isEmpty()) {
                throw invalid();
            }
            if (references.size() > 5) {
                throw new ConflictAccessFailure(ConflictErrorCode.REFERENCE_LIMIT_EXCEEDED, 400);
            }
            var selections = new ArrayList<ConflictRequests.SourceSelection>(references.size());
            references.forEach(reference -> selections.add(source(reference)));
            return new ConflictRequests.Create(id, source(body.get("main")), selections);
        } catch (IOException invalidJson) {
            throw invalid();
        }
    }

    static ConflictRequests.CandidateQuery candidates(MultiValueMap<String, String> input) {
        var parameters = new QueryParameters(input, "role", "keyword", "cursor", "limit");
        ConflictSourceRole role = candidateRole(parameters.exactText("role", 9));
        return new ConflictRequests.CandidateQuery(role, parameters.text("keyword", 100),
                parameters.cursor(), parameters.limit());
    }

    static ConflictSourceRole fixedCandidateRole(MultiValueMap<String, String> input) {
        var parameters = new QueryParameters(input, "role");
        return candidateRole(parameters.exactText("role", 9));
    }

    private static ConflictSourceRole candidateRole(String role) {
        if (!"MAIN".equals(role) && !"REFERENCE".equals(role)) {
            throw invalid();
        }
        return ConflictSourceRole.valueOf(role);
    }

    static UUID requestId(String value) {
        if (value == null || !value.matches("[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}")) {
            throw invalid();
        }
        return UUID.fromString(value);
    }

    static long id(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}")) {
            throw invalid();
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException malformed) {
            throw invalid();
        }
    }

    static ConflictRequests.Command command(HttpServletRequest request) {
        if (request.getQueryString() != null) {
            throw invalid();
        }
        try {
            byte[] bytes = request.getInputStream().readNBytes(1025);
            if (bytes.length > 1024) {
                throw new ConflictAccessFailure(ConflictErrorCode.VALIDATION_FAILED, 413);
            }
            var body = JSON.readTree(bytes);
            requireFields(body, Set.of("requestId"));
            return new ConflictRequests.Command(requestId(text(body.get("requestId"))));
        } catch (IOException malformed) {
            throw invalid();
        }
    }

    static ConflictRequests.Review review(HttpServletRequest request) {
        if (request.getQueryString() != null) {
            throw invalid();
        }
        try {
            byte[] bytes = request.getInputStream().readNBytes(16385);
            if (bytes.length > 16384) {
                throw new ConflictAccessFailure(ConflictErrorCode.VALIDATION_FAILED, 413);
            }
            var body = JSON.readTree(bytes);
            requireFields(body, Set.of("requestId", "expectedRevision", "decision", "reason"));
            return new ConflictRequests.Review(requestId(text(body.get("requestId"))), text(body.get("expectedRevision")),
                    com.zhishiku.kb.common.enums.conflict.ConflictReviewDecision.valueOf(text(body.get("decision"))), text(body.get("reason")));
        } catch (IOException | IllegalArgumentException malformed) {
            throw invalid();
        }
    }

    private static ConflictRequests.SourceSelection source(JsonNode node) {
        requireFields(node, Set.of("documentId", "versionId", "applicabilityRevision"));
        return new ConflictRequests.SourceSelection(text(node.get("documentId")), text(node.get("versionId")),
                text(node.get("applicabilityRevision")));
    }

    private static void requireFields(JsonNode node, Set<String> fields) {
        if (node == null || !node.isObject() || node.size() != fields.size() || !fields.stream().allMatch(node::has)) {
            throw invalid();
        }
    }

    private static String text(JsonNode node) {
        if (node == null || !node.isTextual()) {
            throw invalid();
        }
        return node.textValue();
    }

    private static ConflictAccessFailure invalid() {
        return new ConflictAccessFailure(ConflictErrorCode.VALIDATION_FAILED, 400);
    }
}
