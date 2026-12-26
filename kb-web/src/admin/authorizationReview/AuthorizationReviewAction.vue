<script setup lang="ts">
import { ref } from 'vue';
import { ElButton, ElSpace } from 'element-plus';
import KbDialog from '../../ui/KbDialog.vue';
import KbAlert from '../../ui/KbAlert.vue';
import WriteNotice from '../WriteNotice.vue';
import { useAdminWrite, type WriteOutcome } from '../hooks';
import { authorizationReviewWrite, adminWrite, type AuthorizationReviewItem } from './api';

const props = defineProps<{ item: AuthorizationReviewItem; canAct: boolean }>();
const emit = defineEmits<{ changed: [] }>();
const action = ref<'confirm' | 'revoke' | null>(null), cycle = ref(365), receipt = ref('');
const write = useAdminWrite(() => `authorization-review:${props.item.authorizationType}:${props.item.grantId}:${action.value ?? 'idle'}`, adminWrite);
function open(next: 'confirm' | 'revoke') { receipt.value = ''; action.value = next; }
async function submit() {
  if (!action.value) return;
  const outcome = await write.submit(() => authorizationReviewWrite(props.item.authorizationType, props.item.grantId, action.value!, props.item.revision, action.value === 'confirm' ? cycle.value : undefined));
  if (outcome.status === 'confirmed') { receipt.value = action.value === 'confirm' ? '复核确认已提交，授权到期时间保持不变。' : '授权撤销已提交；其他授权来源可能仍然有效。'; action.value = null; emit('changed'); }
}
async function retry() {
  const outcome = await write.retry();
  if (outcome.status === 'confirmed') { action.value = null; emit('changed'); }
}
</script>

<template>
  <span><KbAlert v-if="receipt" type="success" :title="receipt" />
    <ElSpace v-if="canAct && item.authorizationStatus === 'ACTIVE' && item.reviewStatus !== 'NOT_EVALUATED'"><ElButton size="small" @click="open('confirm')">确认仍需</ElButton><ElButton size="small" type="danger" plain @click="open('revoke')">撤销</ElButton></ElSpace>
    <KbDialog v-if="action" :title="action === 'confirm' ? '确认授权仍有需要' : '撤销授权'" open @close="action = null">
      <WriteNotice :write="write" :on-retry="retry" />
      <p>目标：{{ item.authorizationType }} · {{ item.grantId }}；当前修订：{{ String(item.revision) }}。</p>
      <p v-if="item.expiresAt">原到期时间：{{ new Date(item.expiresAt).toLocaleString() }}；确认不会延长该时间。</p><p v-else>当前为永久授权；确认只更新复核事实。</p>
      <label v-if="action === 'confirm'">下次复核周期<select v-model="cycle"><option :value="90">90 天</option><option :value="180">180 天</option><option :value="365">365 天</option></select></label>
      <p v-if="action === 'revoke'">撤销只移除这一条授权来源，其他空间、文档或角色来源可能继续提供访问。</p>
      <template #footer><ElSpace><ElButton @click="action = null">取消</ElButton><ElButton type="primary" :loading="write.busy" @click="submit">{{ action === 'confirm' ? '确认复核' : '确认撤销' }}</ElButton></ElSpace></template>
    </KbDialog>
  </span>
</template>
