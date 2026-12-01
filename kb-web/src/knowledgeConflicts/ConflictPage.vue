<script setup lang="ts">
import { computed, watch } from 'vue';
import { useRoute } from 'vue-router';
import { useReviewScope } from '../reviews/lifecycle';
import ConflictCreate from './ConflictCreate.vue';
import ConflictDetail from './ConflictDetail.vue';
import ConflictList from './ConflictList.vue';
import { conflictRoute } from './routes';
import { useSession } from '../SessionProvider';
import { commands } from './commands';
const route = useRoute(), scope = useReviewScope();
const auth = useSession();
watch(() => scope.active, active => { if (!active) commands(auth.session).conceal(); }, { flush: 'sync' });
const kind = computed(() => conflictRoute(route.fullPath));
</script>
<template>
  <template v-if="scope.active">
    <ConflictList v-if="kind === 'list'" :key="`${scope.key}:list`" />
    <ConflictCreate v-else-if="kind === 'new'" :key="`${scope.key}:${route.path}`" :document-id="route.params.documentId ? String(route.params.documentId) : undefined" />
    <ConflictDetail v-else-if="kind === 'detail'" :key="`${scope.key}:${route.path}`" :check-id="String(route.params.checkId)" />
    <p v-else>检查地址无效，请从我的冲突检查重新进入。</p>
  </template><p v-else>请先完成身份确认，原页面内容已清空。</p>
</template>
