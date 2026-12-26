<script setup lang="ts">
import { computed, ref } from 'vue';

const props = withDefaults(defineProps<{ expiresAt?: string | null; reviewCycleDays?: number }>(), { expiresAt: null, reviewCycleDays: 365 });
const mode = ref<'permanent' | 'limited'>(props.expiresAt ? 'limited' : 'permanent');
const expiry = ref(props.expiresAt ? toLocal(props.expiresAt) : '');
const cycle = ref(String(props.reviewCycleDays));

function toLocal(value: string): string {
  const date = new Date(value);
  if (Number.isNaN(date.valueOf())) return '';
  const offset = date.getTimezoneOffset() * 60000;
  return new Date(date.valueOf() - offset).toISOString().slice(0, 16);
}

const limited = computed(() => mode.value === 'limited');
</script>

<template>
  <fieldset aria-label="授权期限" style="margin-top: 12px">
    <legend>授权期限</legend>
    <label><input v-model="mode" type="radio" value="permanent" />永久授权</label>
    <label style="margin-left: 12px"><input v-model="mode" type="radio" value="limited" />限时授权</label>
    <div v-if="limited" style="margin-top: 8px">
      <label>到期时间 <input v-model="expiry" name="expiresAt" type="datetime-local" required /></label>
      <label style="margin-left: 12px">复核周期
        <select v-model="cycle" name="reviewCycleDays" aria-label="复核周期">
          <option value="90">90 天</option><option value="180">180 天</option><option value="365">365 天</option>
        </select>
      </label>
    </div>
    <input v-if="!limited" name="expiresAt" type="hidden" value="" />
    <input name="reviewCycleDays" type="hidden" :value="cycle" :disabled="!limited" />
    <p class="muted">永久授权仍需定期复核；复核确认不会延长授权到期时间。</p>
  </fieldset>
</template>
