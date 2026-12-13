<script setup lang="ts">
import { computed, onMounted, onScopeDispose, ref, watch } from 'vue';
import { ElButton, ElCheckbox, ElInput, ElOption, ElSelect } from 'element-plus';
import { useSession } from '../SessionProvider';
import { useExternalStore } from '../useExternalStore';
import KbAlert from '../ui/KbAlert.vue';
import { GapCommands, gapIntent, gapIntentKey, type GapSubmission } from './commands';
import { gapScopeDocuments, gapScopeSpaces } from './api';
import { gapTextLength } from './input';
import { gapCategories, gapCategoryLabels, gapShareNotice, type GapCategory, type GapReceipt, type GapScopeDocument,
  type GapScopeSpace, type GapSource } from './types';

const props = withDefaults(defineProps<{ source?: GapSource; initialDescription?: string }>(), { source: 'MANUAL', initialDescription: '' });
const emit = defineEmits<{ submitted: [receipt: GapReceipt]; cancel: [] }>();
const auth = useSession(), commands = new GapCommands(auth.session, 'create');
const state = useExternalStore(() => commands);
const sessionState = useExternalStore(() => auth.session);
const description = ref(props.initialDescription), category = ref<GapCategory>('OTHER'), acknowledged = ref(false), submittedKey = ref('');
const spaceQuery = ref(''), spacePageQuery = ref(''), spaces = ref<GapScopeSpace[]>([]), spaceId = ref<string | null>(null);
const spaceCursor = ref<string | null>(null), spacesHaveMore = ref(false), spacesLoading = ref(false), spacesFailed = ref(false);
const documentQuery = ref(''), documentPageQuery = ref(''), documents = ref<GapScopeDocument[]>([]), documentId = ref<string | null>(null);
const documentCursor = ref<string | null>(null), documentsHaveMore = ref(false), documentsLoading = ref(false), documentsFailed = ref(false);
const scopeNotice = ref('');
let spaceGeneration = 0, documentGeneration = 0;
let spaceController: AbortController | null = null, documentController: AbortController | null = null;
const count = computed(() => { try { return gapTextLength(description.value); } catch { return -1; } });
const valid = computed(() => count.value >= 1 && count.value <= 4000 && acknowledged.value);
const selectedSpaceName = computed(() => spaces.value.find(item => item.spaceId === spaceId.value)?.name ?? '');
const selectedDocumentTitle = computed(() => documents.value.find(item => item.documentId === documentId.value)?.title ?? '');
const build = (): GapSubmission => ({ action: 'create', category: category.value, description: description.value, source: props.source,
  shareAcknowledged: acknowledged.value, ...(spaceId.value ? { spaceId: spaceId.value } : {}),
  ...(documentId.value ? { documentId: documentId.value } : {}) });
const key = computed(() => { try { return gapIntentKey(gapIntent(build())); } catch { return ''; } });
const same = computed(() => !!key.value && key.value === submittedKey.value);
function changed() { acknowledged.value = false; }
function cancelSpaceRequest() {
  spaceGeneration++;
  spaceController?.abort();
  spaceController = null;
  spacesLoading.value = false;
}
function cancelDocumentRequest() {
  documentGeneration++;
  documentController?.abort();
  documentController = null;
  documentsLoading.value = false;
}
function clearDocumentSelection() {
  if (documentId.value !== null) {
    documentId.value = null;
    changed();
  }
}
function clearScopeSelection() {
  const hadScope = spaceId.value !== null || documentId.value !== null;
  spaceId.value = null;
  documentId.value = null;
  cancelDocumentRequest();
  documents.value = [];
  documentCursor.value = null;
  documentsHaveMore.value = false;
  documentsFailed.value = false;
  documentQuery.value = '';
  if (hadScope) changed();
}
async function loadSpaces(reset = true) {
  if (spacesLoading.value || sessionState.value.phase !== 'ready') return;
  if (reset) {
    cancelSpaceRequest();
    spaces.value = [];
    spaceCursor.value = null;
    spacesHaveMore.value = false;
    spacePageQuery.value = spaceQuery.value;
    clearScopeSelection();
  } else if (!spacesHaveMore.value) {
    return;
  }

  const generation = spaceGeneration;
  const controller = new AbortController();
  spaceController = controller;
  spacesLoading.value = true;
  spacesFailed.value = false;
  try {
    const page = await gapScopeSpaces(auth.session, {
      nameQuery: spacePageQuery.value,
      limit: 20,
      cursor: reset ? null : spaceCursor.value,
    }, controller.signal);
    if (generation !== spaceGeneration) return;

    const merged = reset ? [] : [...spaces.value];
    const seen = new Set(merged.map(item => item.spaceId));
    for (const item of page.items) {
      if (!seen.has(item.spaceId)) {
        merged.push(item);
        seen.add(item.spaceId);
      }
    }
    spaces.value = merged;
    spaceCursor.value = page.nextCursor;
    spacesHaveMore.value = page.hasMore;
  } catch {
    if (controller.signal.aborted || generation !== spaceGeneration) return;
    spaces.value = [];
    spaceCursor.value = null;
    spacesHaveMore.value = false;
    spacesFailed.value = true;
    clearScopeSelection();
  } finally {
    if (generation === spaceGeneration) {
      spacesLoading.value = false;
      spaceController = null;
    }
  }
}
async function loadDocuments(reset = true) {
  const selectedSpace = spaceId.value;
  if (!selectedSpace || documentsLoading.value || sessionState.value.phase !== 'ready') return;
  if (reset) {
    cancelDocumentRequest();
    documents.value = [];
    documentCursor.value = null;
    documentsHaveMore.value = false;
    documentPageQuery.value = documentQuery.value;
  } else if (!documentsHaveMore.value) {
    return;
  }

  const generation = documentGeneration;
  const controller = new AbortController();
  documentController = controller;
  documentsLoading.value = true;
  documentsFailed.value = false;
  try {
    const page = await gapScopeDocuments(auth.session, selectedSpace, {
      nameQuery: documentPageQuery.value,
      limit: 20,
      cursor: reset ? null : documentCursor.value,
    }, controller.signal);
    if (generation !== documentGeneration || selectedSpace !== spaceId.value) return;

    const merged = reset ? [] : [...documents.value];
    const seen = new Set(merged.map(item => item.documentId));
    for (const item of page.items) {
      if (!seen.has(item.documentId)) {
        merged.push(item);
        seen.add(item.documentId);
      }
    }
    documents.value = merged;
    documentCursor.value = page.nextCursor;
    documentsHaveMore.value = page.hasMore;
  } catch {
    if (controller.signal.aborted || generation !== documentGeneration) return;
    clearDocumentSelection();
    documents.value = [];
    documentCursor.value = null;
    documentsHaveMore.value = false;
    documentQuery.value = '';
    documentsFailed.value = true;
  } finally {
    if (generation === documentGeneration) {
      documentsLoading.value = false;
      documentController = null;
    }
  }
}
function selectSpace(value: string | null) {
  if (value === spaceId.value) return;
  spaceId.value = value;
  documentId.value = null;
  cancelDocumentRequest();
  documents.value = [];
  documentCursor.value = null;
  documentsHaveMore.value = false;
  documentsFailed.value = false;
  documentQuery.value = '';
  scopeNotice.value = '';
  changed();
  if (value) void loadDocuments(true);
}
function selectDocument(value: string | null) {
  if (value === documentId.value) return;
  documentId.value = value;
  scopeNotice.value = '';
  changed();
}
function searchSpaces() {
  scopeNotice.value = '';
  void loadSpaces(true);
}
function searchDocuments() {
  clearDocumentSelection();
  scopeNotice.value = '';
  void loadDocuments(true);
}
function abandonUnknownIntent() {
  if (state.value.phase !== 'uncertain' || same.value) return;
  commands.clear();
  submittedKey.value = '';
  acknowledged.value = false;
}
async function submit() {
  if (!valid.value || state.value.phase === 'submitting' || (state.value.phase === 'uncertain' && !same.value)) return;
  submittedKey.value = key.value;
  const result = await commands.submit(build());
  if (result.status === 'confirmed') emit('submitted', result.value);
  if (result.status === 'rejected' && [403, 404].includes(result.error.status) && (spaceId.value || documentId.value)) {
    clearScopeSelection();
    scopeNotice.value = '空间或文档资格可能已变化，已清除所选范围；请重新选择，或保持未绑定后提交。';
  }
}
async function retry() {
  if (!same.value) return;
  const result = await commands.retry();
  if (result.status === 'confirmed') emit('submitted', result.value);
}
watch([
  () => auth.session,
  () => sessionState.value.epoch,
  () => sessionState.value.phase,
  () => sessionState.value.me?.user.userId,
], (next, previous) => {
  if (!previous || next.every((value, index) => value === previous[index])) return;
  cancelSpaceRequest();
  cancelDocumentRequest();
  spaces.value = [];
  spaceCursor.value = null;
  spacesHaveMore.value = false;
  spacesFailed.value = false;
  clearScopeSelection();
  commands.clear();
  description.value = '';
  category.value = 'OTHER';
  acknowledged.value = false;
  spaceQuery.value = '';
  documentQuery.value = '';
  submittedKey.value = '';
  scopeNotice.value = '';
  if (sessionState.value.phase === 'ready') void loadSpaces(true);
}, { flush: 'sync' });
onMounted(() => { if (sessionState.value.phase === 'ready') void loadSpaces(true); });
onScopeDispose(() => {
  cancelSpaceRequest();
  cancelDocumentRequest();
  commands.dispose();
});
</script>

<template>
  <form class="panel" aria-label="提交知识需求" @submit.prevent="submit">
    <KbAlert type="info" :title="gapShareNotice" />
    <p>来源仅表示提交入口，不证明检索故障或全库缺少资料。回答、引用和原会话身份不会附带提交。</p>
    <label>问题类型 <ElSelect v-model="category" aria-label="问题类型" :disabled="state.phase === 'submitting'" @change="changed">
      <ElOption v-for="value in gapCategories" :key="value" :value="value" :label="gapCategoryLabels[value]" />
    </ElSelect></label>
    <fieldset class="scope-picker">
      <legend>可选提交范围</legend>
      <p>默认不绑定空间。选择空间后，问题归属该空间且提交后不可更改；可选文档只保存文档身份，不附带正文或版本。</p>
      <label>空间名称筛选
        <ElInput v-model="spaceQuery" aria-label="空间名称筛选" :disabled="spacesLoading || state.phase === 'submitting'" />
      </label>
      <div class="toolbar">
        <ElButton :disabled="spacesLoading || state.phase === 'submitting'" @click="searchSpaces">搜索可读空间</ElButton>
        <ElButton v-if="spacesHaveMore" :disabled="spacesLoading || state.phase === 'submitting'" @click="loadSpaces(false)">读取更多空间</ElButton>
      </div>
      <p v-if="spacesLoading" class="muted">正在读取当前可读空间…</p>
      <KbAlert v-if="spacesFailed" type="warning" title="目前无法读取空间候选；不能手动填写空间 ID，可以不绑定空间继续提交。" />
      <label>提交空间
        <ElSelect :model-value="spaceId" aria-label="提交空间" clearable placeholder="不绑定空间"
          :disabled="spacesLoading || state.phase === 'submitting'" @update:model-value="selectSpace">
          <ElOption v-for="item in spaces" :key="item.spaceId" :value="item.spaceId" :label="item.name" />
        </ElSelect>
      </label>
      <template v-if="spaceId">
        <p class="muted">当前选择：{{ selectedSpaceName || `空间 ${spaceId}` }}；提交后问题归属不可更改。</p>
        <label>文档标题筛选
          <ElInput v-model="documentQuery" aria-label="文档标题筛选" :disabled="documentsLoading || state.phase === 'submitting'" />
        </label>
        <div class="toolbar">
          <ElButton :disabled="documentsLoading || state.phase === 'submitting'" @click="searchDocuments">搜索当前空间文档</ElButton>
          <ElButton v-if="documentsHaveMore" :disabled="documentsLoading || state.phase === 'submitting'" @click="loadDocuments(false)">读取更多文档</ElButton>
        </div>
        <p v-if="documentsLoading" class="muted">正在读取当前空间内的可读文档…</p>
        <KbAlert v-if="documentsFailed" type="warning" title="目前无法确认文档候选，已清除文档选择；可只绑定空间或不绑定范围继续提交。" />
        <label>可选文档
          <ElSelect :model-value="documentId" aria-label="提交文档" clearable placeholder="不关联文档"
            :disabled="documentsLoading || state.phase === 'submitting'" @update:model-value="selectDocument">
            <ElOption v-for="item in documents" :key="item.documentId" :value="item.documentId" :label="item.title" />
          </ElSelect>
        </label>
        <p v-if="documentId" class="muted">当前关联：{{ selectedDocumentTitle || `文档 ${documentId}` }}；仅保存文档身份，不保存正文或版本。</p>
      </template>
    </fieldset>
    <label class="gap-description">明确分享的描述
      <ElInput v-model="description" type="textarea" :rows="6" aria-label="明确分享的描述" :disabled="state.phase === 'submitting'" @input="changed" />
    </label>
    <p class="muted">{{ count < 0 ? '文本无效' : `${count} / 4000 个字符` }}；超限须自行缩短，不会静默裁剪。</p>
    <p>分享确认范围：{{ selectedSpaceName ? `空间“${selectedSpaceName}”` : '未绑定空间' }}{{ selectedDocumentTitle ? `，文档“${selectedDocumentTitle}”` : '' }}。已分享的问题记录会按说明保留。</p>
    <ElCheckbox v-model="acknowledged" :disabled="state.phase === 'submitting'">我已预览并明确确认上述分享与保留范围</ElCheckbox>
    <KbAlert v-if="state.message" type="warning" :title="state.message" />
    <KbAlert v-if="scopeNotice" type="warning" :title="scopeNotice" />
    <p v-if="state.phase === 'uncertain' && !same" class="muted">提交结果仍待核对。修改后的内容或范围不会复用原请求标识；请先明确放弃原提交意图，再确认新内容。</p>
    <div class="toolbar">
      <ElButton native-type="submit" type="primary" :disabled="!valid || state.phase === 'submitting' || state.phase === 'confirmed' || (state.phase === 'uncertain' && !same)">提交问题</ElButton>
      <ElButton v-if="state.phase === 'uncertain' && same" @click="retry">按原内容重试</ElButton>
      <ElButton v-if="state.phase === 'uncertain' && !same" @click="abandonUnknownIntent">放弃原提交意图</ElButton>
      <ElButton :disabled="state.phase === 'submitting'" @click="emit('cancel')">取消</ElButton>
    </div>
  </form>
</template>

<style scoped>
.gap-description { display: block; margin-top: 20px; }
.scope-picker { display: grid; gap: 12px; margin: 20px 0; padding: 16px; border: 1px solid var(--el-border-color); border-radius: 8px; }
</style>
