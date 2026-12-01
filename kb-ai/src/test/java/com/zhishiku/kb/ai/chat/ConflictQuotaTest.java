package com.zhishiku.kb.ai.chat;

import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictAnalysisStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictSettlementStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import com.zhishiku.kb.common.security.QuotaPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.JsePlatform;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 实际Lua脚本配合内存Redis命令替身；不启动Redis或网络。 */
class ConflictQuotaTest {
    private final AiProperties config = new AiProperties("http://app.invalid", 8, 60000, 60, 8000, 24000, 60, 1);
    private final ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ReactiveValueOperations<String, String> values = mock(ReactiveValueOperations.class);
    private final QuotaPrincipalClient principals = mock(QuotaPrincipalClient.class);
    private final ChatQuotaAuditService quota = new ChatQuotaAuditService(config, mock(ChatAuditSink.class), principals, redis);
    private final Globals lua = JsePlatform.standardGlobals();
    private final String department = config.quotaKeyPrefix() + ":dept:42";
    private int lostConfirmations;

    @BeforeEach
    void setup() throws Exception {
        try (var input = Objects.requireNonNull(getClass().getResourceAsStream("/quota-redis.lua"))) {
            lua.load(input, "quota-redis", "t", lua).call();
        }
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(call -> {
            var result = get(call.getArgument(0));
            return result.toboolean() ? Mono.just(result.checkjstring()) : Mono.empty();
        });
        doAnswer(call -> {
            RedisScript<?> script = call.getArgument(0);
            List<String> keys = call.getArgument(1);
            List<String> args = call.getArgument(2);
            lua.set("KEYS", luaList(keys));
            lua.set("ARGV", luaList(args));
            long result = lua.load(script.getScriptAsString()).call().checklong();
            if (lostConfirmations > 0) {
                lostConfirmations--;
                return Flux.error(new IllegalStateException("确认丢失"));
            }
            return Flux.just(result);
        }).when(redis).execute(any(), anyList(), anyList());
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 18000})
    void knownZeroAndAboveReservationStayExactAndLostReceiptDoesNotDoubleCharge(long prompt) throws Exception {
        var run = run();
        var lease = quota.reserveConflict(run);
        assertThat(lease).isNotNull();
        assertThat(quota.reserveConflict(run)).isNull();
        assertThat(tokens("reserved")).isEqualTo(100);
        when(principals.resolve("token")).thenReturn(Mono.just(new QuotaPrincipal(9, 42)));
        assertThatThrownBy(() -> quota.acquire("token", 1).block()).isInstanceOf(ChatQuotaAuditService.QuotaExceededException.class);
        var outcome = outcome(ConflictUsageStatus.KNOWN, prompt, 0L);
        lostConfirmations = 100;
        assertThatThrownBy(() -> lease.finish(outcome)).isInstanceOf(RuntimeException.class);
        lostConfirmations = 0;
        assertThat(lease.finish(outcome)).isTrue();
        var command = command(run, ConflictUsageStatus.UNKNOWN, null, null);
        var first = quota.settleConflict(command);
        assertThat(first.status()).isEqualTo(ConflictSettlementStatus.SETTLED);
        assertThat(first.usageStatus()).isEqualTo(ConflictUsageStatus.KNOWN);
        assertThat(first.promptTokens()).isEqualTo(prompt);
        assertThat(quota.settleConflict(command)).isEqualTo(first);
        assertThat(tokens("used")).isEqualTo(prompt);
        assertThat(tokens("reserved")).isZero();
        lua.set("clock", 61);
        assertThat(tokens("used")).isZero();
        assertThat(quota.settleConflict(command)).isEqualTo(first);
    }

    @Test
    void unknownUsageIsSettledConservativelyButRemainsUnknown() throws Exception {
        var run = run();
        assertThat(quota.reserveConflict(run).finish(outcome(ConflictUsageStatus.UNKNOWN, null, null))).isTrue();
        var result = quota.settleConflict(command(run, ConflictUsageStatus.UNKNOWN, null, null));
        assertThat(result.status()).isEqualTo(ConflictSettlementStatus.SETTLED);
        assertThat(result.usageStatus()).isEqualTo(ConflictUsageStatus.UNKNOWN);
        assertThat(result.promptTokens()).isNull();
        assertThat(result.completionTokens()).isNull();
        assertThat(tokens("used")).isEqualTo(100);
    }

    @Test
    void uninvokedReleaseAndMissingExecutionEvidenceDoNotFabricateZero() throws Exception {
        var run = run();
        assertThat(quota.reserveConflict(run).finish(outcome(ConflictUsageStatus.NOT_INVOKED, null, null))).isTrue();
        assertThat(quota.settleConflict(command(run, ConflictUsageStatus.NOT_INVOKED, null, null)).status())
                .isEqualTo(ConflictSettlementStatus.NOT_REQUIRED);
        assertThat(tokens("used")).isZero();
        assertThat(quota.settleConflict(command(run(), ConflictUsageStatus.UNKNOWN, null, null)).status())
                .isEqualTo(ConflictSettlementStatus.REVIEW);
    }

    @Test
    void activeLeaseCannotBeSettledByRecoveryAndExpiredLeaseIsNeverReacquired() throws Exception {
        var run = run();
        assertThat(quota.reserveConflict(run)).isNotNull();
        var command = command(run, ConflictUsageStatus.UNKNOWN, null, null);
        assertThat(quota.settleConflict(command).status()).isEqualTo(ConflictSettlementStatus.PENDING);
        lua.set("clock", 121);
        assertThat(quota.settleConflict(command).status()).isEqualTo(ConflictSettlementStatus.SETTLED);
        assertThat(quota.reserveConflict(run)).isNull();
        assertThat(tokens("used")).isEqualTo(100);
    }

    private ConflictProtocol.Run run() {
        return new ConflictProtocol.Run(UUID.randomUUID(), 1, 42, Instant.now().plusSeconds(60), 100, 20, 4 * 1024 * 1024, null, null);
    }

    private ConflictProtocol.Settle command(ConflictProtocol.Run run, ConflictUsageStatus usage, Long prompt, Long completion) throws Exception {
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(run.executionId().toString().getBytes(StandardCharsets.UTF_8)));
        return new ConflictProtocol.Settle(digest, UUID.randomUUID(), 42, 100, UUID.randomUUID(), usage, prompt, completion,
                ConflictSettlementStatus.PENDING);
    }

    private static ConflictProtocol.Outcome outcome(ConflictUsageStatus usage, Long prompt, Long completion) {
        return new ConflictProtocol.Outcome(ConflictAnalysisStatus.FAILED, "OUTPUT_INVALID", usage, prompt, completion, null);
    }

    private LuaValue get(String key) {
        return lua.get("redis").get("call").call(LuaValue.valueOf("GET"), LuaValue.valueOf(key));
    }

    private long tokens(String counter) {
        var result = get(department + ":tokens:" + counter);
        return result.toboolean() ? result.checklong() : 0;
    }

    private LuaValue luaList(List<String> values) {
        return LuaValue.listOf(values.stream().map(LuaValue::valueOf).toArray(LuaValue[]::new));
    }
}
