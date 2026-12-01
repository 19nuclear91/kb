<script setup lang="ts">
import { computed, onMounted, onScopeDispose, ref, shallowRef } from 'vue';
import { RouterLink } from 'vue-router';
import { useSession } from '../SessionProvider';
import { messageOf } from '../api';
import VersionPreview from '../office/VersionPreview.vue';
import { getDetail, type Detail, type Source } from './api';
import { commands } from './commands';
import CommandRecovery from './CommandRecovery.vue';
import ReviewForm from './ReviewForm.vue';
const props = defineProps<{ checkId: string }>();
const auth = useSession(), operation = commands(auth.session), data = shallowRef<Detail | null>(null), loading = ref(false), error = ref(''), preview = ref<string | null>(null), deletion = ref(false);
let active: AbortController | null = null, generation = 0, timer: ReturnType<typeof setTimeout> | undefined;
let expiryTimer: ReturnType<typeof setTimeout> | undefined;
function expireAt(at: string) {
  clearTimeout(expiryTimer); const delay = Date.parse(at) - Date.now(), max = 2_147_483_647;
  expiryTimer = setTimeout(() => {
    if (delay > max) { expireAt(at); return; }
    generation++; active?.abort(); clearTimeout(timer); data.value = null; preview.value = null; deletion.value = false;
    operation.conceal(); error.value = '个人检查内容已到期，请重新读取当前记录。';
  }, Math.max(0, Math.min(delay, max)));
}
const drafts = new Set<string>();
function poll() { if (drafts.size || busy.value) timer = setTimeout(poll, 3000); else void load(); }
const labels: Record<string, string> = { PENDING: '待执行', RUNNING: '执行中', COMPLETED: '正常完成', UNAVAILABLE: '无法检查', FAILED: '检查失败', CANCELLED: '已取消', INCOMPLETE: '检查未全部完成' };
const reasons: Record<string, string> = { SNAPSHOT_MISSING: '缺少可用快照', SNAPSHOT_TRUNCATED: '解析不完整', SNAPSHOT_EMPTY: '来源为空', SNAPSHOT_INVALID: '快照结构无效', INPUT_TOO_LARGE: '完整输入超过容量或模型预算', BUDGET_UNAVAILABLE: '模型预算不可用', MODEL_UNAVAILABLE: '模型不可用', OUTPUT_INVALID: '输出或证据校验失败', OUTPUT_TRUNCATED: '模型输出不完整', SOURCE_CHANGED_DURING_EXECUTION: '来源或执行资格已变化', TIMEOUT: '执行超时', CANCELLED: '本人已取消', DEPENDENCY_UNAVAILABLE: '依赖暂不可用' };
const decisions: Record<string, string> = { CONFLICT: '确认存在冲突', REASONABLE_DIFFERENCE: '合理差异', NEEDS_REVIEW: '待核实' };
const settlements: Record<string, string> = { SETTLED: '已确认', NOT_REQUIRED: '无需结算', RESERVED: '已预留', PENDING: '待确认', REVIEW: '待核查' };
const busy = computed(() => operation.state.pending?.state === 'sending' || operation.state.pending?.state === 'unknown');
const canDelete = computed(() => !!data.value?.summary.finishedAt && data.value.pairs.every(pair => ['SETTLED', 'NOT_REQUIRED'].includes(pair.usage.settlementStatus)));
async function load() {
  clearTimeout(timer); clearTimeout(expiryTimer); const id = ++generation; active?.abort(); active = new AbortController(); const signal = active.signal;
  data.value = null; preview.value = null; loading.value = true; error.value = ''; deletion.value = false;
  try { const value = await getDetail(auth.session, props.checkId, signal); if (id !== generation) return; data.value = value;
    const intent = operation.state.pending?.intent;
    if (intent?.kind === 'review' && intent.checkId === props.checkId && !value.pairs.some(pair => pair.canReview && pair.findings.some(finding => finding.findingId === intent.findingId))) operation.conceal();
    if (value.pairs.some(pair => pair.state === 'PENDING' || pair.state === 'RUNNING')) timer = setTimeout(poll, 3000);
    if (value.summary.contentExpiresAt) expireAt(value.summary.contentExpiresAt);
  } catch (failure) { if (id === generation && !signal.aborted) { error.value = messageOf(failure); operation.conceal(); } }
  finally { if (id === generation) loading.value = false; }
}
async function action(kind: 'cancel' | 'delete') {
  if (busy.value) return; clearTimeout(timer); error.value = '';
  try { const result = await operation.send({ kind, checkId: props.checkId, body: { requestId: crypto.randomUUID() } });
    if (result && kind === 'delete') cleared();
    else if (result) await load();
  } catch (failure) { error.value = messageOf(failure); data.value = null; preview.value = null; }
}
function cleared() {
  generation++; active?.abort(); clearTimeout(timer); clearTimeout(expiryTimer);
  data.value = null; preview.value = null; error.value = '个人检查内容已清理。'; deletion.value = false; loading.value = false;
}
function recovered() {
  const pending = operation.state.pending;
  if (pending?.kind === 'delete' && pending.target === props.checkId && pending.result && 'state' in pending.result && pending.result.state === 'CONTENT_ERASED') cleared();
  else void load();
}
function open(source: Source) { preview.value = `/api/documents/${source.documentId}/versions/${source.versionId}/preview`; }
onMounted(load); onScopeDispose(() => { generation++; active?.abort(); clearTimeout(timer); clearTimeout(expiryTimer); });
</script>
<template>
  <h1>个人检查 {{ checkId }}</h1><RouterLink to="/knowledge-conflicts">返回我的检查</RouterLink> · <RouterLink to="/knowledge-conflicts/new">主动发起新检查</RouterLink>
  <p>疑点与本人意见不代表资料已修正。引用定位可核对，不代表语义判断一定正确。</p>
  <button :disabled="loading || busy" @click="load">重新读取当前资格与结果</button>
  <button :disabled="busy || !!data?.summary.finishedAt" @click="action('cancel')">取消本人检查</button>
  <CommandRecovery @confirmed="recovered" />
  <p v-if="loading" role="status">正在核对当前可见范围…</p><p v-if="error" role="alert">{{ error }}</p>
  <section v-if="!data && !loading && error !== '个人检查内容已清理。'" class="panel">
    <p>资料当前不可显示时，仍可申请删除本人的已终结、已结算检查。服务端会核验本人归属和全部执行、结算状态。</p>
    <button :disabled="busy" @click="deletion = true">申请删除本人内容</button>
  </section>
  <section v-if="deletion" aria-label="删除确认"><p>将清除双方证据、疑点及全部本人复核历史，无法恢复。必要的无正文用量事实继续保留。</p>
    <button :disabled="busy" @click="action('delete')">确认删除个人内容</button><button @click="deletion = false">保留内容</button></section>
  <template v-if="data">
    <section class="panel"><h2>{{ data.summary.main.title }} · v{{ data.summary.main.versionNo }}</h2>
      <p>主文档原适用期：{{ data.summary.main.effectiveFrom ?? '生效日未声明' }} 至 {{ data.summary.main.effectiveUntil ?? (data.summary.main.applicabilityKind === 'OPEN_ENDED' ? '长期有效' : '截止未声明') }}</p>
      <p>当前可见范围：{{ data.summary.visiblePairs.total }} 对，已完成 {{ data.summary.visiblePairs.completed }} 对。{{ labels[data.summary.state] }}</p>
      <p>内容到期：{{ data.summary.contentExpiresAt ?? '整体执行尚未终结，终结后保留180天' }}</p>
      <p>统计仅涵盖当前可见比较对，存在未知用量时已知值只是已知部分，不能视为完整总用量。</p>
      <button :disabled="!canDelete || busy" @click="deletion = true">提前删除个人内容</button>
      <p v-if="!canDelete">执行结束且额度结算确认后才能提前删除。</p>
    </section>
    <section v-for="pair in data.pairs" :key="pair.pairId" class="panel" :aria-label="`与${pair.reference.title}比较`">
      <h2>{{ pair.reference.title }} · {{ pair.reference.spaceName }} · v{{ pair.reference.versionNo }}</h2>
      <p>{{ labels[pair.state] }}<span v-if="pair.failureCode">：{{ reasons[pair.failureCode] ?? '本对未能完成' }}</span></p>
      <p v-if="pair.failureCode === 'INPUT_TOO_LARGE'">单份来源上限250,000码点、4,096结构块，内部请求最多4 MiB；模型请求还受部署字节上限（默认1 MiB）及完整输入预算限制。此对未检查，未裁剪或分段。</p>
      <p v-if="pair.freshness === 'NEEDS_RECHECK'">来源需要重查。以下为原版本和原适用期的只读历史，原意见不适用于新版。</p>
      <p v-if="pair.freshness === 'UNVERIFIABLE'">原证据已无法核验，相关疑点和复核正文已停止显示。</p>
      <p>参考适用期：{{ pair.reference.effectiveFrom ?? '生效日未声明' }} 至 {{ pair.reference.effectiveUntil ?? (pair.reference.applicabilityKind === 'OPEN_ENDED' ? '长期有效' : '截止未声明') }}</p>
      <p>实际用量：<span v-if="pair.usage.usageStatus === 'KNOWN'">{{ String(pair.usage.totalTokens) }} token（输入 {{ String(pair.usage.promptTokens) }} / 输出 {{ String(pair.usage.completionTokens) }}）</span>
        <span v-else-if="pair.usage.usageStatus === 'UNKNOWN'">未知，不能按零计算</span><span v-else>未调用</span>；额度结算：{{ settlements[pair.usage.settlementStatus] }}</p>
      <p v-if="pair.state === 'COMPLETED' && pair.freshness !== 'UNVERIFIABLE' && !pair.findings.length">本次未发现疑点；不代表两份资料不存在其他矛盾。</p>
      <article v-for="finding in pair.findings" :key="finding.findingId" class="panel">
        <h3>{{ finding.subject }} · {{ finding.type }}</h3><p>{{ finding.reason }}</p>
        <div class="conflict-evidence-grid"><section><h4>主文档 · v{{ data.summary.main.versionNo }}</h4><p>{{ finding.mainStatement }}</p><p>{{ finding.mainComparator }} {{ finding.mainRawValue }} {{ finding.mainUnit }}</p>
          <button @click="open(data.summary.main)">预览主文档固定版本</button></section>
          <section><h4>参考文档 · v{{ pair.reference.versionNo }}</h4><p>{{ finding.referenceStatement }}</p><p>{{ finding.referenceComparator }} {{ finding.referenceRawValue }} {{ finding.referenceUnit }}</p>
            <button @click="open(pair.reference)">预览参考固定版本</button></section></div>
        <p>预览会重新核验资格；下载须另有下载权限。</p>
        <ul><li v-for="(citation, index) in finding.evidence" :key="index">{{ citation.side === 'MAIN' ? '主文档' : '参考文档' }} · 块 {{ citation.blockIndex }} · {{ citation.page == null ? '原件页码未知' : `第${citation.page}页` }} {{ citation.heading }}
          <span v-if="citation.field === 'TABLE_CELL'"> · 表格行 {{ citation.row }} / 列 {{ citation.column }}（从0开始）</span><blockquote>{{ citation.quote }}</blockquote></li></ul>
        <h4>适用条件</h4><ul><li v-for="(condition, index) in finding.conditions" :key="index">{{ condition }}</li></ul>
        <h4>待核实项</h4><ul><li v-for="(followup, index) in finding.needsReview" :key="index">{{ followup }}</li></ul>
        <h4>本人复核历史（基于上述原来源）</h4><ol><li v-for="review in finding.reviews" :key="review.revision">修订 {{ review.revision }} · {{ decisions[review.decision] }} · {{ review.createdAt }}<p>{{ review.reason }}</p></li></ol>
        <ReviewForm v-if="pair.canReview" :key="`${finding.findingId}:${finding.reviews.at(-1)?.revision ?? '0'}`" :check-id="checkId" :finding="finding" @saved="load" @denied="load" @editing="$event ? drafts.add(finding.findingId) : drafts.delete(finding.findingId)" />
        <p v-else>当前只读，不能新增或修改复核意见。</p>
      </article>
    </section>
  </template>
  <VersionPreview :path="preview" @close="preview = null" @denied="load" />
</template>
<style scoped>
.conflict-evidence-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(240px, 1fr)); gap: 1rem; }
blockquote { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
