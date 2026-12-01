<script setup lang="ts">
import { onMounted, onScopeDispose, ref, shallowRef } from 'vue';
import { RouterLink } from 'vue-router';
import { useSession } from '../SessionProvider';
import { messageOf } from '../api';
import { history, type Summary } from './api';
import CommandRecovery from './CommandRecovery.vue';
const auth = useSession(), items = shallowRef<Summary[]>([]), next = ref<string | null>(null), loading = ref(false), loaded = ref(false), error = ref('');
let active: AbortController | null = null, generation = 0;
let expiry: ReturnType<typeof setTimeout> | undefined;
function expire() {
  clearTimeout(expiry);
  items.value = items.value.filter(item => !item.contentExpiresAt || Date.parse(item.contentExpiresAt) > Date.now());
  const deadlines = items.value.flatMap(item => item.contentExpiresAt ? [Date.parse(item.contentExpiresAt)] : []);
  if (deadlines.length) expiry = setTimeout(expire, Math.max(0, Math.min(2_147_483_647, Math.min(...deadlines) - Date.now())));
}
async function load(more = false) {
  const id = ++generation; active?.abort(); active = new AbortController(); const signal = active.signal;
  const cursor = more ? next.value : null; if (!more) items.value = []; loading.value = true; error.value = ''; loaded.value = false;
  try { const page = await history(auth.session, cursor, signal); if (id !== generation) return;
    items.value = [...items.value, ...page.items]; next.value = page.nextCursor; loaded.value = true; expire();
  } catch (failure) { if (id === generation && !signal.aborted) { items.value = []; next.value = null; error.value = messageOf(failure); } }
  finally { if (id === generation) loading.value = false; }
}
onMounted(() => load()); onScopeDispose(() => { generation++; active?.abort(); clearTimeout(expiry); });
</script>
<template>
  <h1>我的冲突检查</h1><p>只显示本人当前可读的比较范围。历史保留至整体执行终结后180天。</p>
  <RouterLink to="/knowledge-conflicts/new">新建检查</RouterLink> <button :disabled="loading" @click="load()">重新读取</button>
  <CommandRecovery @confirmed="load()" />
  <p v-if="loading" role="status">正在读取检查…</p><p v-if="error" role="alert">{{ error }}</p>
  <ul><li v-for="item in items" :key="item.checkId"><RouterLink :to="`/knowledge-conflicts/${item.checkId}`">{{ item.main.title }} · 检查 {{ item.checkId }}</RouterLink>
    <span> 当前可见 {{ item.visiblePairs.total }} 对，完成 {{ item.visiblePairs.completed }} 对 · {{ item.createdAt }}</span></li></ul>
  <p v-if="loaded && !items.length">当前没有可见检查。</p><button v-if="next" :disabled="loading" @click="load(true)">读取下一页</button>
</template>
