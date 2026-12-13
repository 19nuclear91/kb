<script setup lang="ts">
import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue';
import { RouterLink } from 'vue-router';
import { ApiError } from '../api';
import { useSession } from '../SessionProvider';
import { useReviewScope } from '../reviews/lifecycle';
import { gapTopicCatalog, gapTopicCreate, gapTopicRename, gapTopicSetEnabled } from '../knowledgeGaps/api';
import type { GapTopic, GapTopicCatalogReceipt } from '../knowledgeGaps/types';
import PageHeader from '../ui/PageHeader.vue';
import KbAlert from '../ui/KbAlert.vue';
import { perm, useAdminAccess } from './access';

type TopicCommand =
  | { kind: 'create'; name: string; requestId: string }
  | { kind: 'rename'; topicId: string; name: string; expectedVersion: bigint; requestId: string }
  | { kind: 'enabled'; topicId: string; enabled: boolean; expectedVersion: bigint; requestId: string };

const auth = useSession(), scope = useReviewScope(), access = useAdminAccess();
const topics = shallowRef<readonly GapTopic[]>([]), loading = ref(false), submitting = ref(false);
const error = ref(''), notice = ref(''), nameDraft = ref(''), editing = shallowRef<{ topicId: string; name: string } | null>(null);
const pending = shallowRef<TopicCommand | null>(null);
const allowed = computed(() => scope.active && auth.state.phase === 'ready' && access.status === 'ready'
  && access.has(perm.gapTopicManage));
let generation = 0, readController: AbortController | null = null, writeController: AbortController | null = null, live = true;

onScopeDispose(() => {
  live = false;
  generation++;
  readController?.abort();
  writeController?.abort();
});

watch(() => `${scope.key}:${auth.state.epoch}:${access.status}:${access.permissionFactsKey}:${allowed.value}`,
  () => {
    generation++;
    readController?.abort();
    writeController?.abort();
    topics.value = [];
    nameDraft.value = '';
    editing.value = null;
    pending.value = null;
    error.value = '';
    notice.value = '';
    loading.value = false;
    submitting.value = false;
    if (allowed.value) void reload();
  }, { immediate: true, flush: 'sync' });

async function reload() {
  if (!allowed.value || loading.value || submitting.value) return;
  const at = ++generation, controller = new AbortController(), session = auth.session;
  readController?.abort();
  readController = controller;
  loading.value = true;
  error.value = '';
  try {
    const rows = await gapTopicCatalog(session, controller.signal);
    if (!current(at, controller)) return;
    topics.value = rows;
  } catch (failure) {
    if (!current(at, controller)) return;
    if (failure instanceof ApiError && (failure.status === 401 || failure.status === 403)) {
      topics.value = [];
      void access.check(true);
      error.value = '主题目录读取资格已失效，请重新核对管理权限。';
    } else {
      error.value = '主题目录暂不可用，请主动重试。';
    }
  } finally {
    if (live && at === generation) loading.value = false;
  }
}

function current(at: number, controller: AbortController) {
  return live && at === generation && !controller.signal.aborted && allowed.value;
}

function beginCreate() {
  if (!allowed.value || submitting.value || pending.value) return;
  const name = nameDraft.value;
  pending.value = { kind: 'create', name, requestId: crypto.randomUUID() };
  void execute(pending.value);
}

function beginRename(topic: GapTopic) {
  if (!allowed.value || submitting.value || pending.value) return;
  const currentEdit = editing.value;
  if (!currentEdit || currentEdit.topicId !== topic.topicId) return;
  pending.value = { kind: 'rename', topicId: topic.topicId, name: currentEdit.name,
    expectedVersion: topic.version, requestId: crypto.randomUUID() };
  void execute(pending.value);
}

function beginEnabled(topic: GapTopic) {
  if (!allowed.value || submitting.value || pending.value) return;
  pending.value = { kind: 'enabled', topicId: topic.topicId, enabled: !topic.enabled,
    expectedVersion: topic.version, requestId: crypto.randomUUID() };
  void execute(pending.value);
}

async function retry() {
  if (!allowed.value || submitting.value || !pending.value) return;
  await execute(pending.value);
}

async function execute(command: TopicCommand) {
  const at = ++generation, controller = new AbortController(), session = auth.session;
  writeController?.abort();
  writeController = controller;
  submitting.value = true;
  error.value = '';
  notice.value = '';
  try {
    let receipt: GapTopicCatalogReceipt;
    if (command.kind === 'create') {
      receipt = await gapTopicCreate(session, command.name, command.requestId, controller.signal);
    } else if (command.kind === 'rename') {
      receipt = await gapTopicRename(session, command.topicId, command.name, command.expectedVersion,
        command.requestId, controller.signal);
    } else {
      receipt = await gapTopicSetEnabled(session, command.topicId, command.enabled, command.expectedVersion,
        command.requestId, controller.signal);
    }
    if (!current(at, controller)) return;
    pending.value = null;
    editing.value = null;
    nameDraft.value = '';
    notice.value = `主题 ${receipt.topicId} 已确认，目录版本 ${receipt.resultVersion}${receipt.replayed ? '（匹配重放）' : ''}。`;
    submitting.value = false;
    await reload();
  } catch (failure) {
    if (!current(at, controller)) return;
    submitting.value = false;
    if (failure instanceof ApiError && failure.status === 0) {
      error.value = '写入结果待核对。可按原请求标识显式重试，或放弃本地核对并重读目录。';
      return;
    }
    pending.value = null;
    if (failure instanceof ApiError && (failure.status === 401 || failure.status === 403)) {
      topics.value = [];
      void access.check(true);
      error.value = '主题目录管理资格已失效，请重新核对管理权限。';
    } else if (failure instanceof ApiError && failure.status === 409) {
      error.value = '目录事实或主题版本已变化，正在重读；请核对后重新提交。';
      await reload();
    } else {
      error.value = '主题目录写入未确认，请重读目录后再操作。';
      await reload();
    }
  } finally {
    if (live && at === generation) submitting.value = false;
  }
}

async function abandonUnknown() {
  if (!pending.value || submitting.value) return;
  pending.value = null;
  editing.value = null;
  error.value = '';
  await reload();
}
</script>

<template>
  <PageHeader title="知识问题主题目录" description="跨空间统一维护稳定主题；停用保留既有分类历史，不提供物理删除。">
    <template #extra><RouterLink to="/admin/knowledge-gaps">返回知识问题受理</RouterLink></template>
  </PageHeader>
  <KbAlert v-if="!allowed" type="info" title="当前没有已确认的主题目录管理资格。" />
  <template v-else>
    <section class="panel" aria-label="全局主题目录维护">
      <p>主题名称全局唯一。停用不会删除历史问题的主题绑定，后续问题分类将不再提供该主题。</p>
      <form @submit.prevent="beginCreate">
        <label>新主题名称 <input v-model="nameDraft" maxlength="128" :disabled="submitting || !!pending" /></label>
        <button type="submit" :disabled="!nameDraft.trim() || loading || submitting || !!pending">创建主题</button>
      </form>
      <p v-if="notice" role="status">{{ notice }}</p>
      <KbAlert v-if="error" type="warning" :title="error">
        <template #action>
          <button v-if="pending" :disabled="submitting" @click="retry">按原请求重试</button>
          <button v-if="pending" :disabled="submitting" @click="abandonUnknown">放弃核对并重读</button>
          <button v-else :disabled="loading" @click="reload">重试读取</button>
        </template>
      </KbAlert>
      <p v-if="loading" role="status">正在读取全局主题目录…</p>
      <button :disabled="loading || submitting || !!pending" @click="reload">重新读取目录</button>
      <p v-if="!loading && !error && !topics.length">当前尚无主题，可按实际业务需要创建。</p>
      <ul>
        <li v-for="topic in topics" :key="topic.topicId">
          <template v-if="editing?.topicId === topic.topicId">
            <form @submit.prevent="beginRename(topic)">
              <label>主题 {{ topic.topicId }} 名称
                <input v-model="editing.name" maxlength="128" :disabled="submitting || !!pending" />
              </label>
              <button type="submit" :disabled="!editing.name.trim() || loading || submitting || !!pending">保存改名</button>
              <button type="button" :disabled="submitting || !!pending" @click="editing = null">取消改名</button>
            </form>
          </template>
          <template v-else>
            <strong>{{ topic.name }}</strong> · {{ topic.enabled ? '启用' : '停用' }} · 稳定 ID {{ topic.topicId }} · 版本 {{ topic.version.toString() }}
            <button :disabled="loading || submitting || !!pending" @click="editing = { topicId: topic.topicId, name: topic.name }">改名</button>
            <button :disabled="loading || submitting || !!pending" @click="beginEnabled(topic)">{{ topic.enabled ? '停用' : '重新启用' }}</button>
          </template>
        </li>
      </ul>
    </section>
  </template>
</template>
