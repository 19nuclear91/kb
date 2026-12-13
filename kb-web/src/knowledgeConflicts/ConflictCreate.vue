<script setup lang="ts">
import { computed, onMounted, onScopeDispose, ref, shallowRef } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useSession } from '../SessionProvider';
import { messageOf, positiveId } from '../api';
import SourcePicker from './SourcePicker.vue';
import CommandRecovery from './CommandRecovery.vue';
import { locationState } from '../routing/locationState';
import { commands } from './commands';
import { ConflictError, fixedCandidate, selection, type Selection, type Source } from './api';
defineProps<{ documentId?: string }>();
const auth = useSession(), route = useRoute(), router = useRouter(), operation = commands(auth.session);
const main = shallowRef<Source | null>(null), references = shallowRef<Source[]>([]), error = ref(''), confirmed = ref(false);
const previous = shallowRef<Selection[]>([]);
const candidateGeneration = ref(0);
const prefilling = ref(false);
const candidatePrefill = shallowRef<{ left: Source; right: Source } | null>(null);
const candidateMainSide = ref<'LEFT' | 'RIGHT' | ''>('');
let live = true, prefillAbort: AbortController | null = null;
onScopeDispose(() => { live = false; prefillAbort?.abort(); });
const waitingMain = shallowRef<Selection | null>(null), waitingReferences = shallowRef<Selection[]>([]);
function refreshing(primary: boolean) {
  confirmed.value = false;
  if (primary) { if (main.value) waitingMain.value = selection(main.value); main.value = null; }
  else { waitingReferences.value = [...waitingReferences.value, ...references.value.map(selection)]; references.value = []; }
}
function refreshed(sources: Source[], primary: boolean) {
  const matches = (item: Selection, candidate: Source) => item.documentId === candidate.documentId && item.versionId === candidate.versionId && item.applicabilityRevision === candidate.applicabilityRevision;
  if (primary) {
    const restored = sources.find(source => waitingMain.value && matches(waitingMain.value, source) && !references.value.some(item => item.documentId === source.documentId));
    if (restored) { main.value = restored; waitingMain.value = null; }
  } else {
    const restored = sources.filter(source => source.documentId !== main.value?.documentId && waitingReferences.value.some(item => matches(item, source)));
    references.value = [...references.value, ...restored.filter(source => !references.value.some(item => item.documentId === source.documentId))];
    waitingReferences.value = waitingReferences.value.filter(item => !restored.some(source => matches(item, source)));
  }
}
const busy = computed(() => prefilling.value || operation.state.pending?.state === 'sending' || operation.state.pending?.state === 'unknown');
function choose(source: Source, primary = false) {
  error.value = ''; confirmed.value = false; previous.value = [];
  candidatePrefill.value = null; candidateMainSide.value = '';
  if (primary) {
    if ([...references.value, ...waitingReferences.value].some(row => row.documentId === source.documentId)) { error.value = '主文档不能同时作为参考。'; return; }
    main.value = source; waitingMain.value = null; return;
  }
  if ((main.value ?? waitingMain.value)?.documentId === source.documentId) { error.value = '不能将主文档与自身比较。'; return; }
  if (references.value.some(row => row.documentId === source.documentId)) { error.value = '参考文档已选择，请勿重复添加。'; return; }
  if (references.value.length + waitingReferences.value.filter(item => item.documentId !== source.documentId).length >= 5) { error.value = '每次检查最多五份参考，请先移除一份。'; return; }
  references.value = [...references.value, source];
  waitingReferences.value = waitingReferences.value.filter(item => item.documentId !== source.documentId);
}
async function create() {
  if (!main.value || !references.value.length || waitingMain.value || waitingReferences.value.length || !confirmed.value || busy.value) return;
  error.value = '';
  const selected = [selection(main.value), ...references.value.map(selection)];
  try {
    const result = await operation.send({ kind: 'create', body: { requestId: crypto.randomUUID(), main: selected[0], references: selected.slice(1) } });
    if (live && result && 'checkId' in result) await router.push(`/knowledge-conflicts/${result.checkId}`);
  } catch (failure) {
    if (!live) return;
    error.value = messageOf(failure);
    previous.value = failure instanceof ConflictError && failure.code === 'SOURCE_CHANGED' ? selected : [];
    main.value = null; references.value = []; confirmed.value = false;
    waitingMain.value = null; waitingReferences.value = [];
    candidateGeneration.value++;
  }
}
function fixedCandidateIntent() {
  if (route.path !== '/knowledge-conflicts/new') return null;
  const value = locationState(router).healthScanCandidate;
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null;
  const row = value as Record<string, unknown>;
  if (Object.keys(row).length !== 4 || !['leftDocumentId', 'leftVersionId', 'rightDocumentId', 'rightVersionId']
      .every(key => Object.hasOwn(row, key))) return null;
  try {
    if (![row.leftDocumentId, row.leftVersionId, row.rightDocumentId, row.rightVersionId]
        .every(value => typeof value === 'string')) return null;
    const leftDocumentId = positiveId(row.leftDocumentId), leftVersionId = positiveId(row.leftVersionId);
    const rightDocumentId = positiveId(row.rightDocumentId), rightVersionId = positiveId(row.rightVersionId);
    if (leftDocumentId === rightDocumentId) return null;
    return { leftDocumentId, leftVersionId, rightDocumentId, rightVersionId };
  } catch {
    return null;
  }
}
function matchesFixedSource(source: Source, documentId: string, versionId: string) {
  return source.documentId === documentId && source.versionId === versionId;
}
function loadCandidatePrefill() {
  const intent = fixedCandidateIntent();
  if (!intent) return;
  prefilling.value = true;
  const controller = new AbortController();
  prefillAbort = controller;
  void Promise.all([
    fixedCandidate(auth.session, 'REFERENCE', intent.leftDocumentId, intent.leftVersionId, controller.signal),
    fixedCandidate(auth.session, 'REFERENCE', intent.rightDocumentId, intent.rightVersionId, controller.signal),
  ]).then(([leftSource, rightSource]) => {
    if (!live || controller.signal.aborted) return;
    if (!matchesFixedSource(leftSource, intent.leftDocumentId, intent.leftVersionId)
        || !matchesFixedSource(rightSource, intent.rightDocumentId, intent.rightVersionId)) {
      throw new Error('fixed source changed');
    }
    candidatePrefill.value = { left: leftSource, right: rightSource };
  }).catch(() => {
    if (live && !controller.signal.aborted) {
      error.value = '未能确认这两份固定版本当前均可读；系统未替换为新版。请重新查询并手动选择可用资料。';
    }
  }).finally(() => {
    if (prefillAbort === controller) prefillAbort = null;
    if (live) prefilling.value = false;
  });
}
function applyCandidateRoles() {
  const selected = candidatePrefill.value;
  if (!selected || !candidateMainSide.value || prefilling.value) return;
  const mainSource = candidateMainSide.value === 'LEFT' ? selected.left : selected.right;
  const referenceSource = candidateMainSide.value === 'LEFT' ? selected.right : selected.left;
  prefilling.value = true;
  error.value = '';
  const controller = new AbortController();
  prefillAbort = controller;
  void Promise.all([
    fixedCandidate(auth.session, 'MAIN', mainSource.documentId, mainSource.versionId, controller.signal),
    fixedCandidate(auth.session, 'REFERENCE', referenceSource.documentId, referenceSource.versionId, controller.signal),
  ]).then(([checkedMain, checkedReference]) => {
    if (!live || controller.signal.aborted) return;
    if (!matchesFixedSource(checkedMain, mainSource.documentId, mainSource.versionId)
        || !matchesFixedSource(checkedReference, referenceSource.documentId, referenceSource.versionId)
        || checkedMain.applicabilityRevision !== mainSource.applicabilityRevision
        || checkedReference.applicabilityRevision !== referenceSource.applicabilityRevision) {
      throw new Error('fixed source changed');
    }
    main.value = checkedMain;
    references.value = [checkedReference];
    candidatePrefill.value = null;
    candidateMainSide.value = '';
    confirmed.value = false;
  }).catch(() => {
    if (live && !controller.signal.aborted) {
      candidatePrefill.value = null;
      candidateMainSide.value = '';
      error.value = '角色授权或任一固定版本/适用期修订已变化；未替换版本或日期。请重新查询并手动选择。';
    }
  }).finally(() => {
    if (prefillAbort === controller) prefillAbort = null;
    if (live) prefilling.value = false;
  });
}
onMounted(() => {
  loadCandidatePrefill();
});
</script>
<template>
  <h1>创建个人冲突检查</h1>
  <p>每份参考只与主文档比较。仅核查金额、比例、数量、日期和办理期限；AI 提出的疑点需要本人复核。</p>
  <p>使用双方完整正文、表格和适用期。单份最多250,000码点、4,096块，组合请求最多4 MiB，仍须通过模型预算；超限不会分段或改为摘要。</p>
  <p v-if="documentId">从文档 {{ documentId }} 进入，请重新选择并确认其当前已发布版本；历史或候选版本不能直接发起。</p>
  <p v-if="prefilling" role="status">正在按雷达候选中的固定文档和版本重核当前阅读资格…</p>
  <section v-if="candidatePrefill" aria-label="雷达候选角色选择">
    <p>两份固定版本均已按当前阅读权限核对。请明确选择主文档，另一份将作为参考；随后还会分别重核 MAIN view/edit 和 REFERENCE view。</p>
    <label><input v-model="candidateMainSide" type="radio" value="LEFT" name="candidate-main-side" :disabled="prefilling" />主文档：{{ candidatePrefill.left.title }} · 固定版本 {{ candidatePrefill.left.versionId }} · 适用期 {{ candidatePrefill.left.effectiveFrom ?? '未声明' }} 至 {{ candidatePrefill.left.effectiveUntil ?? '未声明' }}</label>
    <label><input v-model="candidateMainSide" type="radio" value="RIGHT" name="candidate-main-side" :disabled="prefilling" />主文档：{{ candidatePrefill.right.title }} · 固定版本 {{ candidatePrefill.right.versionId }} · 适用期 {{ candidatePrefill.right.effectiveFrom ?? '未声明' }} 至 {{ candidatePrefill.right.effectiveUntil ?? '未声明' }}</label>
    <button :disabled="!candidateMainSide || prefilling" @click="applyCandidateRoles">按所选角色重新核对并填入</button>
  </section>
  <p v-else-if="main && references.length" class="muted">角色已由你明确选择，双方当前权限及适用期修订已重核；提交前仍需再次确认。若之后版本或日期修订变化，服务端拒绝原选择，不自动替换。</p>
  <CommandRecovery />
  <section v-if="previous.length" aria-label="待重新核对的原选择"><p>原选择已失效，请查询并重新确认当前发布版本：</p>
    <ul><li v-for="(item, index) in previous" :key="item.documentId">{{ index === 0 ? '主文档' : '参考' }} {{ item.documentId }} · 原版本 {{ item.versionId }} · 原日期修订 {{ item.applicabilityRevision }}</li></ul>
  </section>
  <fieldset :disabled="busy"><SourcePicker :key="`main:${candidateGeneration}`" role="MAIN" @select="choose($event, true)" @refreshing="refreshing(true)" @refreshed="refreshed($event, true)" />
    <SourcePicker :key="`reference:${candidateGeneration}`" role="REFERENCE" @select="choose($event)" @refreshing="refreshing(false)" @refreshed="refreshed($event, false)" />
    <p v-if="waitingMain || waitingReferences.length">部分原选择尚未重新核验，旧标题已清除。请查询并选择当前可用资料，再确认范围。
      <button @click="waitingMain = null; waitingReferences = []; confirmed = false">放弃未核验的原选择</button></p>
    <section class="panel" aria-label="固定选择确认"><h2>本次固定选择</h2>
      <p>主文档：{{ main ? `${main.title} · v${main.versionNo} · 日期修订 ${main.applicabilityRevision}` : '尚未选择' }}</p>
      <p v-if="main">适用期：{{ main.effectiveFrom ?? '生效日未声明' }} 至 {{ main.effectiveUntil ?? (main.applicabilityKind === 'OPEN_ENDED' ? '长期有效' : '截止未声明') }}</p>
      <ul><li v-for="source in references" :key="source.documentId">{{ source.title }} · {{ source.spaceName }} · v{{ source.versionNo }} · 日期修订 {{ source.applicabilityRevision }}
        <span> · 适用期 {{ source.effectiveFrom ?? '生效日未声明' }} 至 {{ source.effectiveUntil ?? (source.applicabilityKind === 'OPEN_ENDED' ? '长期有效' : '截止未声明') }}</span>
        <button @click="references = references.filter(row => row.documentId !== source.documentId); confirmed = false">移除 {{ source.title }}</button></li></ul>
      <label><input v-model="confirmed" type="checkbox" />我已核对当前版本和参考范围，确认发起检查</label>
      <button :disabled="!main || !references.length || !!waitingMain || !!waitingReferences.length || !confirmed" @click="create">开始检查</button>
    </section>
  </fieldset><p v-if="error" role="alert">{{ error }}</p>
</template>
