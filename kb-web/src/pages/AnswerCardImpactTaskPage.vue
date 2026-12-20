<script setup lang="ts">
import { onScopeDispose, ref, shallowRef, watch } from 'vue';
import { RouterLink, useRoute, useRouter } from 'vue-router';
import { locationState } from '../routing/locationState';
import { isAbort } from '../api';
import { useSession } from '../SessionProvider';
import { perm, useAdminAccess } from '../admin/access';
import ImpactList from '../answerCards/ImpactList.vue';
import { CardError } from '../answerCards/protocol';
import { impactApi } from '../answerCards/impactApi';
import { lazyPage } from '../routing/lazyPage';
import ApplicabilityHistory from '../validity/ApplicabilityHistory.vue';
import { declarationLabel } from '../validity/labels';
import { availabilityLabel } from '../answerCards/labels';
import { changeLabels, impactLabels, impactId, impactStatus, ImpactProtocolError } from '../answerCards/impactProtocol';
import type { ImpactTask, ImpactChange, ImpactHistory } from '../answerCards/impactProtocol';

const route = useRoute(), router = useRouter(), auth = useSession(), access = useAdminAccess();
const task = shallowRef<ImpactTask | null>(null), changes = shallowRef<ImpactChange[]>([]), history = shallowRef<ImpactHistory[]>([]);
const loading = ref(false), error = ref(''), changesCursor = ref<string | null>(null), historyCursor = ref<string | null>(null);
const applicabilityHistory = ref(new Set<string>());
const preview = ref<string | null>(null);
const VersionPreview = lazyPage(() => import('../office/VersionPreview.vue'));
const origin = shallowRef<{ documentId: string; versionId: string; initialStatus: string } | null>(null);
const changesLoading = ref(false), historyLoading = ref(false), changesError = ref(''), historyError = ref('');
let controller = new AbortController();
function clear() {
  controller.abort(); controller = new AbortController();
  task.value = null; changes.value = []; history.value = []; changesCursor.value = null; historyCursor.value = null;
  applicabilityHistory.value = new Set(); preview.value = null; origin.value = null;
  error.value = ''; changesError.value = ''; historyError.value = '';
  loading.value = false; changesLoading.value = false; historyLoading.value = false;
}
function denied(status = 403) {
  clear(); error.value = '此待办不存在或当前不可访问。';
  if (status !== 404) return;
  // 仅在从文档反查进入且身份未变时，按原版本和筛选重新取首页；导航状态不携带列表或数量。
  const from = locationState(router).impactOrigin as Record<string, unknown> | undefined;
  if (!from || from.taskId !== route.params.taskId || from.epoch !== auth.state.epoch || typeof from.status !== 'string') return;
  try {
    origin.value = { documentId: impactId(from.documentId), versionId: impactId(from.versionId), initialStatus: impactStatus(from.status || null) ?? '' };
  } catch { origin.value = null; }
}
function show(documentId: string, version: string) { preview.value = `/api/documents/${documentId}/versions/${version}/preview`; }
function toggleApplicabilityHistory(documentId: string, versionId: string) {
  const key = `${documentId}/${versionId}`, next = new Set(applicabilityHistory.value);
  if (next.has(key)) next.delete(key); else next.add(key);
  applicabilityHistory.value = next;
}
async function reload() {
  clear();
  const taskId = String(route.params.taskId ?? ''), { signal } = controller;
  if (auth.state.phase !== 'ready' || !taskId || !(access.has(perm.answerCardWrite) || access.has(perm.answerCardReview))) return;
  loading.value = true;
  try {
    const value = await impactApi.task(auth.session, taskId, signal);
    if (signal.aborted) return;
    task.value = value;
    void loadPage('changes'); void loadPage('history');
  } catch (failure) {
    if (!signal.aborted && !isAbort(failure)) {
      if (failure instanceof CardError && [401, 403, 404].includes(failure.status)) denied(failure.status);
      else { error.value = failure instanceof CardError ? failure.message : '待办详情暂时无法确认。'; task.value = null; }
    }
  } finally { if (!signal.aborted) loading.value = false; }
}
function append<T>(current: T[], items: T[], key: (item: T) => string) {
  const result = [...current, ...items];
  if (new Set(result.map(key)).size !== result.length) throw new ImpactProtocolError();
  return result;
}
async function loadPage(kind: 'changes' | 'history') {
  const current = task.value, { signal } = controller, isChanges = kind === 'changes';
  const busy = isChanges ? changesLoading : historyLoading, failureText = isChanges ? changesError : historyError;
  const cursor = isChanges ? changesCursor : historyCursor;
  if (!current || busy.value) return;
  busy.value = true; failureText.value = '';
  try {
    const page = await impactApi[kind](auth.session, current.taskId, cursor.value, signal);
    if (signal.aborted) return;
    if (page.taskId !== current.taskId || cursor.value && page.nextCursor === cursor.value) throw new ImpactProtocolError();
    if (isChanges) {
      const items = page.items as ImpactChange[];
      if (items.some(item => !current.sources.some(source => source.documentId === item.documentId &&
        source.originalVersionId === (item.baseVersionId ?? item.targetVersionId)))) throw new ImpactProtocolError();
      changes.value = append(changes.value, items, item => item.changeId);
    } else history.value = append(history.value, page.items as ImpactHistory[], item => item.historyId);
    cursor.value = page.nextCursor;
  } catch (failure) {
    if (signal.aborted || isAbort(failure)) return;
    if (failure instanceof CardError && [401, 403, 404].includes(failure.status)) denied(failure.status);
    else failureText.value = failure instanceof CardError ? failure.message : '暂时无法确认，请重试。';
  } finally { if (!signal.aborted) busy.value = false; }
}
watch([() => route.params.taskId, () => auth.state.epoch, () => auth.state.phase, () => access.factsKey,
  () => access.has(perm.answerCardWrite), () => access.has(perm.answerCardReview)], reload, { immediate: true, flush: 'sync' });
onScopeDispose(clear);
</script>
<template>
  <section class="panel"><h1>标准答案变更复核待办</h1><RouterLink v-if="access.has(perm.answerCardWrite)" to="/answer-cards/impacts">返回本人变更复核清单</RouterLink>
    <button type="button" :disabled="loading" @click="reload">重新读取固定待办</button>
    <p v-if="loading" role="status">正在重新核对待办权限…</p><p v-if="error" role="alert">{{ error }}</p>
    <ImpactList v-if="origin" v-bind="origin" />
    <template v-if="task"><h2>待办 {{ task.taskId }} · {{ impactLabels[task.status] }}</h2><p>{{ task.question }}</p>
      <p>原发布修订 {{ task.originalRevisionId }} · 建单时间 {{ task.createdAt }}<span v-if="task.initialized"> · 历史初始化</span></p>
      <p v-if="task.blocker">处理受阻：{{ task.blocker }}</p>
      <p>{{ task.status === 'COMPLETED' ? '结案责任人' : '当前责任人' }}：<template v-if="task.responsible">{{ task.responsible.displayName }}（{{ task.responsible.userId }}）</template><template v-else>未指定</template></p>
      <p v-if="task.reviewSourceChanged" role="alert">待审依据已变化，当前轮次不能批准。请在原工作区按权限驳回或撤回，重新核对后再送审。</p>
      <p v-if="task.completedAvailability">已由修订 {{ task.completedRevisionId }}、审核轮次 {{ task.completedRoundNo }} 于 {{ task.completedAt }} 结案；后续变更属于新待办。批准修订当前状态：{{ availabilityLabel[task.completedAvailability] }}。周期复审需单独确认。</p>
      <p><RouterLink :to="{ path: `/answer-cards/${task.cardId}/workspace`, state: { impactCardId: task.cardId, impactTaskId: task.taskId, impactEpoch: auth.state.epoch } }">打开原卡片工作区（按当前资格重读）</RouterLink><span v-if="access.canManageSpace(task.spaceId)"> · <RouterLink :to="`/answer-cards/management/${task.spaceId}`">空间责任人管理</RouterLink></span></p>
      <h2>固定来源与核对目标</h2><article v-for="source in task.sources" :key="source.documentId" class="panel">
        <p>{{ source.title }} · 原依据 v{{ source.originalVersionNo }} · 原适用期修订 {{ source.originalApplicabilityVersion }}</p>
        <p>原日期声明：{{ declarationLabel(source.originalDates) }}</p>
        <p>{{ task.completedAt ? '结案核对目标' : '当前核对目标' }}：v{{ source.targetVersionNo }} · 日期修订 {{ source.targetApplicabilityVersion }} · 影响 {{ source.changeCount }} 次</p>
        <p>目标日期声明：{{ declarationLabel(source.targetDates) }}</p>
        <button type="button" @click="show(source.documentId, source.originalVersionId)">查看原依据 v{{ source.originalVersionNo }}</button>
        <template v-if="source.targetVersionId !== source.originalVersionId">
          <button type="button" @click="show(source.documentId, source.targetVersionId)">查看核对目标 v{{ source.targetVersionNo }}</button>
          <RouterLink :to="`/documents/${source.documentId}/compare/${source.originalVersionId}/${source.targetVersionId}`">固定版本对比 v{{ source.originalVersionNo }} → v{{ source.targetVersionNo }}</RouterLink>
        </template>
        <p v-else-if="source.originalApplicabilityVersion !== source.targetApplicabilityVersion">同一文件版本的日期更正，即使声明改回原值，也需按修订号复核。</p>
        <button v-if="source.changeTypes.includes('APPLICABILITY') || source.targetVersionId === source.originalVersionId && source.originalApplicabilityVersion !== source.targetApplicabilityVersion" type="button" @click="toggleApplicabilityHistory(source.documentId, source.originalVersionId)">{{ applicabilityHistory.has(`${source.documentId}/${source.originalVersionId}`) ? '关闭适用期修改历史' : '查看适用期修改历史' }}</button>
        <ApplicabilityHistory v-if="applicabilityHistory.has(`${source.documentId}/${source.originalVersionId}`)" :key="`applicability:${source.documentId}/${source.originalVersionId}`" :document-id="source.documentId" :version-id="source.originalVersionId" @denied="denied()" />
        <RouterLink :to="`/documents/${source.documentId}`">按权限查看原文档与版本</RouterLink>
      </article>
      <h2>来源变化</h2><article v-for="change in changes" :key="change.changeId"><p>{{ task.sources.find(s => s.documentId === change.documentId)?.title }} · {{ changeLabels[change.changeType] }} · 目标版本 ID {{ change.targetVersionId }} · 实际发生 {{ change.eventAt }} · 登记 {{ change.recordedAt }}</p>
        <p v-if="change.changeType === 'APPLICABILITY'">适用期修订 {{ change.baseApplicabilityVersion }} → {{ change.targetApplicabilityVersion }}</p>
        <RouterLink v-if="change.baseVersionId && change.targetVersionId && change.baseVersionId !== change.targetVersionId" :to="`/documents/${change.documentId}/compare/${change.baseVersionId}/${change.targetVersionId}`">对比本次变更</RouterLink>
        <p v-if="change.changeType === 'INITIALIZATION'">历史差异按实际建单时间记录；不代表初始化前存在逐次待办。</p></article>
      <p v-if="changesLoading" role="status">正在读取来源变化…</p><p v-else-if="changesError" role="alert">{{ changesError }}</p><p v-else-if="!changes.length">暂无可见来源变化。</p>
      <button v-if="changesCursor || changesError" :disabled="changesLoading" type="button" @click="loadPage('changes')">{{ changesError ? '重试来源变化' : '下一页来源变化' }}</button>
      <h2>处理历史</h2><article v-for="entry in history" :key="entry.historyId"><p>{{ entry.type }} · 实际发生 {{ entry.occurredAt }} · 登记 {{ entry.recordedAt }}</p><p>{{ entry.summary }}</p><p v-if="entry.revisionId">修订 {{ entry.revisionId }}<span v-if="entry.roundNo"> · 审核轮次 {{ entry.roundNo }}</span></p></article>
      <p v-if="historyLoading" role="status">正在读取处理历史…</p><p v-else-if="historyError" role="alert">{{ historyError }}</p><p v-else-if="!history.length">暂无可见处理历史。</p>
      <button v-if="historyCursor || historyError" :disabled="historyLoading" type="button" @click="loadPage('history')">{{ historyError ? '重试处理历史' : '下一页处理历史' }}</button>
    </template>
    <VersionPreview v-if="preview" :path="preview" @close="preview = null" @denied="denied()" />
  </section>
</template>
