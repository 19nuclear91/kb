<script setup lang="ts">
import { useSession } from '../SessionProvider';
import { useRouter } from 'vue-router';
import { commands } from './commands';
const auth = useSession(), operation = commands(auth.session);
const router = useRouter();
const emit = defineEmits<{ confirmed: [] }>();
async function check() { if (await operation.check()) emit('confirmed'); }
async function locate() {
  try { const result = await operation.locate(); if (result && 'checkId' in result) await router.push(`/knowledge-conflicts/${result.checkId}`); }
  catch { /* 固定错误由原命令回执显示。 */ }
}
</script>
<template>
  <section v-if="operation.state.pending" class="panel" aria-label="原请求核对">
    <p role="status">{{ operation.state.pending.message }}</p>
    <p>请求标识：<code>{{ operation.state.pending.requestId }}</code></p>
    <button v-if="operation.state.pending.state === 'unknown'" @click="check">核对原请求</button>
    <button v-if="operation.state.pending.state === 'confirmed' && operation.state.pending.intent?.kind === 'create'" @click="locate">定位已受理的原检查</button>
    <button v-if="operation.state.pending.state !== 'sending'" @click="operation.clear">关闭此回执（不会撤回服务端操作）</button>
  </section>
</template>
