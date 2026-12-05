<script setup lang="ts">
import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue';
import { ElButton, ElInput } from 'element-plus';
import { useSession } from '../SessionProvider';
import { useResource } from '../useResource';
import { ApiError, isAbort, messageOf, positiveId } from '../api';
import { bindTurn, mergeTurns, reconcileTurn, visibleTurn, type TurnBinding } from '../logic';
import { openTurn } from '../stream';
import Feedback from '../ui/Feedback.vue';
import SafeText from '../ui/SafeText.vue';
import References from '../ui/References.vue';
import TurnCard from '../ui/TurnCard.vue';
import KbAlert from '../ui/KbAlert.vue';
import KbDialog from '../ui/KbDialog.vue';
import CitationDrawer from '../CitationDrawer.vue';
import type { Citation, Conversation, Turn, TurnPage } from '../types';
import { lazyPage } from '../routing/lazyPage';
import { savedFeedbackQuestion, useGapFeedback } from '../knowledgeGaps/feedback';
import { sourcePair } from '../validity/api';
import { useValidityBatch } from '../validity/useValidityBatch';
import { conversation } from './api';
import type { TopicScope } from './topic/api';

const GapFeedbackDialog = lazyPage(() => import('../knowledgeGaps/GapFeedbackDialog.vue'));
const TopicScopePanel = lazyPage(() => import('./topic/TopicScope.vue'));

const props = defineProps<{ conversationId: string }>();
const emit = defineEmits<{ deleted: []; createTopic: [] }>();
const auth = useSession();
const quarantined = ref(false);
const gapFeedback = useGapFeedback(() => props.conversationId);
const query = useResource(async signal => {
  if (quarantined.value) return undefined;
  const id = positiveId(props.conversationId);
  const [raw, history] = await Promise.all([auth.session.json<Conversation>(`/api/conversations/${id}`, { signal }, false),
     auth.session.json<TurnPage>(`/api/conversations/${id}/turns?limit=20`, { signal }, false)]);
  const meta = conversation(raw);
  if (meta.id !== id) throw new ApiError(503);
  return { meta, history };
}, () => `${props.conversationId}:${quarantined.value}`);
const turns = shallowRef<Turn[]>([]), cursor = ref<bigint | null>(null), question = ref('');
const running = ref(false), error = ref(''), hint = ref('');
const temporary = shallowRef<{ question: string; text: string; citations: Citation[] } | null>(null);
const citation = shallowRef<Citation | null>(null), confirmDelete = ref(false);
const deleting = ref(false), paging = ref(false), liveMeta = shallowRef<Conversation | null>(null);
const topicScope = shallowRef<TopicScope | null>(null), scopeLoading = ref(false), scopeError = ref('');
let scopeController: AbortController | null = null, scopeGeneration = 0;
function clearScope() {
  scopeGeneration++; scopeController?.abort(); topicScope.value = null; scopeLoading.value = false; scopeError.value = '';
}
async function loadScope(value: Conversation) {
  clearScope();
  if (value.kind !== 'TOPIC' || quarantined.value) return;
  scopeController = new AbortController(); scopeLoading.value = true;
  const current = scopeGeneration, controller = scopeController, epoch = auth.state.epoch;
  try {
    const api = await import('./topic/api');
    if (controller.signal.aborted) return;
    const result = await api.scope(auth.session, value.id, controller.signal);
    if (current === scopeGeneration && !controller.signal.aborted && epoch === auth.state.epoch && !quarantined.value) topicScope.value = result;
  } catch (failure) {
    if (current === scopeGeneration && !controller.signal.aborted && !isAbort(failure)) scopeError.value = '专题范围读取失败，暂不能开始新轮次。';
  } finally { if (current === scopeGeneration) scopeLoading.value = false; }
}
const validity = useValidityBatch(() => quarantined.value || query.loading || query.error ? []
  : [...turns.value.flatMap(turn => visibleTurn(turn).citations ?? []), ...(temporary.value?.citations ?? [])]
    .flatMap(citation => { const pair = sourcePair(citation); return pair ? [pair] : []; }), () => props.conversationId);
const binding = shallowRef<TurnBinding>();
let lock = false, deleteLock = false, generation = 0;
let stream: AbortController | null = null, reconciliation: AbortController | null = null;
let pageController: AbortController | null = null;
let deleteController: AbortController | null = null;
const context = new AbortController();
function cancelPaging() {
  pageController?.abort(); pageController = null; paging.value = false;
}
watch(() => `${query.key}:${query.revision}`, cancelPaging, { flush: 'sync' });
function dispose() {
  clearScope();
  cancelPaging();
  deleteController?.abort(); deleteController = null;
  deleteLock = false; deleting.value = false; confirmDelete.value = false;
  generation++;
  stream?.abort();
  reconciliation?.abort();
}
function quarantine() {
  gapFeedback.close();
  dispose();
  quarantined.value = true; temporary.value = null; turns.value = []; citation.value = null; question.value = '';
  liveMeta.value = null;
  binding.value = undefined; lock = false; running.value = false;
}
const hidden = () => {
  if (document.visibilityState === 'hidden') {
    quarantine();
    error.value = ''; hint.value = '';
  }
};
document.addEventListener('visibilitychange', hidden);
onScopeDispose(() => {
  context.abort();
  dispose();
  document.removeEventListener('visibilitychange', hidden);
});
watch(() => query.data, data => {
  turns.value = mergeTurns([], data?.history.items ?? []);
  cursor.value = data?.history.nextCursor ?? null;
  liveMeta.value = data?.meta ?? null;
  citation.value = null;
  clearScope();
  if (data) void loadScope(data.meta);
}, { immediate: true });
const meta = computed(() => liveMeta.value ?? query.data?.meta);
async function send(fresh: boolean) {
  if (lock || !query.data || !meta.value || quarantined.value || (meta.value.kind === 'TOPIC' && !topicScope.value)) {
    return;
  }
  const currentMeta = meta.value, session = auth.session;
  if (currentMeta.activeTurnId && binding.value?.question !== question.value) {
    hint.value = '当前有处理中轮次，请稍后刷新核对。';
    return;
  }
  let request: TurnBinding;
  try {
    request = !fresh && binding.value?.question === question.value ? binding.value : bindTurn(question.value, currentMeta.lastTurnSeq);
  } catch (failure) {
    error.value = messageOf(failure);
    return;
  }
  binding.value = request; lock = true; running.value = true; error.value = ''; hint.value = ''; citation.value = null;
  const controller = new AbortController(); stream = controller;
  const currentGeneration = ++generation, epoch = session.getSnapshot().epoch;
  const active = () => !context.signal.aborted && generation === currentGeneration && session.getSnapshot().epoch === epoch && session.getSnapshot().phase === 'ready';
  let turnId: string | null = null;
  temporary.value = { question: request.question, text: '', citations: [] };
  try {
    const result = await openTurn(session, props.conversationId, request, controller.signal, id => {
      turnId = id;
      if (active()) {
        liveMeta.value = { ...(liveMeta.value ?? currentMeta), activeTurnId: id };
      }
    }, event => {
      if (!active()) {
        return;
      }
      if (event.type === 'delta' && temporary.value) {
        temporary.value = { ...temporary.value, text: temporary.value.text + event.text };
      }
      if (event.type === 'citation' && temporary.value) {
        temporary.value = { ...temporary.value, citations: [...temporary.value.citations, event.citation] };
      }
      if (event.type === 'error') {
        error.value = event.code === 'SEARCH_UNAVAILABLE' ? '检索暂不可用，请稍后重试。'
          : event.code === 'TOPIC_CONTEXT_CHANGED' ? '专题上下文已变化，请重新提问。'
          : event.code === 'INPUT_BUDGET_EXCEEDED' ? '输入超出模型预算，请缩短问题。' : '生成或保存暂未完成，请查看历史状态。';
      }
    }, currentMeta.kind === 'TOPIC');
    if (active() && result === 'eof') {
      hint.value = '连接已结束，正在核对已保存内容。';
    }
  } catch (failure) {
    if (active() && !isAbort(failure)) {
      error.value = failure instanceof ApiError && failure.status === 503 ? '生成服务暂不可用，请稍后重试。' : messageOf(failure);
      if (failure instanceof ApiError && failure.status === 409) {
        binding.value = undefined;
        query.reload();
      }
    }
  } finally {
    if (active() && turnId) {
      const controller = new AbortController(); reconciliation = controller;
      try {
        const finished = await reconcileTurn(() => session.json<Turn>(`/api/conversations/${props.conversationId}/turns/${turnId}`, { signal: controller.signal }, false), controller.signal, turn => {
          if (active()) {
            temporary.value = null;
            turns.value = mergeTurns(turns.value, [turn]);
            const previous = liveMeta.value ?? currentMeta;
            liveMeta.value = { ...previous, activeTurnId: turn.status === 'RUNNING' ? turn.id : null, lastTurnSeq: turn.turnSeq > previous.lastTurnSeq ? turn.turnSeq : previous.lastTurnSeq };
          }
        });
        if (active()) {
          if (finished) {
            const updated = await session.json<Conversation>(`/api/conversations/${props.conversationId}`, { signal: controller.signal }, false);
            if (active()) {
              const verified = conversation(updated);
              if (verified.id !== currentMeta.id || verified.kind !== currentMeta.kind) { clearScope(); throw new ApiError(503); }
              liveMeta.value = verified; binding.value = undefined; question.value = ''; hint.value = '';
            }
          } else {
            hint.value = '持久状态仍在处理中，请稍后刷新核对。';
          }
        }
      } catch (failure) {
        if (active() && !isAbort(failure)) {
          temporary.value = null; turns.value = []; error.value ||= messageOf(failure); hint.value = '请稍后刷新核对保存结果。';
        }
      }
    } else if (active()) {
      temporary.value = null;
      hint.value = '尚未确认受理结果；相同输入可使用匹配重试。';
    }
    if (active()) {
      running.value = false; lock = false;
    }
  }
}
function refresh() {
  gapFeedback.close();
  quarantined.value = false;
  query.reload();
}
async function more() {
  if (pageController || quarantined.value || query.loading || query.error || cursor.value === null) {
    return;
  }
  const controller = new AbortController(); pageController = controller;
  paging.value = true; error.value = '';
  const gen = generation, revision = query.revision, epoch = auth.state.epoch;
  const active = () => pageController === controller && !controller.signal.aborted && !context.signal.aborted
    && gen === generation && revision === query.revision && epoch === auth.state.epoch && auth.state.phase === 'ready' && !quarantined.value;
  try {
    const page = await auth.session.json<TurnPage>(`/api/conversations/${props.conversationId}/turns?limit=20&cursor=${String(cursor.value)}`, { signal: controller.signal }, false);
    if (active()) {
      turns.value = mergeTurns(turns.value, page.items);
      cursor.value = page.nextCursor;
    }
  } catch (failure) {
    if (active() && !isAbort(failure)) {
      error.value = messageOf(failure);
    }
  } finally {
    if (pageController === controller) {
      pageController = null; paging.value = false;
    }
  }
}
function stop() {
  stream?.abort();
  hint.value = '已停止接收，正在核对保存结果。';
}
function cancelDelete() {
  if (!deleting.value) {
    confirmDelete.value = false;
  }
}
async function remove() {
  if (deleteLock) {
    return;
  }
  quarantine();
  deleteLock = true; deleting.value = true; error.value = '';
  const controller = new AbortController(); deleteController = controller;
  const epoch = auth.state.epoch;
  const active = () => deleteController === controller && !controller.signal.aborted && !context.signal.aborted
    && epoch === auth.state.epoch && auth.state.phase === 'ready';
  try {
    await auth.session.json(`/api/conversations/${positiveId(props.conversationId)}`, { method: 'DELETE', signal: controller.signal }, false);
    if (active()) {
      emit('deleted');
    }
  } catch (failure) {
    if (active() && !isAbort(failure)) {
      if (failure instanceof ApiError && failure.status === 404) {
        emit('deleted');
      } else {
        error.value = '删除结果未确认，请刷新核对；不会自动重复删除。';
      }
    }
  } finally {
    if (deleteController === controller) {
      deleteController = null; deleteLock = false; deleting.value = false; confirmDelete.value = false;
    }
  }
}
</script>

<template>
  <div class="toolbar"><h2 style="flex: 1; margin: 0">{{ !quarantined ? query.data?.meta.title ?? '会话' : '会话' }}</h2>
    <ElButton :disabled="running || deleting" @click="refresh">刷新历史</ElButton><ElButton type="danger" plain :disabled="deleting || (!query.data && !quarantined)" @click="confirmDelete = true">删除会话</ElButton></div>
  <Feedback :loading="query.loading" :error="query.error" :retry="query.reload" />
  <template v-if="!query.loading && !query.error && !quarantined">
    <template v-if="meta?.kind === 'TOPIC'">
      <p v-if="scopeLoading" role="status">正在核对专题范围…</p>
      <KbAlert v-if="scopeError" type="warning" :title="scopeError" />
      <ElButton v-if="scopeError" @click="loadScope(meta)">重新读取专题范围</ElButton>
      <TopicScopePanel v-if="topicScope" :scope="topicScope" @create="emit('createTopic')" />
    </template>
    <section v-for="turn in turns" :key="turn.id" aria-label="已保存问答轮次">
      <TurnCard :value="turn" :validity="validity.badges.value" @open="citation = $event" />
      <ElButton v-if="savedFeedbackQuestion(turn) !== null" @click="gapFeedback.open(savedFeedbackQuestion(turn)!)">反馈此提问</ElButton>
    </section>
    <ElButton v-if="cursor != null" :loading="paging" @click="more">更多轮次</ElButton>
    <article v-if="temporary" class="turn"><div class="question"><SafeText :text="temporary.question" /></div><p class="muted">生成中 · 内容尚待保存确认</p>
      <SafeText :text="temporary.text" /><References :citations="temporary.citations" :validity="validity.badges.value" @open="citation = $event" /></article>
    <div class="composer"><ElInput v-model="question" type="textarea" aria-label="问题" :disabled="running || (meta?.kind === 'TOPIC' && !topicScope)" :autosize="{ minRows: 3, maxRows: 10 }" placeholder="向知识库提问…" />
      <div class="toolbar" style="margin-top: 12px"><ElButton type="primary" :disabled="running || !question.trim() || (meta?.kind === 'TOPIC' && !topicScope) || (!!meta?.activeTurnId && binding?.question !== question)" @click="send(false)">{{ binding ? '匹配重试' : '发送问题' }}</ElButton>
        <ElButton v-if="binding" :disabled="running || !!meta?.activeTurnId || (meta?.kind === 'TOPIC' && !topicScope)" @click="send(true)">主动重新发送</ElButton>
        <ElButton v-if="running" @click="stop">停止</ElButton><span class="muted">最多 8000 个字符 · 请核对参考材料</span></div>
    </div>
  </template>
  <KbAlert v-if="quarantined" type="info" title="已关闭当前连接并清除本页内容。可刷新核对保存状态。" />
  <KbAlert v-if="error" type="warning" :title="error" /><p v-if="hint" role="status" class="muted">{{ hint }}</p>
  <KbDialog :title="`删除会话「${query.data?.meta.title ?? conversationId}」？`" :open="confirmDelete" @close="cancelDelete">
    <p>将删除本人会话正文与历史。目标：{{ query.data?.meta.title ?? conversationId }}。</p>
    <template #footer><ElButton @click="cancelDelete">取消</ElButton><ElButton type="danger" :loading="deleting" @click="remove">删除会话</ElButton></template>
  </KbDialog>
  <CitationDrawer :citation="query.data && !quarantined ? citation : null" @close="citation = null" />
  <GapFeedbackDialog v-if="gapFeedback.description !== null" source="CONVERSATION" :initial-description="gapFeedback.description" @close="gapFeedback.close" />
</template>
