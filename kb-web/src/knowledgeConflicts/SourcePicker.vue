<script setup lang="ts">
import { onMounted, onScopeDispose, ref, shallowRef } from 'vue';
import { useSession } from '../SessionProvider';
import { candidates, type Page, type Source } from './api';
import { messageOf } from '../api';
const props = defineProps<{ role: 'MAIN' | 'REFERENCE' }>();
const emit = defineEmits<{ select: [source: Source]; refreshing: []; refreshed: [sources: Source[]] }>();
const auth = useSession(), keyword = ref(''), view = shallowRef<Page<Source> | null>(null), loading = ref(false), error = ref('');
let active: AbortController | null = null, generation = 0, query = '';
async function load(more = false) {
  const id = ++generation, old = more ? view.value : null;
  active?.abort(); active = new AbortController(); const signal = active.signal;
  if (!more) { query = keyword.value; view.value = null; emit('refreshing'); }
  loading.value = true; error.value = '';
  try { const page = await candidates(auth.session, props.role, query, old?.nextCursor ?? null, signal);
    if (id === generation) { view.value = { ...page, items: [...(old?.items ?? []), ...page.items] }; emit('refreshed', page.items); }
  } catch (failure) { if (id === generation && !signal.aborted) { view.value = null; error.value = messageOf(failure); emit('refreshing'); } }
  finally { if (id === generation) loading.value = false; }
}
onMounted(() => load()); onScopeDispose(() => { generation++; active?.abort(); });
</script>
<template>
  <section class="panel" :aria-label="role === 'MAIN' ? '主文档候选' : '参考文档候选'">
    <h2>{{ role === 'MAIN' ? '选择主文档' : '选择参考文档（最多五份）' }}</h2>
    <form @submit.prevent="load()"><label>{{ role === 'MAIN' ? '主文档关键词' : '参考关键词' }} <input v-model="keyword" maxlength="100" /></label><button :disabled="loading">查询当前可选资料</button></form>
    <p v-if="error" role="alert">{{ error }}</p><p v-if="loading" role="status">正在核对当前可选资料…</p>
    <ul v-if="view"><li v-for="source in view.items" :key="source.documentId">
      <button @click="emit('select', source)">{{ source.title }} · {{ source.spaceName }} · v{{ source.versionNo }}</button>
      <span> 生效 {{ source.effectiveFrom ?? '未声明' }} / 截止 {{ source.effectiveUntil ?? (source.applicabilityKind === 'OPEN_ENDED' ? '长期有效' : '未声明') }}</span>
    </li></ul>
    <p v-if="view && !view.items.length">当前没有符合资格的已发布资料。</p>
    <button v-if="view?.hasMore" :disabled="loading" @click="load(true)">更多候选</button>
  </section>
</template>
