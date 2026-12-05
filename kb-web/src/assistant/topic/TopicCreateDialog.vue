<script setup lang="ts">
import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue';
import { ElButton, ElForm, ElFormItem, ElInput, ElRadio, ElRadioGroup } from 'element-plus';
import { useSession } from '../../SessionProvider';
import { ApiError, isAbort } from '../../api';
import KbDialog from '../../ui/KbDialog.vue';
import KbAlert from '../../ui/KbAlert.vue';
import { candidates, create, options, type Candidate, type CreateTopic, type ScopeType, type TopicOptions } from './api';

const emit = defineEmits<{ close: []; created: [id: string] }>();
const auth = useSession(), epoch = auth.state.epoch;
const type = ref<ScopeType>('SPACES'), title = ref(''), keyword = ref(''), submittedKeyword = ref('');
const config = shallowRef<TopicOptions | null>(null), selected = shallowRef<Candidate[]>([]), items = shallowRef<Candidate[]>([]);
const cursor = ref<string | null>(null), loading = ref(false), saving = ref(false), error = ref(''), unknown = ref(false);
const intent = shallowRef<CreateTopic | null>(null), abandoning = ref(false);
const maximum = computed(() => type.value === 'SPACES' ? config.value?.maxSpaces ?? 0 : config.value?.maxDocuments ?? 0);
let generation = 0, closed = false, candidateController: AbortController | null = null;
const lifetime = new AbortController();
const active = () => !closed && !lifetime.signal.aborted && auth.state.phase === 'ready' && auth.state.epoch === epoch;
function clear() {
  closed = true; generation++; lifetime.abort(); candidateController?.abort();
  selected.value = []; items.value = []; title.value = ''; keyword.value = ''; submittedKeyword.value = '';
  cursor.value = null; intent.value = null; config.value = null;
}
function close() {
  if (saving.value) return;
  if (unknown.value && !abandoning.value) { abandoning.value = true; return; }
  clear(); emit('close');
}
const hidden = () => { if (document.visibilityState === 'hidden') { clear(); emit('close'); } };
document.addEventListener('visibilitychange', hidden);
watch(() => `${auth.state.phase}:${auth.state.epoch}`, () => { if (!active()) { clear(); emit('close'); } });
onScopeDispose(() => { clear(); document.removeEventListener('visibilitychange', hidden); });

async function loadOptions() {
  error.value = ''; loading.value = true;
  try {
    const result = await options(auth.session, lifetime.signal);
    if (!active()) return;
    config.value = result;
    if (result.enabled) await load(false);
  } catch (failure) {
    if (active() && !isAbort(failure)) error.value = '专题配置暂不可用，请重试。';
  } finally { if (active()) loading.value = false; }
}
async function load(more: boolean) {
  if (!active() || !config.value?.enabled || intent.value) return;
  const text = more ? submittedKeyword.value : keyword.value.trim();
  if ([...text].length > 100) { error.value = '关键词最多100个字符。'; return; }
  const mode = type.value, turn = ++generation;
  candidateController?.abort(); candidateController = new AbortController();
  loading.value = true; error.value = '';
  if (!more) { items.value = []; cursor.value = null; }
  try {
    const page = await candidates(auth.session, mode, text, more ? cursor.value : null, AbortSignal.any([lifetime.signal, candidateController.signal]));
    if (!active() || turn !== generation) return;
    items.value = [...new Map([...(more ? items.value : []), ...page.items].map(item => [item.id, item])).values()];
    cursor.value = page.nextCursor; submittedKeyword.value = text;
  } catch (failure) {
    if (active() && turn === generation && !isAbort(failure)) { items.value = []; cursor.value = null; error.value = '候选读取失败，请重新查询。'; }
  } finally { if (active() && turn === generation) loading.value = false; }
}
watch(type, () => { selected.value = []; items.value = []; cursor.value = null; keyword.value = ''; void load(false); });
function choose(item: Candidate) {
  if (!intent.value && selected.value.length < maximum.value && !selected.value.some(value => value.id === item.id)) selected.value = [...selected.value, item];
}
async function submit() {
  if (!active() || saving.value || !config.value?.enabled) return;
  if (!intent.value) {
    const normalized = title.value.trim() || '专题研究';
    if ([...normalized].length > 200 || !selected.value.length || selected.value.length > maximum.value) { error.value = '请填写有效标题并在数量上限内选择范围。'; return; }
    const base = { title: normalized, requestId: crypto.randomUUID() }, ids = selected.value.map(item => item.id);
    intent.value = type.value === 'SPACES' ? { ...base, scopeType: 'SPACES', spaceIds: ids } : { ...base, scopeType: 'DOCUMENTS', documentIds: ids };
  }
  saving.value = true; error.value = ''; abandoning.value = false;
  candidateController?.abort(); generation++;
  try {
    const result = await create(auth.session, intent.value, lifetime.signal);
    if (!active()) return;
    clear(); emit('created', result.conversationId);
  } catch (failure) {
    if (active() && !isAbort(failure)) {
      unknown.value = true;
      error.value = failure instanceof ApiError && failure.status === 404 ? '创建未成功或原专题已删除，请核对原选择。'
        : failure instanceof ApiError && failure.status === 409 ? '此请求与原创建意图不一致，请核对。' : '创建结果尚未确认，请使用原意图匹配重试。';
    }
  } finally { if (active()) saving.value = false; }
}
void loadOptions();
</script>

<template>
  <KbDialog :open="true" title="新建专题" :width="720" @close="close">
    <p>一个专题对应一条私有会话。范围创建后不可修改，更换范围需新建专题。</p>
    <KbAlert v-if="error" type="warning" :title="error" />
    <ElButton v-if="!config && !loading" @click="loadOptions">重试专题配置</ElButton>
    <p v-if="config && !config.enabled">专题创建暂未开放，已有专题仍可查看和删除。</p>
    <ElForm v-if="config?.enabled" label-position="top" @submit.prevent="submit">
      <ElFormItem label="专题标题"><ElInput v-model="title" aria-label="专题标题" placeholder="专题研究" :disabled="!!intent" /></ElFormItem>
      <ElRadioGroup v-model="type" aria-label="专题范围类型" :disabled="!!intent"><ElRadio value="SPACES">选择空间</ElRadio><ElRadio value="DOCUMENTS">选择文档（可跨空间）</ElRadio></ElRadioGroup>
      <p>最多选择{{ maximum }}{{ type === 'SPACES' ? '个空间' : '份文档' }}，选择不会授予额外阅读权限。</p>
      <div class="toolbar"><ElInput v-model="keyword" aria-label="专题候选关键词" placeholder="按名称查询" :disabled="!!intent" /><ElButton :disabled="loading || !!intent" @click="load(false)">查询候选</ElButton></div>
      <p v-if="loading" role="status">正在读取候选…</p>
      <ul aria-label="可选范围"><li v-for="item in items" :key="item.id">{{ item.label }}<span v-if="item.spaceName" class="muted"> · {{ item.spaceName }}</span>
        <ElButton :disabled="!!intent || selected.length >= maximum || selected.some(value => value.id === item.id)" @click="choose(item)">选择{{ item.label }}</ElButton></li></ul>
      <ElButton v-if="cursor" :disabled="loading || !!intent" @click="load(true)">更多候选</ElButton>
      <h3>已选范围（{{ selected.length }}/{{ maximum }}）</h3>
      <ol aria-label="已选范围"><li v-for="item in selected" :key="item.id">{{ item.label }}<ElButton :disabled="!!intent" @click="selected = selected.filter(value => value.id !== item.id)">移除{{ item.label }}</ElButton></li></ol>
      <ElButton type="primary" native-type="submit" :loading="saving" :disabled="loading || !selected.length">{{ intent ? '匹配重试原创建' : '创建专题' }}</ElButton>
    </ElForm>
    <p v-if="abandoning">放弃核对不会撤销服务端可能已创建的专题；可稍后从会话列表查找。确认放弃后才可开始新的创建意图。</p>
    <template #footer><ElButton :disabled="saving" @click="close">{{ abandoning ? '确认放弃核对并关闭' : unknown ? '放弃本次核对' : '关闭' }}</ElButton></template>
  </KbDialog>
</template>
