<script setup lang="ts">
import { computed, ref, watch, onScopeDispose } from 'vue';
import { useSession } from '../SessionProvider';
import { messageOf } from '../api';
import { commands } from './commands';
import type { Decision, Finding } from './api';
const props = defineProps<{ checkId: string; finding: Finding }>(), emit = defineEmits<{ saved: []; denied: []; editing: [active: boolean] }>();
const auth = useSession(), operation = commands(auth.session), decision = ref<Decision>('NEEDS_REVIEW'), reason = ref(''), error = ref('');
const busy = computed(() => operation.state.pending?.state === 'sending' || operation.state.pending?.state === 'unknown');
watch(reason, value => emit('editing', !!value)); onScopeDispose(() => emit('editing', false));
async function save() {
  if (!reason.value.trim() || [...reason.value].length > 2000 || busy.value) return;
  error.value = '';
  try { const result = await operation.send({ kind: 'review', checkId: props.checkId, findingId: props.finding.findingId,
    body: { requestId: crypto.randomUUID(), expectedRevision: props.finding.reviews.at(-1)?.revision ?? '0', decision: decision.value, reason: reason.value } });
    if (result) { reason.value = ''; emit('saved'); }
  } catch (failure) { error.value = messageOf(failure); reason.value = ''; emit('denied'); }
}
</script>
<template>
  <form aria-label="本人复核" @submit.prevent="save"><label>复核结论 <select v-model="decision" :disabled="busy"><option value="NEEDS_REVIEW">待核实</option><option value="CONFLICT">确认存在冲突</option><option value="REASONABLE_DIFFERENCE">合理差异</option></select></label>
    <label>复核原因（1～2000码点） <textarea v-model="reason" :disabled="busy" maxlength="4000" /></label>
    <button :disabled="busy || !reason.trim() || [...reason].length > 2000">保存本人意见</button><p v-if="error" role="alert">{{ error }}</p>
  </form>
</template>
