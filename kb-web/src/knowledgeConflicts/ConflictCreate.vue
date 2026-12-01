<script setup lang="ts">
import { computed, onScopeDispose, ref, shallowRef } from 'vue';
import { useRouter } from 'vue-router';
import { useSession } from '../SessionProvider';
import { messageOf } from '../api';
import SourcePicker from './SourcePicker.vue';
import CommandRecovery from './CommandRecovery.vue';
import { commands } from './commands';
import { ConflictError, selection, type Selection, type Source } from './api';
defineProps<{ documentId?: string }>();
const auth = useSession(), router = useRouter(), operation = commands(auth.session);
const main = shallowRef<Source | null>(null), references = shallowRef<Source[]>([]), error = ref(''), confirmed = ref(false);
const previous = shallowRef<Selection[]>([]);
const candidateGeneration = ref(0);
let live = true;
onScopeDispose(() => { live = false; });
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
const busy = computed(() => operation.state.pending?.state === 'sending' || operation.state.pending?.state === 'unknown');
function choose(source: Source, primary = false) {
  error.value = ''; confirmed.value = false; previous.value = [];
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
</script>
<template>
  <h1>创建个人冲突检查</h1>
  <p>每份参考只与主文档比较。仅核查金额、比例、数量、日期和办理期限；AI 提出的疑点需要本人复核。</p>
  <p>使用双方完整正文、表格和适用期。单份最多250,000码点、4,096块，组合请求最多4 MiB，仍须通过模型预算；超限不会分段或改为摘要。</p>
  <p v-if="documentId">从文档 {{ documentId }} 进入，请重新选择并确认其当前已发布版本；历史或候选版本不能直接发起。</p>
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
