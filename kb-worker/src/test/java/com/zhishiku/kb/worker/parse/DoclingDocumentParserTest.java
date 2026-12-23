package com.zhishiku.kb.worker.parse;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.zhishiku.kb.common.embedding.CallBudget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DoclingDocumentParserTest {

    @Test
    void uploadsMultipartRequestAndMapsJsonContent() throws Exception {
        String fixture = Files.readString(Path.of("src/test/resources/docling/v1-success.json"));
        AtomicReference<String> method = new AtomicReference<>();
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> apiKey = new AtomicReference<>();
        AtomicReference<String> traceParent = new AtomicReference<>();
        AtomicReference<String> traceState = new AtomicReference<>();
        AtomicReference<String> baggage = new AtomicReference<>();
        AtomicReference<String> sessionToken = new AtomicReference<>();
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> contentType = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/v1/convert/file", exchange -> {
            method.set(exchange.getRequestMethod());
            path.set(exchange.getRequestURI().getPath());
            apiKey.set(exchange.getRequestHeaders().getFirst("X-Api-Key"));
            traceParent.set(exchange.getRequestHeaders().getFirst("traceparent"));
            traceState.set(exchange.getRequestHeaders().getFirst("tracestate"));
            baggage.set(exchange.getRequestHeaders().getFirst("baggage"));
            sessionToken.set(exchange.getRequestHeaders().getFirst("satoken"));
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
            byte[] response = fixture.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            var properties = new DoclingProperties(
                    "http://localhost:" + server.getAddress().getPort(),
                    "docling-secret", 5, 10, 1024 * 1024, 64, "1.43.0");
            var parser = new DoclingDocumentParser(properties, new ObjectMapper());

            var document = parser.parseDocument(new ByteArrayInputStream("file".getBytes(StandardCharsets.UTF_8)),
                    "sample.pdf", "application/pdf", 1000, null);

            assertThat(method.get()).isEqualTo("POST");
            assertThat(path.get()).isEqualTo("/v1/convert/file");
            assertThat(apiKey.get()).isEqualTo("docling-secret");
            assertThat(traceParent.get()).isNull();
            assertThat(traceState.get()).isNull();
            assertThat(baggage.get()).isNull();
            assertThat(sessionToken.get()).isNull();
            assertThat(authorization.get()).isNull();
            assertThat(contentType.get()).startsWith("multipart/form-data; boundary=");
            assertThat(requestBody.get()).contains("name=\"files\"; filename=\"sample.pdf\"")
                    .contains("name=\"to_formats\"").contains("\r\njson\r\n").contains("file");
            assertThat(document.parserName()).isEqualTo("docling");
            assertThat(document.parserVersion()).isEqualTo("1.43.0");
            assertThat(document.blocks()).singleElement().satisfies(block -> {
                assertThat(block.text()).isEqualTo("fixture");
                assertThat(block.pageNo()).isEqualTo(1);
                assertThat(block.source().locator()).contains("#/texts/0");
                assertThat(block.source().locator())
                        .contains("@bbox=10.0,20.0,80.0,30.0;origin=BOTTOMLEFT");
            });
        } finally {
            server.stop(0);
        }
    }

    @Test
    void mapsSyntheticMergedTableWithoutLoadingARealDocument() throws Exception {
        String response = """
                {
                  "status":"success",
                  "document":{"json_content":{
                    "body":{"children":[{"$ref":"#/tables/0"}]},
                    "texts":[],
                    "tables":[{"self_ref":"#/tables/0","label":"table","data":{"grid":[[
                      {"self_ref":"#/tables/0/data/0/0","text":"合并","row_span":2,"col_span":1,"prov":[{"page_no":2,"charspan":[5,9]}]},
                      {"self_ref":"#/tables/0/data/0/1","text":"值"}
                    ],[
                      {"self_ref":"#/tables/0/data/1/1","text":"二","start_row_offset_idx":1,"start_col_offset_idx":1,"prov":[{"page_no":3}]}
                    ]]}}]
                  }}
                }
                """;
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/v1/convert/file", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var properties = new DoclingProperties(
                    "http://localhost:" + server.getAddress().getPort(),
                    "secret", 5, 10, 1024 * 1024, 64, "1.43.0");
            var parser = new DoclingDocumentParser(properties, new ObjectMapper());
            var document = parser.parseDocument(new ByteArrayInputStream(new byte[]{1}),
                    "table.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    1000, null);

            assertThat(document.blocks()).singleElement().satisfies(block -> {
                assertThat(block.kind()).isEqualTo(com.zhishiku.kb.worker.parse.model.DocumentBlock.Kind.TABLE);
                assertThat(block.tableCells()).contains(List.of("合并", "值"));
                assertThat(block.tableStructure().cells().getFirst().rowSpan()).isEqualTo(2);
                assertThat(block.tableStructure().cells().getFirst().columnSpan()).isEqualTo(1);
                assertThat(block.tableStructure().cells().getFirst().source().pageNo()).isEqualTo(2);
                assertThat(block.tableStructure().cells().getFirst().source().charStart()).isEqualTo(5);
                assertThat(block.tableStructure().cells().getFirst().source().charEnd()).isEqualTo(9);
                assertThat(block.tableStructure().cells().get(1).source().pageNo()).isNull();
                assertThat(block.tableStructure().cells().get(1).source().charStart()).isNull();
            });
        } finally {
            server.stop(0);
        }
    }

    @Test
    void handlesPartialSuccessAndStopsAtStructureBoundary() throws Exception {
        String response = """
                {
                  "status":"partial_success",
                  "errors":[{"message":"optional image skipped"},
                    {"message":"Bearer private-key token=abc /srv/internal/secret"}],
                  "document":{"json_content":{
                    "body":{"children":[{"$ref":"#/texts/0"},{"$ref":"#/texts/1"}]},
                    "texts":[
                      {"self_ref":"#/texts/0","label":"text","text":"one"},
                      {"self_ref":"#/texts/1","label":"text","text":"second block"}
                    ]
                  }}
                }
                """;

        var document = parseResponse(response, 3);

        assertThat(document.blocks()).singleElement().extracting(block -> block.text()).isEqualTo("one");
        assertThat(document.truncated()).isTrue();
        assertThat(document.issues().stream().filter(issue -> "DOCLING_WARNING".equals(issue.code())))
                .hasSize(2);
        assertThat(document.issues()).noneMatch(issue -> issue.message().contains("private-key")
                || issue.message().contains("/srv/internal/secret"));
        assertThat(document.issues()).anyMatch(issue -> "TEXT_TRUNCATED".equals(issue.code()));
    }

    @Test
    void mapsHeadingListAndCodeInDocumentOrder() throws Exception {
        String response = """
                {"status":"success","document":{"json_content":{
                  "body":{"children":[{"$ref":"#/texts/0"},{"$ref":"#/texts/1"},
                    {"$ref":"#/texts/2"},{"$ref":"#/texts/3"}]},
                  "texts":[
                    {"self_ref":"#/texts/0","label":"section_header","text":"标题"},
                    {"self_ref":"#/texts/1","label":"text","text":"正文"},
                    {"self_ref":"#/texts/2","label":"list_item","text":"列表项"},
                    {"self_ref":"#/texts/3","label":"code","text":"x = 1"}
                  ]
                }}}
                """;

        var document = parseResponse(response, 1000);

        assertThat(document.blocks()).extracting(block -> block.kind()).containsExactly(
                com.zhishiku.kb.worker.parse.model.DocumentBlock.Kind.HEADING,
                com.zhishiku.kb.worker.parse.model.DocumentBlock.Kind.PARAGRAPH,
                com.zhishiku.kb.worker.parse.model.DocumentBlock.Kind.LIST_ITEM,
                com.zhishiku.kb.worker.parse.model.DocumentBlock.Kind.CODE);
        assertThat(document.blocks().get(1).headingPath()).isEqualTo("标题");
    }

    @Test
    void rejectsFailureStatusAsPermanentDoclingError() throws Exception {
        String response = """
                {"status":"failure","errors":[{"message":"unsupported input"}]}
                """;

        assertThatThrownBy(() -> parseResponse(response, 1000))
                .isInstanceOf(DoclingException.class)
                .extracting(error -> ((DoclingException) error).code())
                .isEqualTo("PARSER_ERROR");
    }

    @Test
    void rejectsMissingJsonContentAndUnknownStatus() {
        assertThatThrownBy(() -> parseResponse("{\"status\":\"success\",\"document\":{}}", 1000))
                .isInstanceOf(DoclingException.class)
                .extracting(error -> ((DoclingException) error).code())
                .isEqualTo("INVALID_RESPONSE");
        assertThatThrownBy(() -> parseResponse(
                "{\"status\":\"unknown\",\"document\":{\"json_content\":{}}}", 1000))
                .isInstanceOf(DoclingException.class)
                .extracting(error -> ((DoclingException) error).code())
                .isEqualTo("INVALID_RESPONSE");
    }

    @Test
    void rejectsJsonBeyondConfiguredNestingDepth() {
        String response = "{\"status\":\"success\",\"document\":{\"json_content\":{"
                + "\"a\":{\"b\":{\"c\":{\"d\":1}}}}}}";
        assertThatThrownBy(() -> parseResponse(response, 1000, 1024 * 1024, 4))
                .isInstanceOf(DoclingException.class)
                .extracting(error -> ((DoclingException) error).code())
                .isEqualTo("INVALID_RESPONSE");
    }

    @Test
    void enforcesResponseByteLimitAndHttpRetryClassification() throws Exception {
        String oversized = "{\"status\":\"success\",\"errors\":[\"" + "x".repeat(2048)
                + "\"],\"document\":{\"json_content\":{}}}";
        assertThatThrownBy(() -> parseResponse(oversized, 1000, 1024))
                .isInstanceOf(DoclingException.class)
                .extracting(error -> ((DoclingException) error).code())
                .isEqualTo("RESPONSE_LIMIT");

        for (int status : List.of(408, 429, 500, 503)) {
            DoclingException error = parseHttpStatus(status);
            assertThat(error.retryable()).as("HTTP %s", status).isTrue();
            assertThat(error.getMessage()).doesNotContain("remote-secret", "/srv/internal");
        }
        for (int status : List.of(400, 401, 403, 413)) {
            DoclingException error = parseHttpStatus(status);
            assertThat(error.retryable()).as("HTTP %s", status).isFalse();
            assertThat(error.getMessage()).doesNotContain("remote-secret", "/srv/internal");
        }
    }

    @Test
    void rejectsOriginalThatExceedsUploadByteLimit() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/v1/convert/file", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.close();
        });
        server.start();
        try {
            var properties = new DoclingProperties(
                    "http://localhost:" + server.getAddress().getPort(),
                    "secret", 5, 10, 1024L * 1024, 1024L, 64, "1.43.0");
            var parser = new DoclingDocumentParser(properties, new ObjectMapper());
            assertThatThrownBy(() -> parser.parseDocument(
                    new ByteArrayInputStream(new byte[2048]), "sample.pdf", "application/pdf",
                    1000, null))
                    .isInstanceOf(DoclingException.class)
                    .extracting(error -> ((DoclingException) error).code())
                    .isEqualTo("REQUEST_LIMIT");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void cancelsLocalHttpWaitWhenBudgetStops() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/v1/convert/file", exchange -> {
            try {
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write("{".getBytes(StandardCharsets.UTF_8));
                exchange.getResponseBody().flush();
                Thread.sleep(1_500);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (java.io.IOException ignored) {
                // 客户端取消后服务端写入失败属于预期。
            } finally {
                exchange.close();
            }
        });
        server.start();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            var properties = new DoclingProperties(
                    "http://localhost:" + server.getAddress().getPort(),
                    "secret", 5, 10, 1024 * 1024, 64, "1.43.0");
            var parser = new DoclingDocumentParser(properties, new ObjectMapper());
            var budget = new TestBudget();
            Future<?> call = executor.submit(() -> parser.parseDocument(
                    new ByteArrayInputStream(new byte[]{1}), "sample.pdf", "application/pdf",
                    1000, budget));

            Thread.sleep(100);
            budget.cancel();

            assertThatThrownBy(() -> call.get(3, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(DoclingException.class);
        } finally {
            executor.shutdownNow();
            server.stop(0);
        }
    }

    private com.zhishiku.kb.worker.parse.model.ParsedDocument parseResponse(
            String response, int maxExtractedChars) throws Exception {
        return parseResponse(response, maxExtractedChars, 1024 * 1024, 64);
    }

    private com.zhishiku.kb.worker.parse.model.ParsedDocument parseResponse(
            String response, int maxExtractedChars, long maxResponseBytes) throws Exception {
        return parseResponse(response, maxExtractedChars, maxResponseBytes, 64);
    }

    private com.zhishiku.kb.worker.parse.model.ParsedDocument parseResponse(
            String response, int maxExtractedChars, long maxResponseBytes, int maxJsonDepth) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/v1/convert/file", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var properties = new DoclingProperties(
                    "http://localhost:" + server.getAddress().getPort(),
                    "secret", 5, 10, maxResponseBytes, maxJsonDepth, "1.43.0");
            var parser = new DoclingDocumentParser(properties, new ObjectMapper());
            return parser.parseDocument(new ByteArrayInputStream(new byte[]{1}),
                    "sample.pdf", "application/pdf", maxExtractedChars, null);
        } finally {
            server.stop(0);
        }
    }

    private DoclingException parseHttpStatus(int status) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/v1/convert/file", exchange -> {
            try {
                exchange.getRequestBody().readAllBytes();
                byte[] response = "remote-secret /srv/internal/path".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, response.length);
                exchange.getResponseBody().write(response);
            } catch (java.io.IOException ignored) {
                // HTTP 错误响应会由客户端丢弃，不要求服务端继续写完整正文。
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            var properties = new DoclingProperties(
                    "http://localhost:" + server.getAddress().getPort(),
                    "secret", 5, 10, 1024 * 1024, 64, "1.43.0");
            var parser = new DoclingDocumentParser(properties, new ObjectMapper());
            try {
                parser.parseDocument(new ByteArrayInputStream(new byte[]{1}),
                        "sample.pdf", "application/pdf", 1000, null);
            } catch (DoclingException error) {
                return error;
            }
            throw new AssertionError("HTTP error status was accepted: " + status);
        } finally {
            server.stop(0);
        }
    }

    private static final class TestBudget implements CallBudget {
        private Runnable cancellation;

        @Override
        public long remainingNanos() {
            return TimeUnit.SECONDS.toNanos(10);
        }

        @Override
        public int maxResponseBytes() {
            return 1024 * 1024;
        }

        @Override
        public void check() {
        }

        @Override
        public Registration onCancel(Runnable action) {
            cancellation = action;
            return () -> cancellation = null;
        }

        @Override
        public Registration limitTo(long nanos) {
            return () -> {
            };
        }

        private void cancel() {
            if (cancellation != null) {
                cancellation.run();
            }
        }
    }
}
