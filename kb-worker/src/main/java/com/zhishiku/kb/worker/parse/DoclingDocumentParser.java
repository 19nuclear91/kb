package com.zhishiku.kb.worker.parse;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.common.embedding.CallBudget;
import com.zhishiku.kb.worker.parse.model.DocumentBlock;
import com.zhishiku.kb.worker.parse.model.ParseIssue;
import com.zhishiku.kb.worker.parse.model.ParsedDocument;
import com.zhishiku.kb.worker.parse.model.SourceLocation;
import com.zhishiku.kb.worker.parse.model.TableCell;
import com.zhishiku.kb.worker.parse.model.TableStructure;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Docling Serve v1.43.0 文件上传适配器。
 *
 * <p>客户端使用独立的 JDK HTTP Client，只发送文件、文件名、MIME 类型和固定输出参数，
 * 不继承业务请求的身份或追踪头。</p>
 */
@Component
public final class DoclingDocumentParser implements DocumentParser {

    private static final String PARSER_NAME = "docling";

    private final DoclingProperties properties;
    private final ObjectMapper mapper;
    private final HttpClient client;

    public DoclingDocumentParser(DoclingProperties properties, ObjectMapper mapper) {
        this.properties = properties;
        this.mapper = mapper;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(properties.connectTimeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @Override
    public boolean isAvailable() {
        return properties.isConfigured();
    }

    @Override
    public String parse(InputStream input, String fileName, String mimeType,
                        int maxExtractedChars) throws Exception {
        return parseDocument(input, fileName, mimeType, maxExtractedChars, null).plainText();
    }

    @Override
    public ParsedDocument parseDocument(InputStream input, String fileName, String mimeType,
                                       int maxExtractedChars, CallBudget budget) throws Exception {
        if (!isAvailable()) {
            throw new IllegalStateException("第三方解析服务未配置");
        }
        if (input == null) {
            throw new IllegalArgumentException("解析原件流不能为空");
        }
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("解析文件名不能为空");
        }
        if (maxExtractedChars <= 0) {
            throw new IllegalArgumentException("maxExtractedChars 必须为正数");
        }
        if (budget != null) {
            budget.check();
        }

        String boundary = "----kb-docling-" + UUID.randomUUID();
        HttpRequest request = buildRequest(input, fileName, mimeType, boundary, budget);
        AtomicReference<BoundedBodySubscriber> bodySubscriber = new AtomicReference<>();
        CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(request, responseInfo -> {
            if (responseInfo.statusCode() < 200 || responseInfo.statusCode() >= 300) {
                return new DiscardingBodySubscriber();
            }
            BoundedBodySubscriber subscriber = new BoundedBodySubscriber(
                    maxResponseBytes(budget), budget);
            bodySubscriber.set(subscriber);
            return subscriber;
        });
        CallBudget.Registration cancellation = budget == null
                ? null : budget.onCancel(() -> cancel(future, bodySubscriber));
        try {
            long timeoutNanos = timeoutNanos(budget);
            HttpResponse<byte[]> response = future.get(timeoutNanos, TimeUnit.NANOSECONDS);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw remoteFailure(response.statusCode());
            }
            return convert(response.body(), fileName, mimeType, maxExtractedChars);
        } catch (CancellationException error) {
            if (budget != null) {
                budget.check();
            }
            throw new DoclingException("DEPENDENCY_TIMEOUT", "Docling 解析请求已取消", null, true);
        } catch (TimeoutException error) {
            cancel(future, bodySubscriber);
            throw new DoclingException("DEPENDENCY_TIMEOUT", "Docling 解析请求超时", null, true);
        } catch (InterruptedException error) {
            cancel(future, bodySubscriber);
            Thread.currentThread().interrupt();
            throw error;
        } catch (ExecutionException error) {
            Throwable cause = error.getCause() == null ? error : error.getCause();
            if (cause instanceof CancellationException) {
                if (budget != null) {
                    budget.check();
                }
                throw new DoclingException("DEPENDENCY_TIMEOUT", "Docling 解析请求已取消", null, true);
            }
            if (cause instanceof DoclingException docling) {
                throw docling;
            }
            if (hasCause(cause, RequestLimitException.class)) {
                throw new DoclingException("REQUEST_LIMIT", "Docling 上传原件超过大小限制", null, false);
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new DoclingException("REMOTE_UNAVAILABLE", "Docling 解析服务不可用", null, true);
        } finally {
            if (cancellation != null) {
                cancellation.close();
            }
        }
    }

    private HttpRequest buildRequest(InputStream input, String fileName, String mimeType,
                                     String boundary, CallBudget budget) {
        String safeName = fileName.replace("\r", "_").replace("\n", "_").replace("\"", "_");
        String contentType = mimeType == null || mimeType.isBlank()
                ? "application/octet-stream" : mimeType;
        byte[] prefix = ("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"files\"; filename=\""
                + safeName + "\"\r\n"
                + "Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] suffix = ("\r\n--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"to_formats\"\r\n\r\n"
                + "json\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
        HttpRequest.BodyPublisher body = HttpRequest.BodyPublishers.ofInputStream(() ->
                new java.io.SequenceInputStream(
                        new java.io.SequenceInputStream(new java.io.ByteArrayInputStream(prefix),
                                new RequestLimitedInputStream(input, properties.maxRequestBytes())),
                        new java.io.ByteArrayInputStream(suffix)));
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(endpoint("/v1/convert/file")))
                .timeout(Duration.ofNanos(timeoutNanos(budget)))
                .header("Accept", "application/json")
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("X-Api-Key", properties.apiKey())
                .POST(body);
        return builder.build();
    }

    private ParsedDocument convert(byte[] body, String fileName, String mimeType,
                                   int maxExtractedChars) throws IOException {
        JsonNode root;
        try (JsonParser parser = JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(properties.maxJsonDepth()).build())
                .build().createParser(body)) {
            root = mapper.readTree(parser);
        } catch (IOException error) {
            throw new DoclingException("INVALID_RESPONSE", "Docling 返回 JSON 无效", null, false);
        }
        if (root == null || !root.isObject()) {
            throw new DoclingException("INVALID_RESPONSE", "Docling 返回结构无效", null, false);
        }
        String status = root.path("status").asText("");
        if ("failure".equals(status) || "skipped".equals(status)) {
            throw new DoclingException("PARSER_ERROR", "Docling 文档解析失败", null, false);
        }
        if (!"success".equals(status) && !"partial_success".equals(status)) {
            throw new DoclingException("INVALID_RESPONSE", "Docling 响应状态无效", null, false);
        }
        JsonNode document = root.path("document").path("json_content");
        if (!document.isObject()) {
            throw new DoclingException("INVALID_RESPONSE", "Docling 响应缺少 json_content", null, false);
        }
        verifyDepth(document, properties.maxJsonDepth(), 0);
        ParseState state = new ParseState(maxExtractedChars);
        Map<String, JsonNode> references = indexItems(document);
        JsonNode bodyNode = document.path("body");
        Set<String> visited = new HashSet<>();
        if (bodyNode.isObject()) {
            visitChildren(bodyNode.path("children"), references, new ArrayList<>(), state, visited);
        }
        if (state.blocks.isEmpty()) {
            visitArray(document.path("texts"), references, new ArrayList<>(), state, visited);
            visitArray(document.path("tables"), references, new ArrayList<>(), state, visited);
        }
        appendRemoteWarnings(root.path("errors"), state);
        if (state.blocks.isEmpty() && state.issues.stream()
                .noneMatch(issue -> issue.severity() == ParseIssue.Severity.ERROR)) {
            state.issues.add(new ParseIssue(ParseIssue.Severity.ERROR, "EMPTY_CONTENT",
                    "Docling 解析结果不包含可索引内容", SourceLocation.unknown()));
        }
        return new ParsedDocument(fileName, mimeType, state.blocks, state.issues, state.truncated,
                PARSER_NAME, properties.parserVersion());
    }

    private void visitChildren(JsonNode children, Map<String, JsonNode> references,
                               List<String> headings, ParseState state, Set<String> visited) {
        if (!children.isArray()) {
            return;
        }
        List<String> currentHeadings = new ArrayList<>(headings);
        for (JsonNode child : children) {
            if (!visitReference(child, references, currentHeadings, state, visited)) {
                return;
            }
        }
    }

    private void visitArray(JsonNode items, Map<String, JsonNode> references,
                            List<String> headings, ParseState state, Set<String> visited) {
        if (!items.isArray()) {
            return;
        }
        for (JsonNode item : items) {
            if (!visitItem(item, references, headings, state, visited)) {
                return;
            }
        }
    }

    private boolean visitReference(JsonNode child, Map<String, JsonNode> references,
                                   List<String> headings, ParseState state, Set<String> visited) {
        String reference = child.isTextual() ? child.asText() : child.path("$ref").asText("");
        JsonNode item = references.get(reference);
        return item == null || visitItem(item, references, headings, state, visited);
    }

    private boolean visitItem(JsonNode item, Map<String, JsonNode> references,
                              List<String> headings, ParseState state, Set<String> visited) {
        String selfRef = item.path("self_ref").asText("");
        if (!selfRef.isBlank() && !visited.add(selfRef)) {
            return true;
        }
        String label = item.path("label").asText("").toLowerCase();
        if ("table".equals(label) || item.has("data") && item.path("data").has("grid")) {
            return addTable(item, headings, state);
        }
        String text = item.path("text").asText("");
        DocumentBlock.Kind kind = kind(label);
        if (kind == DocumentBlock.Kind.HEADING && !text.isBlank()) {
            headings.add(text.trim());
        }
        if (!text.isBlank() && !state.add(new DocumentBlock(kind, text, page(item),
                headingPath(headings), source(item, selfRef), List.of(), null))) {
            return false;
        }
        visitChildren(item.path("children"), references, headings, state, visited);
        return !state.truncated;
    }

    private boolean addTable(JsonNode item, List<String> headings, ParseState state) {
        JsonNode grid = item.path("data").path("grid");
        List<List<String>> rows = new ArrayList<>();
        List<TableCell> cells = new ArrayList<>();
        int gridRowCount = grid.isArray() ? grid.size() : 0;
        int rowCount = gridRowCount;
        int columnCount = 0;
        if (gridRowCount > TableStructure.MAX_DIMENSION) {
            throw new DoclingException("TABLE_LIMIT", "Docling 表格尺寸超过限制", null, false);
        }
        for (int rowIndex = 0; rowIndex < gridRowCount; rowIndex++) {
            JsonNode row = grid.get(rowIndex);
            List<String> values = new ArrayList<>();
            if (row != null && row.isArray()) {
                columnCount = Math.max(columnCount, row.size());
                for (int columnIndex = 0; columnIndex < row.size(); columnIndex++) {
                    JsonNode cell = row.get(columnIndex);
                    String text = cellText(cell);
                    values.add(text);
                    int cellRow = integer(cell, "start_row_offset_idx", rowIndex);
                    int cellColumn = integer(cell, "start_col_offset_idx", columnIndex);
                    int rowSpan = integer(cell, "row_span", 1);
                    int columnSpan = integer(cell, "col_span", 1);
                    long rowEnd = (long) cellRow + rowSpan;
                    long columnEnd = (long) cellColumn + columnSpan;
                    if (cells.size() >= TableStructure.MAX_CELLS
                            || rowSpan <= 0 || columnSpan <= 0
                            || rowEnd > TableStructure.MAX_DIMENSION
                            || columnEnd > TableStructure.MAX_DIMENSION) {
                        throw new DoclingException("TABLE_LIMIT", "Docling 表格尺寸超过限制", null, false);
                    }
                    rowCount = Math.max(rowCount, (int) rowEnd);
                    columnCount = Math.max(columnCount, (int) columnEnd);
                    cells.add(new TableCell(cell.path("self_ref").asText(null),
                            cellRow, cellColumn, rowSpan, columnSpan, text,
                            source(cell, cell.path("self_ref").asText(item.path("self_ref").asText("")))));
                }
            }
            rows.add(List.copyOf(values));
        }
        StringBuilder text = new StringBuilder();
        for (List<String> row : rows) {
            if (!text.isEmpty()) {
                text.append('\n');
            }
            text.append("| ").append(String.join(" | ", row)).append(" |");
        }
        TableStructure structure = new TableStructure(rowCount, columnCount, cells);
        return state.add(new DocumentBlock(DocumentBlock.Kind.TABLE, text.toString(), page(item),
                headingPath(headings), source(item, item.path("self_ref").asText("")), rows, structure));
    }

    private Map<String, JsonNode> indexItems(JsonNode document) {
        Map<String, JsonNode> result = new HashMap<>();
        indexArray(document.path("texts"), result);
        indexArray(document.path("tables"), result);
        indexArray(document.path("groups"), result);
        return result;
    }

    private void indexArray(JsonNode items, Map<String, JsonNode> result) {
        if (!items.isArray()) {
            return;
        }
        for (JsonNode item : items) {
            String reference = item.path("self_ref").asText("");
            if (!reference.isBlank()) {
                result.put(reference, item);
            }
        }
    }

    private static String cellText(JsonNode cell) {
        if (cell == null || cell.isNull()) {
            return "";
        }
        if (cell.has("text")) {
            return cell.path("text").asText("");
        }
        return cell.path("value").asText("");
    }

    private static int integer(JsonNode node, String name, int fallback) {
        int value = node.path(name).asInt(fallback);
        return value < 0 ? fallback : value;
    }

    private static DocumentBlock.Kind kind(String label) {
        return switch (label) {
            case "title", "section_header", "heading" -> DocumentBlock.Kind.HEADING;
            case "list_item" -> DocumentBlock.Kind.LIST_ITEM;
            case "code" -> DocumentBlock.Kind.CODE;
            default -> DocumentBlock.Kind.PARAGRAPH;
        };
    }

    private static String headingPath(List<String> headings) {
        return headings.isEmpty() ? null : String.join(" > ", headings);
    }

    private static Integer page(JsonNode node) {
        JsonNode prov = firstProvenance(node);
        return prov == null || !prov.has("page_no") ? null : prov.path("page_no").asInt();
    }

    private static SourceLocation source(JsonNode node, String locator) {
        JsonNode prov = firstProvenance(node);
        Integer page = prov == null || !prov.has("page_no") ? null : prov.path("page_no").asInt();
        JsonNode span = prov == null ? null : prov.path("charspan");
        Integer start = span != null && span.isArray() && span.size() > 0 ? span.get(0).asInt() : null;
        Integer end = span != null && span.isArray() && span.size() > 1 ? span.get(1).asInt() : null;
        StringBuilder normalized = new StringBuilder(
                locator == null || locator.isBlank() ? "" : locator);
        if (page != null) {
            normalized.append("@page=").append(page);
        }
        appendBoundingBox(normalized, prov == null ? null : prov.path("bbox"));
        String normalizedValue = normalized.isEmpty() ? null : normalized.toString();
        return new SourceLocation(page, null, null, start, end, normalizedValue);
    }

    private static void appendBoundingBox(StringBuilder locator, JsonNode boundingBox) {
        if (boundingBox == null || !boundingBox.isObject()) {
            return;
        }
        List<String> coordinates = new ArrayList<>();
        for (String coordinate : List.of("l", "t", "r", "b")) {
            JsonNode value = boundingBox.path(coordinate);
            if (!value.isNumber() || !Double.isFinite(value.asDouble())) {
                return;
            }
            coordinates.add(value.asText());
        }
        locator.append(locator.isEmpty() ? "bbox=" : "@bbox=")
                .append(String.join(",", coordinates));
        JsonNode origin = boundingBox.path("coord_origin");
        if (origin.isTextual() && !origin.asText().isBlank()) {
            locator.append(";origin=").append(origin.asText());
        }
    }

    private static JsonNode firstProvenance(JsonNode node) {
        JsonNode prov = node.path("prov");
        return prov.isArray() && !prov.isEmpty() ? prov.get(0) : null;
    }

    private static void verifyDepth(JsonNode node, int maxDepth, int depth) {
        if (depth > maxDepth) {
            throw new DoclingException("INVALID_RESPONSE", "Docling 响应 JSON 深度超限", null, false);
        }
        if (node.isContainerNode()) {
            node.elements().forEachRemaining(child -> verifyDepth(child, maxDepth, depth + 1));
        }
    }

    private static void appendRemoteWarnings(JsonNode errors, ParseState state) {
        if (!errors.isArray()) {
            return;
        }
        for (int index = 0; index < errors.size(); index++) {
            state.issues.add(new ParseIssue(ParseIssue.Severity.WARNING,
                    "DOCLING_WARNING", "Docling 报告了非致命解析问题", SourceLocation.unknown()));
        }
    }

    private long timeoutNanos(CallBudget budget) {
        long configured = Duration.ofSeconds(properties.readTimeoutSeconds()).toNanos();
        if (budget == null) {
            return configured;
        }
        return Math.max(1L, Math.min(configured, budget.remainingNanos()));
    }

    private int maxResponseBytes(CallBudget budget) {
        if (budget == null) {
            return Math.toIntExact(Math.min(Integer.MAX_VALUE, properties.maxResponseBytes()));
        }
        return Math.min(budget.maxResponseBytes(), Math.toIntExact(
                Math.min(Integer.MAX_VALUE, properties.maxResponseBytes())));
    }

    private DoclingException remoteFailure(int status) {
        boolean retryable = status == 408 || status == 429 || status >= 500;
        String code = retryable ? "REMOTE_UNAVAILABLE" : "REMOTE_CLIENT_ERROR";
        return new DoclingException(code, "Docling HTTP 请求失败（" + status + "）", status, retryable);
    }

    private String endpoint(String path) {
        String base = properties.baseUrl();
        if (base.endsWith("/")) {
            return base.substring(0, base.length() - 1) + path;
        }
        return base + path;
    }

    private static void cancel(CompletableFuture<?> future,
                               AtomicReference<BoundedBodySubscriber> bodySubscriber) {
        future.cancel(true);
        BoundedBodySubscriber subscriber = bodySubscriber.get();
        if (subscriber != null) {
            subscriber.cancel();
        }
    }

    private static boolean hasCause(Throwable error, Class<? extends Throwable> type) {
        Throwable current = error;
        while (current != null) {
            if (type.isInstance(current)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static final class RequestLimitException extends IOException {
        private RequestLimitException() {
            super("Docling 上传原件超过大小限制");
        }
    }

    private static final class RequestLimitedInputStream extends FilterInputStream {
        private final long limit;
        private long total;

        private RequestLimitedInputStream(InputStream input, long limit) {
            super(input);
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            if (total >= limit) {
                if (super.read() != -1) {
                    throw new RequestLimitException();
                }
                return -1;
            }
            int value = super.read();
            if (value != -1) {
                total++;
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            if (total >= limit) {
                if (super.read() != -1) {
                    throw new RequestLimitException();
                }
                return -1;
            }
            int allowed = (int) Math.min(length, limit - total);
            int read = super.read(buffer, offset, allowed);
            if (read != -1) {
                total += read;
            }
            return read;
        }
    }

    private static final class BoundedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final int limit;
        private final CallBudget budget;
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private final AtomicReference<Flow.Subscription> subscription = new AtomicReference<>();
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private int total;

        private BoundedBodySubscriber(int limit, CallBudget budget) {
            this.limit = limit;
            this.budget = budget;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription value) {
            if (!subscription.compareAndSet(null, value) || cancelled.get()) {
                value.cancel();
                return;
            }
            value.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            if (cancelled.get()) {
                return;
            }
            try {
                if (budget != null) {
                    budget.check();
                }
                for (ByteBuffer buffer : buffers) {
                    int remaining = buffer.remaining();
                    if (total + remaining > limit) {
                        fail(new DoclingException(
                                "RESPONSE_LIMIT", "Docling 响应超过大小限制", null, false));
                        return;
                    }
                    byte[] bytes = new byte[remaining];
                    buffer.get(bytes);
                    output.write(bytes, 0, bytes.length);
                    total += remaining;
                }
                Flow.Subscription current = subscription.get();
                if (current != null && !cancelled.get()) {
                    current.request(1);
                }
            } catch (RuntimeException error) {
                fail(error);
            }
        }

        @Override
        public void onError(Throwable error) {
            fail(error);
        }

        @Override
        public void onComplete() {
            if (!cancelled.get()) {
                body.complete(output.toByteArray());
            }
        }

        private void cancel() {
            if (cancelled.compareAndSet(false, true)) {
                Flow.Subscription current = subscription.get();
                if (current != null) {
                    current.cancel();
                }
                body.cancel(true);
            }
        }

        private void fail(Throwable error) {
            if (cancelled.compareAndSet(false, true)) {
                Flow.Subscription current = subscription.get();
                if (current != null) {
                    current.cancel();
                }
                body.completeExceptionally(error);
            }
        }
    }

    private static final class DiscardingBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body = CompletableFuture.completedFuture(new byte[0]);

        @Override
        public CompletionStage<byte[]> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            subscription.cancel();
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            // 不读取远程错误正文；订阅已在 onSubscribe 中取消。
        }

        @Override
        public void onError(Throwable error) {
            // HTTP 状态码已经足以进行失败分类。
        }

        @Override
        public void onComplete() {
            // 正文已丢弃。
        }
    }

    private static final class ParseState {
        private final int maxChars;
        private final List<DocumentBlock> blocks = new ArrayList<>();
        private final List<ParseIssue> issues = new ArrayList<>();
        private int chars;
        private boolean truncated;

        private ParseState(int maxChars) {
            this.maxChars = maxChars;
        }

        private boolean add(DocumentBlock block) {
            int count = block.text().codePointCount(0, block.text().length());
            if (chars + count > maxChars) {
                truncated = true;
                issues.add(new ParseIssue(ParseIssue.Severity.WARNING, "TEXT_TRUNCATED",
                        "抽取文本达到配置上限，文档尾部可能未被解析", SourceLocation.unknown()));
                return false;
            }
            blocks.add(block);
            chars += count;
            return true;
        }
    }
}
