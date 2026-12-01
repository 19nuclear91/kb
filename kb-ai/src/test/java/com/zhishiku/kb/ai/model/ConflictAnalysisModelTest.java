package com.zhishiku.kb.ai.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictMaterialIdentity;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictAnalysisStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictBlockKind;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.ToLongFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ConflictAnalysisModelTest {
    private final ChatModelProperties settings = ChatModelPropertiesTest.configured();
    private final OpenAiChatTransport transport = mock(OpenAiChatTransport.class);
    private final AtomicReference<PreparedChatRequest> measured = new AtomicReference<>();

    @Test
    void exactBoundaryMeasuresAndSendsTheSameCompleteMessageOnce() throws Exception {
        var main = source(ConflictSourceRole.MAIN, "𠮷 / 原文\n\"\\");
        var reference = source(ConflictSourceRole.REFERENCE, "参考正文\n末行");
        var model = model(verified(ConflictProtocol.FORMAT_IDENTITY, 1200, request -> {
            measured.set(request);
            return 1000;
        }));
        var input = run(main, reference, 1200);
        var limited = new ConflictProtocol.Run(input.executionId(), input.generation(), input.departmentId(), input.deadline(),
                input.reservationTokens(), input.maxOutputTokens(), 1024, main, reference);
        var plan = model.prepare(limited);
        var request = measured.get();
        var json = new ObjectMapper();
        var wire = json.readTree(request.encode());
        var data = json.readTree(wire.at("/messages/1/content").textValue());

        assertThat(request.formatVersion()).isEqualTo(ConflictProtocol.FORMAT_IDENTITY);
        assertThat(wire.at("/messages/0/role").textValue()).isEqualTo("system");
        assertThat(wire.at("/messages/1/role").textValue()).isEqualTo("user");
        assertThat(data.at("/main/blocks/0/text").textValue()).isEqualTo(main.blocks().getFirst().text());
        assertThat(data.at("/reference/blocks/0/text").textValue()).isEqualTo(reference.blocks().getFirst().text());
        assertThat(data.at("/main/blocks/1/tableCells/1/1").textValue()).isEqualTo("500元");
        assertThat(data.at("/reference/blocks/1/tableCells/1/0").textValue()).isEqualTo("地区A");
        assertThat(data.at("/main/effectiveFrom").textValue()).isEqualTo("2026-01-01");
        assertThat(data.at("/reference/effectiveUntil").textValue()).isEqualTo("2027-01-01");
        assertThat(plan.reservationTokens()).isEqualTo(1200);
        assertThat(wire.get(settings.getOutputTokenField()).intValue()).isEqualTo(200);
        assertThat(wire.has("tools")).isFalse();
        verifyNoInteractions(transport);

        when(transport.stream(request)).thenReturn(Flux.deferContextual(context -> {
            assertThat(context.<Integer>get(ConflictAnalysisModel.RESPONSE_LIMIT_KEY)).isEqualTo(1024);
            return Flux.just(new ModelEvent.Delta("{\"findings\":[]}"), new ModelEvent.FinalUsage(100, 200));
        }));
        var outcome = model.analyze(plan).block();
        assertThat(outcome.status()).isEqualTo(ConflictAnalysisStatus.COMPLETED);
        assertThat(outcome.usageStatus()).isEqualTo(ConflictUsageStatus.KNOWN);
        assertThat(outcome.promptTokens()).isEqualTo(100);
        assertThat(outcome.result().findings()).isEmpty();
        var duplicate = model.analyze(plan).block();
        assertThat(duplicate.status()).isEqualTo(ConflictAnalysisStatus.FAILED);
        assertThat(duplicate.failureCode()).isEqualTo("MODEL_UNAVAILABLE");
        verify(transport).stream(request);
        verifyNoMoreInteractions(transport);
    }

    @Test
    void invalidOrTruncatedOutputNeverReturnsAPartialResultAndRetainsKnownUsage() {
        var model = model(verified(ConflictProtocol.FORMAT_IDENTITY, 12000, request -> {
            measured.set(request);
            return 1000;
        }));
        var plan = model.prepare(sample(1200));
        var request = measured.get();
        when(transport.stream(request)).thenReturn(Flux.just(new ModelEvent.Delta("{\"findings\":["),
                new ModelEvent.FinalUsage(30, 20)));

        var outcome = model.analyze(plan).block();

        assertThat(outcome.status()).isEqualTo(ConflictAnalysisStatus.FAILED);
        assertThat(outcome.failureCode()).isEqualTo("OUTPUT_INVALID");
        assertThat(outcome.result()).isNull();
        assertThat(outcome.usageStatus()).isEqualTo(ConflictUsageStatus.KNOWN);
        assertThat(outcome.promptTokens()).isEqualTo(30);
    }

    @Test
    void lengthTerminatedOutputIsReportedAsTruncatedAndNeverDelivered() {
        var model = model(verified(ConflictProtocol.FORMAT_IDENTITY, 12000, request -> {
            measured.set(request);
            return 1000;
        }));
        var plan = model.prepare(sample(1200));
        var request = measured.get();
        when(transport.stream(request)).thenReturn(Flux.error(
                new ChatModelFailure(ChatModelFailure.Kind.OUTPUT_TRUNCATED)));

        var outcome = model.analyze(plan).block();

        assertThat(outcome.status()).isEqualTo(ConflictAnalysisStatus.FAILED);
        assertThat(outcome.failureCode()).isEqualTo("OUTPUT_TRUNCATED");
        assertThat(outcome.result()).isNull();
        assertThat(outcome.usageStatus()).isEqualTo(ConflictUsageStatus.UNKNOWN);
        verify(transport).stream(request);
        verifyNoMoreInteractions(transport);
    }

    @Test
    void transportFailureDoesNotRetryAndUnknownUsageIsNotReportedAsZero() {
        var model = model(verified(ConflictProtocol.FORMAT_IDENTITY, 12000, request -> {
            measured.set(request);
            return 1000;
        }));
        var plan = model.prepare(sample(1200));
        var request = measured.get();
        when(transport.stream(request)).thenReturn(Flux.error(new ChatModelFailure(ChatModelFailure.Kind.HTTP_REJECTED)));

        var outcome = model.analyze(plan).block();

        assertThat(outcome.status()).isEqualTo(ConflictAnalysisStatus.FAILED);
        assertThat(outcome.failureCode()).isEqualTo("MODEL_UNAVAILABLE");
        assertThat(outcome.result()).isNull();
        assertThat(outcome.usageStatus()).isEqualTo(ConflictUsageStatus.UNKNOWN);
        assertThat(outcome.promptTokens()).isNull();
        verify(transport).stream(request);
        verifyNoMoreInteractions(transport);
    }

    @Test
    void otherFormatsAndFailedVerifiedCounterDoNotFallBackToEstimate() {
        var request = sample(12000);
        var wrong = verified(ChatPromptRenderer.FORMAT_VERSION, 12000, ignored -> 0);
        rejects(() -> model(wrong).prepare(request), ChatModelFailure.Kind.BUDGET_UNAVAILABLE);
        var broken = verified(ConflictProtocol.FORMAT_IDENTITY, 12000, ignored -> {
            throw new IllegalStateException("internal failure");
        });
        rejects(() -> model(broken).prepare(request), ChatModelFailure.Kind.BUDGET_UNAVAILABLE);
        verifyNoInteractions(transport);
    }

    @Test
    void estimatedIsExplicitAndIncludesSafetyMarginAtCapacity() {
        var request = sample(12000);
        rejects(() -> model().prepare(request), ChatModelFailure.Kind.BUDGET_UNAVAILABLE);
        var capture = model(verified(ConflictProtocol.FORMAT_IDENTITY, 12000, prepared -> {
            measured.set(prepared);
            return 1;
        }));
        capture.prepare(request);
        var estimateSettings = ConfiguredEstimatedTokenBudgetTest.settings();
        settings.setBudget(estimateSettings);
        var identity = new ChatModelIdentity(settings.rootUri(), settings.getModel(), ConflictProtocol.FORMAT_IDENTITY);
        long count = new ConfiguredEstimatedTokenBudget(identity, estimateSettings).count(measured.get()).tokens();
        long exact = count + request.maxOutputTokens() + estimateSettings.getSafetyMarginTokens();
        var estimator = model();
        assertThat(estimator.prepare(sample(exact)).reservationTokens()).isEqualTo(exact);
        rejects(() -> estimator.prepare(sample(exact - 1)), ChatModelFailure.Kind.PAYLOAD_LIMIT);
        verifyNoInteractions(transport);
    }

    @Test
    void fullPairExceedsTokenOrFinalEncodingLimitWithoutSendingAnything() {
        var request = sample(1199);
        var strict = verified(ConflictProtocol.FORMAT_IDENTITY, 12000, prepared -> {
            measured.set(prepared);
            return 1000;
        });
        rejects(() -> model(strict).prepare(request), ChatModelFailure.Kind.PAYLOAD_LIMIT);
        int exact = measured.get().encode().length;
        settings.setMaxRequestBytes(exact);
        assertThat(model(strict).prepare(sample(1200))).isNotNull();
        settings.setMaxRequestBytes(exact - 1);
        measured.set(null);
        rejects(() -> model(strict).prepare(sample(1200)), ChatModelFailure.Kind.PAYLOAD_LIMIT);
        assertThat(measured.get()).isNull();
        verifyNoInteractions(transport);
    }

    @Test
    void sourceLimitCountsTableCellsAndDoesNotTruncateThePair() {
        var source = source(ConflictSourceRole.MAIN, "文".repeat(250_000));
        var run = run(source, source(ConflictSourceRole.REFERENCE, "短文"), 12000);
        var strict = verified(ConflictProtocol.FORMAT_IDENTITY, 12000, ignored -> 1);
        rejects(() -> model(strict).prepare(run), ChatModelFailure.Kind.PAYLOAD_LIMIT);
        verifyNoInteractions(transport);
    }

    private ConflictAnalysisModel model(ChatTokenBudget... verified) {
        return new ConflictAnalysisModel(settings, transport, List.of(verified), 12000);
    }

    private ChatTokenBudget verified(String format, long window, ToLongFunction<PreparedChatRequest> counter) {
        var policy = mock(ChatTokenBudget.class);
        when(policy.identity()).thenReturn(new ChatModelIdentity(settings.rootUri(), settings.getModel(), format));
        when(policy.contextWindowTokens()).thenReturn(window);
        when(policy.inputTokenUpperBound(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> counter.applyAsLong(call.getArgument(0)));
        return policy;
    }

    private static void rejects(Runnable operation, ChatModelFailure.Kind kind) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(ChatModelFailure.class,
                failure -> assertThat(failure.kind()).isEqualTo(kind));
    }

    private static ConflictProtocol.Run sample(long reservation) {
        return run(source(ConflictSourceRole.MAIN, "主文"), source(ConflictSourceRole.REFERENCE, "参考"), reservation);
    }

    static ConflictProtocol.Run run(ConflictProtocol.Source main, ConflictProtocol.Source reference, long reservation) {
        return new ConflictProtocol.Run(UUID.randomUUID(), 1, 5, Instant.parse("2026-11-30T12:00:00Z"),
                reservation, 200, 4 * 1024 * 1024, main, reference);
    }

    static ConflictProtocol.Source source(ConflictSourceRole role, String text) {
        boolean main = role == ConflictSourceRole.MAIN;
        var blocks = List.of(new ConflictProtocol.Block(0, ConflictBlockKind.PARAGRAPH, "章", null, text,
                        null, null, null, null, null, null),
                new ConflictProtocol.Block(1, ConflictBlockKind.TABLE, null, 2, "",
                        null, null, null, null, "表1", List.of(List.of("地区", "费用"), List.of("地区A", "500元"))));
        return new ConflictProtocol.Source(role, main ? 1 : 2, main ? 11 : 22, 1,
                ConflictApplicabilityKind.DATE, LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1),
                23, 0, ConflictMaterialIdentity.parserIdentity("parser", "1"),
                ConflictMaterialIdentity.structureDigest(blocks), blocks);
    }
}
