package com.zhishiku.kb.app.controller.answercard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.auth.service.EpochSessionService;
import com.zhishiku.kb.app.config.AnswerCardResponseFilter;
import com.zhishiku.kb.app.config.AnswerCardSearchProperties;
import com.zhishiku.kb.app.config.EpochAuthenticationInterceptor;
import com.zhishiku.kb.app.config.GlobalExceptionHandler;
import com.zhishiku.kb.app.domain.vo.answercard.AnswerCardReceipt;
import com.zhishiku.kb.app.domain.vo.answercard.AnswerCardViews;
import com.zhishiku.kb.app.domain.vo.answercard.AnswerCardImpactViews;
import com.zhishiku.kb.app.service.answercard.AnswerCardFailure;
import com.zhishiku.kb.app.service.answercard.AnswerCardImpactReadService;
import com.zhishiku.kb.app.service.answercard.AnswerCardReadService;
import com.zhishiku.kb.app.service.answercard.AnswerCardWriteService;
import com.zhishiku.kb.app.service.impl.answercard.AnswerCardSearchExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 只使用MockMvc内存派发，不启动业务服务、不监听端口。 */
class AnswerCardControllerTest {
    private final AnswerCardReadService reads = mock(AnswerCardReadService.class);
    private final AnswerCardWriteService writes = mock(AnswerCardWriteService.class);
    private final AnswerCardImpactReadService impacts = mock(AnswerCardImpactReadService.class);
    private final AnswerCardSearchExecutor executor = new AnswerCardSearchExecutor(new AnswerCardSearchProperties(2, 1, 5000, 262144), new ObjectMapper().findAndRegisterModules());
    private MockMvc mvc;
    private final EpochSessionService.Session actor = new EpochSessionService.Session(9007199254740993L, 2, null, false, Instant.now());
    private static final String CREATE = """
            {"spaceId":"9","content":{"question":"问题","aliases":[],"answer":"","applicabilityText":"",
            "dates":{"effectiveFrom":null,"untilKind":"UNDECLARED","effectiveUntil":null},"sources":[]}}
            """;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new AnswerCardController(reads, writes, executor, impacts))
                .setControllerAdvice(new AnswerCardAdvice(), new GlobalExceptionHandler())
                .addFilters(new AnswerCardResponseFilter()).build();
    }

    @AfterEach
    void close() {
        executor.close();
    }

    @Test
    void allPathsRequireVerifiedSessionAndPasswordGateBeforeBusinessReads() throws Exception {
        mvc.perform(get("/api/answer-cards")).andExpect(status().isUnauthorized()).andExpect(header().string("Cache-Control", "no-store"));
        for (String path : List.of("/api/answer-cards/impacts/documents/31/versions/33",
                "/api/answer-cards/impacts/mine", "/api/answer-cards/impacts/tasks/9",
                "/api/answer-cards/impacts/tasks/9/changes", "/api/answer-cards/impacts/tasks/9/history",
                "/api/answer-cards/impacts/initialization")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized()).andExpect(header().string("Cache-Control", "no-store"));
        }
        var restricted = new EpochSessionService.Session(7, 2, null, true, Instant.now());
        mvc.perform(get("/api/answer-cards").requestAttr(EpochAuthenticationInterceptor.VERIFIED, restricted))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist("X-Answer-Card-Version"));
        verifyNoInteractions(reads, writes, impacts);
    }

    @Test
    void impactMineUsesTheVersionedNoStoreEnvelopeAndRejectsDuplicateFilters() throws Exception {
        when(impacts.mine(eq(actor.userId()), any())).thenReturn(
                new AnswerCardImpactViews.Page<>(List.of(), false, null, LocalDate.of(2026, 12, 19)));
        mvc.perform(get("/api/answer-cards/impacts/mine")
                        .requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Answer-Card-Version", "1"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.asOfDate").value("2026-12-19"));
        mvc.perform(get("/api/answer-cards/impacts/mine?status=PENDING&status=EDITING")
                        .requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isBadRequest())
                .andExpect(header().doesNotExist("X-Answer-Card-Version"));
        verify(impacts).mine(eq(actor.userId()), any());
    }

    @Test
    void documentVersionImpactKeepsItsFixedTargetAndRejectsDuplicateFilters() throws Exception {
        when(impacts.documents(eq(actor.userId()), eq(31L), eq(33L), any())).thenReturn(
                new AnswerCardImpactViews.DocumentPage("31", "33", "PENDING",
                        new AnswerCardImpactViews.StatusCounts("1", "0", "0", "0", "0"), List.of(),
                        false, null, LocalDate.of(2026, 12, 19)));

        mvc.perform(get("/api/answer-cards/impacts/documents/31/versions/33?limit=1")
                        .requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isOk()).andExpect(header().string("X-Answer-Card-Version", "1"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.documentId").value("31"))
                .andExpect(jsonPath("$.data.versionId").value("33"))
                .andExpect(jsonPath("$.data.statusCounts.PENDING").value("1"));
        mvc.perform(get("/api/answer-cards/impacts/documents/31/versions/33?status=PENDING&status=COMPLETED")
                        .requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isBadRequest()).andExpect(header().doesNotExist("X-Answer-Card-Version"));
        verify(impacts).documents(eq(actor.userId()), eq(31L), eq(33L), any());
    }

    @Test
    void initializationProgressHasNoDrilldownAndKeepsTheVersionedNoStoreEnvelope() throws Exception {
        when(impacts.initialization(actor.userId())).thenReturn(new AnswerCardImpactViews.Initialization(
                "SCANNING", "12", "3", new AnswerCardImpactViews.InitializationFailures("1", "2", "0"),
                OffsetDateTime.parse("2026-12-19T12:00:00+08:00")));

        mvc.perform(get("/api/answer-cards/impacts/initialization")
                        .requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Answer-Card-Version", "1"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.phase").value("SCANNING"))
                .andExpect(jsonPath("$.data.checkedCount").value("12"))
                .andExpect(jsonPath("$.data.unresolvedFailures").value("3"))
                .andExpect(jsonPath("$.data.failureCounts.DISCOVERY_FAILED").value("1"))
                .andExpect(jsonPath("$.data.failureCounts.CARD_CHECK_FAILED").value("2"))
                .andExpect(jsonPath("$.data.failureCounts.SUMMARY_FAILED").value("0"))
                .andExpect(jsonPath("$.data.cut").doesNotExist())
                .andExpect(jsonPath("$.data.ceiling").doesNotExist())
                .andExpect(jsonPath("$.data.cursorId").doesNotExist());
        mvc.perform(get("/api/answer-cards/impacts/initialization?spaceId=9")
                        .requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isBadRequest())
                .andExpect(header().doesNotExist("X-Answer-Card-Version"));
        verify(impacts).initialization(actor.userId());
    }

    @Test
    void initializationDependencyFailureDoesNotBecomeAZeroProgressResponse() throws Exception {
        when(impacts.initialization(actor.userId())).thenThrow(new IllegalStateException("private initialization details"));

        mvc.perform(get("/api/answer-cards/impacts/initialization")
                        .requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("X-Answer-Card-Version"))
                .andExpect(jsonPath("$.message").value("标准答案功能暂不可用"));
    }

    @Test
    void fixedTaskAndHistoryEndpointsKeepExactIdsAndRejectUnexpectedOrRepeatedParameters() throws Exception {
        var timestamp = OffsetDateTime.parse("2026-12-19T12:00:00+08:00");
        when(impacts.task(actor.userId(), 9007199254740993L)).thenReturn(new AnswerCardImpactViews.Task(
                "9007199254740993", "9007199254740995", "9", "标准答案问题", "COMPLETED", "9007199254740997",
                timestamp, false, null, "9007199254740999", "3", timestamp, false,
                new AnswerCardViews.Person("9007199254740992", "结案责任人"), "NOT_YET_EFFECTIVE", List.of()));
        when(impacts.changes(eq(actor.userId()), eq(9007199254740993L), any())).thenReturn(
                new AnswerCardImpactViews.Page<>(List.of(new AnswerCardImpactViews.Change("9007199254741001", "31",
                        "PUBLICATION", timestamp, timestamp, "9007199254741003", "9007199254741005", null, null, false)),
                        false, null, LocalDate.of(2026, 12, 19)));
        when(impacts.history(eq(actor.userId()), eq(9007199254740993L), any())).thenReturn(
                new AnswerCardImpactViews.Page<>(List.of(new AnswerCardImpactViews.History("9007199254741007",
                        "APPROVED", timestamp, timestamp, "独立审核通过", "9007199254740999", "3")),
                        false, null, LocalDate.of(2026, 12, 19)));

        mvc.perform(get("/api/answer-cards/impacts/tasks/9007199254740993")
                        .requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.taskId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.responsible.userId").value("9007199254740992"))
                .andExpect(jsonPath("$.data.completedAvailability").value("NOT_YET_EFFECTIVE"))
                .andExpect(jsonPath("$.data.cardId").value("9007199254740995"));
        mvc.perform(get("/api/answer-cards/impacts/tasks/9007199254740993/changes?limit=100")
                        .requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.taskId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.items[0].changeId").value("9007199254741001"));
        mvc.perform(get("/api/answer-cards/impacts/tasks/9007199254740993/history?limit=20")
                        .requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.taskId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.items[0].historyId").value("9007199254741007"));
        mvc.perform(get("/api/answer-cards/impacts/tasks/9007199254740993?status=PENDING")
                        .requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isBadRequest()).andExpect(header().doesNotExist("X-Answer-Card-Version"));
        mvc.perform(get("/api/answer-cards/impacts/tasks/9007199254740993/history?limit=20&limit=21")
                        .requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isBadRequest()).andExpect(header().doesNotExist("X-Answer-Card-Version"));
        mvc.perform(get("/api/answer-cards/impacts/tasks/9223372036854775808")
                        .requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isBadRequest()).andExpect(header().doesNotExist("X-Answer-Card-Version"));
    }

    @Test
    void impactTaskPreservesHiddenForbiddenAndUnavailableStatusWithoutCache() throws Exception {
        when(impacts.task(eq(actor.userId()), eq(9L))).thenThrow(
                AnswerCardFailure.forbidden(), AnswerCardFailure.hidden(), AnswerCardFailure.unavailable());

        mvc.perform(get("/api/answer-cards/impacts/tasks/9").requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isForbidden()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get("/api/answer-cards/impacts/tasks/9").requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isNotFound()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get("/api/answer-cards/impacts/tasks/9").requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isServiceUnavailable()).andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void createAndCommandQueryKeepStringIdentityAndOnlyReturnBoundReceipt() throws Exception {
        var receipt = new AnswerCardReceipt("9007199254740994", "0", "11", "12", null, null, null, "DRAFT",
                OffsetDateTime.parse("2026-11-26T10:00:00+08:00"), false);
        when(writes.execute(eq(actor.userId()), eq("create-1"), any())).thenReturn(receipt);
        mvc.perform(post("/api/answer-cards").requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor)
                        .contentType(MediaType.APPLICATION_JSON).header("X-Request-Id", "create-1").content(CREATE))
                .andExpect(status().isOk()).andExpect(header().string("X-Answer-Card-Version", "1"))
                .andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data.cardId").value("9007199254740994"))
                .andExpect(jsonPath("$.data.question").doesNotExist()).andExpect(jsonPath("$.data.sources").doesNotExist());
        String query = "{\"operation\":\"ANSWER_CARD_CREATE\",\"requestId\":\"create-1\",\"cardId\":null,\"reviewId\":null,\"payload\":" + CREATE + "}";
        when(writes.query(eq(actor.userId()), eq("create-1"), any())).thenReturn(receipt.replay());
        mvc.perform(post("/api/answer-cards/commands/query").requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor)
                        .contentType(MediaType.APPLICATION_JSON).content(query))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("COMMITTED"))
                .andExpect(jsonPath("$.data.receipt.replayed").value(true));
    }

    @Test
    void badInputLimitsAndDependenciesRemainSafeAndPrivate() throws Exception {
        mvc.perform(post("/api/answer-cards").requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor)
                        .contentType(MediaType.APPLICATION_JSON).header("X-Request-Id", "x").content(CREATE.replace("\"spaceId\":\"9\"", "\"spaceId\":9")))
                .andExpect(status().isBadRequest()).andExpect(header().doesNotExist("X-Answer-Card-Version"));
        mvc.perform(post("/api/answer-cards/search").contentType(MediaType.APPLICATION_JSON).content("x".repeat(16385)))
                .andExpect(status().isPayloadTooLarge()).andExpect(header().string("Cache-Control", "no-store"));
        verify(writes, never()).execute(anyLong(), anyString(), any());
        when(reads.browse(anyLong(), any())).thenThrow(new IllegalStateException("private query and source"));
        mvc.perform(get("/api/answer-cards").requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.message").value("标准答案功能暂不可用"));
    }

    @Test
    void successfulEmptySearchHasOwnProtocolWhileUnsupportedFiltersNeverReachSearch() throws Exception {
        when(reads.search(eq(actor.userId()), eq("问题"), eq(null), eq(10))).thenReturn(new AnswerCardViews.Search(List.of(),
                LocalDate.of(2026, 11, 26), OffsetDateTime.parse("2026-11-26T10:00:00+08:00"), "问题", null));
        mvc.perform(post("/api/answer-cards/search").requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"问题\"}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Answer-Card-Version", "1")).andExpect(jsonPath("$.data.items").isEmpty());
        mvc.perform(post("/api/answer-cards/search").requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"问题\"}"))
                .andExpect(jsonPath("$.data.asOfDate").value("2026-11-26"))
                .andExpect(jsonPath("$.data.evaluatedAt").isString());
        mvc.perform(post("/api/answer-cards/search").requestAttr(EpochAuthenticationInterceptor.VERIFIED, actor)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"private\",\"fileType\":\"pdf\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("标准答案请求无效"));
        verify(reads, never()).search(eq(actor.userId()), eq("private"), any(), any(int.class));
    }
}
