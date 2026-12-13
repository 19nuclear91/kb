<script setup lang="ts">
import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue';
import { ElButton, ElCheckbox, ElOption, ElSelect } from 'element-plus';
import { useSession } from '../SessionProvider';
import { useExternalStore } from '../useExternalStore';
import { useAdminAccess, perm } from '../admin/access';
import KbAlert from '../ui/KbAlert.vue';
import KbSpin from '../ui/KbSpin.vue';
import { gapTopicCandidates, gapTopicHistory } from './api';
import { useGapList, useGapResource } from './hooks';
import { GapTopicCommands } from './topicCommands';
import { gapTerminal, type GapState, type GapTopicHistoryItem, type GapTopicReference } from './types';

const props = defineProps<{ gapId: string; state: GapState; version: bigint; assigneeId: string | null;
  canAssign: boolean; reception?: boolean }>();
const emit = defineEmits<{ inaccessible: [status: number] }>();
const auth = useSession(), access = useAdminAccess();
const currentTopic = shallowRef<GapTopicReference | null>(null), topicRevision = ref<bigint | null>(null);
const selectedTopicId = ref(''), acknowledged = ref(false), successMessage = ref('');
const canEdit = computed(() => !gapTerminal(props.state)
  && (props.reception
    ? props.canAssign && access.has(perm.gapAssign)
    : props.assigneeId === auth.state.me?.user.userId && access.has(perm.gapHandle)));

const historyLoader = computed(() => (cursor: string | null, signal: AbortSignal) =>
  gapTopicHistory(auth.session, props.gapId, { cursor }, signal).then(page => {
    if (!signal.aborted) {
      currentTopic.value = page.currentTopic;
      topicRevision.value = page.topicRevision;
    }
    return { items: page.items, hasMore: page.hasMore, nextCursor: page.nextCursor };
  }));
const history = useGapList(historyLoader, () => `${props.gapId}:${auth.state.epoch}:${access.permissionFactsKey}`);
const topicLoader = computed(() => canEdit.value ? (signal: AbortSignal) => gapTopicCandidates(auth.session, signal) : null);
const topics = useGapResource(topicLoader, () => `${props.gapId}:${auth.state.epoch}:${access.permissionFactsKey}`);
const commands = new GapTopicCommands(auth.session, props.gapId), commandState = useExternalStore(() => commands);
const busy = computed(() => commandState.value.phase === 'submitting');
const unknown = computed(() => commandState.value.phase === 'uncertain');
const topicId = computed(() => selectedTopicId.value || null);
const currentTopicId = computed(() => currentTopic.value?.topicId ?? null);
const hasChange = computed(() => topicId.value !== currentTopicId.value);
const commandInput = computed(() => topicRevision.value === null ? null : ({
  gapId: props.gapId, topicId: topicId.value, expectedTopicRevision: topicRevision.value,
}));
const canRetry = computed(() => unknown.value && commandInput.value !== null && commands.matches(commandInput.value));
const valid = computed(() => canEdit.value && topicRevision.value !== null && topics.data !== undefined
  && hasChange.value && acknowledged.value && !busy.value && !unknown.value);

watch(() => history.status, status => {
  if (status === 401 || status === 403 || status === 404) emit('inaccessible', status);
}, { flush: 'sync' });
watch(() => topics.status, status => {
  if (status === 401 || status === 403 || status === 404) emit('inaccessible', status);
}, { flush: 'sync' });
watch(topicRevision, (revision, previous) => {
  if (revision !== null && revision !== previous && !unknown.value && !busy.value) {
    selectedTopicId.value = currentTopic.value?.topicId ?? '';
    acknowledged.value = false;
  }
}, { flush: 'sync' });
watch(() => `${props.gapId}:${props.state}:${props.version}:${props.assigneeId}:${canEdit.value}:${auth.state.epoch}:${access.permissionFactsKey}`,
  () => {
    commands.setScope(props.gapId);
    commands.clear();
    selectedTopicId.value = currentTopic.value?.topicId ?? '';
    acknowledged.value = false;
    successMessage.value = '';
  }, { flush: 'sync' });
onScopeDispose(() => commands.dispose());

function reloadHistory() {
  currentTopic.value = null;
  topicRevision.value = null;
  history.reload();
}

function topicLabel(topic: GapTopicReference | null): string {
  if (!topic) return '未分类';
  return `${topic.name}${topic.enabled ? '' : '（已停用）'}`;
}

function historyLabel(item: GapTopicHistoryItem): string {
  return `${topicLabel(item.fromTopic)} → ${topicLabel(item.toTopic)}`;
}

function discardUnknownAndReload() {
  if (!unknown.value) return;
  commands.clear();
  acknowledged.value = false;
  successMessage.value = '';
  reloadHistory();
  if (canEdit.value) topics.reload();
}

async function submit(retry = false) {
  const input = commandInput.value;
  if (!input || busy.value || !canEdit.value || (retry ? !canRetry.value : !valid.value)) return;
  successMessage.value = '';
  const outcome = retry ? await commands.retry() : await commands.submit(input);
  if (outcome.status === 'confirmed') {
    acknowledged.value = false;
    successMessage.value = outcome.value.replayed
      ? '分类请求已按原回执确认，正在重读当前分类事实。'
      : '分类结果已确认，正在重读当前分类事实。';
    reloadHistory();
    return;
  }
  if (outcome.status !== 'rejected') return;
  if (outcome.error.status === 401) void auth.session.refresh();
  if (outcome.error.status === 403 || outcome.error.status === 404 || outcome.error.status === 409) {
    emit('inaccessible', outcome.error.status);
  }
}

</script>

<template>
  <section class="panel" aria-label="问题主主题分类与历史">
    <div class="toolbar"><h2>主主题分类</h2><ElButton @click="reloadHistory">重读分类事实</ElButton></div>
    <div v-if="history.loading && topicRevision === null" role="status"><KbSpin /> 正在读取当前主题与分类历史…</div>
    <KbAlert v-else-if="history.error" type="warning" title="当前主题分类历史暂不可用；请重读，不能按空分类继续提交。" />
    <template v-else-if="topicRevision !== null">
      <p>当前主主题：{{ topicLabel(currentTopic) }} · 独立主题修订 {{ topicRevision.toString() }}</p>
      <p class="muted">分类历史只记录主题身份、操作者和服务端时间，不修改问题描述或处理状态。</p>

      <section v-if="canEdit" aria-label="修改主主题">
        <div v-if="topics.loading" role="status"><KbSpin /> 正在读取启用主题…</div>
        <KbAlert v-else-if="topics.error" type="warning" :title="topics.error" />
        <template v-else-if="topics.data">
          <label>选择主主题
            <ElSelect v-model="selectedTopicId" aria-label="选择主主题" :disabled="busy || unknown" @change="acknowledged = false">
              <ElOption :value="''" :label="currentTopic ? '清除分类，设为未分类' : '保持未分类'" />
              <ElOption v-if="currentTopic && !currentTopic.enabled" :value="currentTopic.topicId"
                :label="`${currentTopic.name}（已停用，仅保留当前事实）`" disabled />
              <ElOption v-for="topic in topics.data" :key="topic.topicId" :value="topic.topicId" :label="topic.name" />
            </ElSelect>
          </label>
          <ElCheckbox v-model="acknowledged" :disabled="busy || unknown || !hasChange">
            我已核对问题 {{ gapId }}、主题修订 {{ topicRevision.toString() }} 和分类变化
          </ElCheckbox>
          <div class="toolbar">
            <ElButton type="primary" :disabled="!valid" @click="submit()">明确提交分类</ElButton>
            <ElButton v-if="canRetry" :disabled="busy" @click="submit(true)">按原分类请求重试</ElButton>
            <ElButton v-if="unknown" :disabled="busy" @click="discardUnknownAndReload">放弃本地核对并重读</ElButton>
          </div>
        </template>
        <KbAlert v-if="commandState.message" type="warning" :title="commandState.message" />
        <KbAlert v-if="successMessage" type="success" :title="successMessage" />
      </section>

      <section aria-label="主题分类历史">
        <h3>分类历史</h3>
        <p v-if="!history.loading && history.loaded && !history.items.length">尚无主主题分类变化。</p>
        <ol v-if="history.items.length">
          <li v-for="item in history.items" :key="item.revision.toString()">
            <p>修订 {{ item.revision.toString() }}：{{ historyLabel(item) }}</p>
            <p class="muted">{{ item.actor.label ?? '未提供标签' }} · 用户 {{ item.actor.userId }} · {{ item.occurredAt }}</p>
          </li>
        </ol>
        <ElButton v-if="history.hasMore" :disabled="history.loading" @click="history.more">读取更多分类历史</ElButton>
        <p v-else-if="history.loaded && history.items.length" class="muted">已到分类历史末页。</p>
      </section>
    </template>
  </section>
</template>
