<script setup lang="ts">
import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue';
import { RouterLink } from 'vue-router';
import { useAdminAccess } from '../admin/access';
import { useSession } from '../SessionProvider';
import { CardError } from './protocol';
import { impactApi } from './impactApi';
import { changeLabels, impactLabels, ImpactProtocolError, type ImpactDocumentPage, type ImpactItem, type ImpactPage } from './impactProtocol';

const props = defineProps<{ documentId?: string; versionId?: string; initialStatus?: string }>();
const access = useAdminAccess();
const auth = useSession(), status = ref(''), spaceId = ref(''), page = shallowRef<ImpactPage<ImpactItem> | ImpactDocumentPage | null>(null);
const cursor = ref<string | null>(null), loading = ref(false), error = ref('');
const documentMode = computed(() => !!props.documentId && !!props.versionId);
let controller: AbortController | null = null, serial = 0;
status.value = props.initialStatus ?? '';
function clear() { serial++; controller?.abort(); controller = null; page.value = null; error.value = ''; loading.value = false; cursor.value = null; }
async function load(next: string | null = null) {
  const previous = next ? page.value : null;
  serial++; controller?.abort(); controller = null;
  if (!next) { page.value = null; cursor.value = null; }
  error.value = '';
  if (auth.state.phase !== 'ready') return;
  const at = serial, epoch = auth.state.epoch, request = new AbortController(); controller = request;
  loading.value = true;
  try {
    const result = documentMode.value
      ? await impactApi.documents(auth.session, props.documentId!, props.versionId!, status.value || null, next, request.signal)
      : await impactApi.mine(auth.session, spaceId.value || null, status.value || null, next, request.signal);
    if (at !== serial || request.signal.aborted || auth.state.epoch !== epoch) return;
    if (next && (result.nextCursor === next || previous?.items.some(old => result.items.some(item => item.taskId === old.taskId)))) throw new ImpactProtocolError();
    page.value = previous ? { ...result, items: [...previous.items, ...result.items] } : result;
    cursor.value = result.nextCursor;
  } catch (failure) {
    if (at === serial && !request.signal.aborted && auth.state.epoch === epoch && !(failure instanceof DOMException && failure.name === 'AbortError')) {
      error.value = failure instanceof CardError ? failure.message : '变更影响暂时无法确认，请稍后重试。';
      if (failure instanceof ImpactProtocolError || failure instanceof CardError && [401, 403, 404].includes(failure.status)) {
        page.value = null; cursor.value = null;
      }
    }
  } finally { if (at === serial) loading.value = false; }
}
watch([() => props.documentId, () => props.versionId, () => auth.state.epoch, () => auth.state.phase], () => {
  clear(); status.value = ''; spaceId.value = '';
}, { flush: 'sync' });
watch([() => props.documentId, () => props.versionId, status, spaceId, () => auth.state.epoch, () => auth.state.phase, () => access.factsKey], () => {
  clear();
  if (auth.state.phase === 'ready') void load();
}, { immediate: true });
onScopeDispose(clear);
function destination(taskId: string) {
  const path = `/answer-cards/impacts/${taskId}`;
  return documentMode.value ? { path, state: { impactOrigin: { taskId, documentId: props.documentId!, versionId: props.versionId!,
    status: status.value, epoch: auth.state.epoch } } } : path;
}
</script>
<template>
  <section class="panel" aria-label="变更影响">
    <h2>{{ documentMode ? '变更影响' : '本人变更复核' }}</h2>
    <p v-if="!documentMode">默认列出本人未完成事项。后台分析可能有延迟，可稍后重新查询。</p>
    <p class="muted">仅显示当前有权查看的标准答案；结果和数量按服务端授权范围核对。依据变化表示需要复核，不代表答案错误。</p>
    <label v-if="!documentMode">空间筛选 <input v-model="spaceId" inputmode="numeric" aria-label="变更复核空间 ID" /></label>
    <label>处理状态 <select v-model="status" aria-label="变更影响状态"><option value="">{{ documentMode ? '全部状态' : '全部未完成' }}</option><option v-for="(label, code) in impactLabels" :key="code" :value="code">{{ label }}</option></select></label>
    <button type="button" :disabled="loading" @click="load()">重新查询</button>
    <p v-if="loading" role="status">{{ page ? '正在读取下一页…' : '正在读取变更影响…' }}</p>
    <p v-if="error" role="alert">{{ error }} <button type="button" @click="load()">重试</button></p>
    <p v-if="documentMode && page && 'coverage' in page && page.coverage === 'PENDING'" role="status">分析尚未齐备；以下仅为当前已确认可见结果。</p>
    <p v-if="page && !page.items.length">{{ documentMode && 'coverage' in page && page.coverage === 'PENDING' ? '结果尚未齐备，可稍后刷新。' : '当前条件下暂无可见影响。' }}</p>
    <article v-for="item in page?.items" :key="item.taskId" class="panel">
      <RouterLink :to="destination(item.taskId)">{{ item.question }}</RouterLink>
      <p v-if="documentMode">所选版本命中：{{ item.matchedChangeTypes.map(type => changeLabels[type]).join('、') }}</p>
      <p v-if="documentMode">所查版本 ID：{{ versionId }}</p>
      <p>{{ impactLabels[item.status] }} · {{ item.changeCount }} 次影响 · {{ item.firstImpactAt }} 至 {{ item.lastImpactAt }}<span v-if="item.initialized"> · 历史初始化</span></p>
      <ul><li v-for="source in item.sources" :key="source.documentId">{{ source.title }}：原依据 v{{ source.originalVersionNo }}（日期修订 {{ source.originalApplicabilityVersion }}），核对目标 v{{ source.targetVersionNo }}（日期修订 {{ source.targetApplicabilityVersion }}） · {{ source.changeCount }} 次来源变化</li></ul>
    </article>
    <p v-if="documentMode && page && 'statusCounts' in page">可见待办数：<span v-for="(value, key) in page.statusCounts" :key="key">{{ impactLabels[key] }} {{ value }}　</span></p>
    <button v-if="cursor" type="button" :disabled="loading" @click="load(cursor)">下一页</button>
  </section>
</template>
