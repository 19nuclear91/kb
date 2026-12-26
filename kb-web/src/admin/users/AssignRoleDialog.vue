<script setup lang="ts">
import { computed, reactive, ref } from 'vue';
import { ElButton, ElForm, ElFormItem, ElOption, ElSelect, type FormInstance } from 'element-plus';
import { useSession } from '../../SessionProvider';
import { adminPaths, adminWrites } from '../api';
import { useAdminResource, useAdminWrite } from '../hooks';
import { settle } from '../ui';
import type { AdminUser, RoleSummary } from '../types';
import AdminModal from '../AdminModal.vue';
import WriteNotice from '../WriteNotice.vue';
import Note from '../Note.vue';
import KbAlert from '../../ui/KbAlert.vue';
import AuthorizationDeadlineFields from '../AuthorizationDeadlineFields.vue';
import { deadlineFromForm } from '../authorizationDeadline';
import type { RoleDetail } from '../types';

const props = defineProps<{ user: AdminUser; bound: RoleSummary[]; onRefresh?: () => void }>();
const emit = defineEmits<{ close: []; done: [] }>();
const auth = useSession(), write = useAdminWrite(() => `user-role:${props.user.userId}`), form = ref<FormInstance>(), values = reactive({ roleId: undefined as string | undefined });
const catalog = useAdminResource<RoleSummary[]>(signal => auth.session.json(adminPaths.roles, { signal }), 'roles');
const options = computed(() => (catalog.data ?? []).filter(role => !props.bound.some(item => item.roleId === role.roleId)));
const selected = useAdminResource<RoleDetail>(computed(() => values.roleId ? signal => auth.session.json(adminPaths.role(values.roleId!), { signal }) : null), () => `role:${values.roleId ?? ''}`);
let lock = false;
async function submit() {
  if (lock) {
    return;
  }
  lock = true;
  try {
    if (await form.value?.validate().catch(() => false)) {
       settle(await write.submit(() => adminWrites.assignRole(props.user.userId, values.roleId!, selected.data?.managementReviewScope ? deadlineFromForm(new FormData(form.value?.$el)) : undefined)), () => emit('done'), props.onRefresh);
    }
  } finally {
    lock = false;
  }
}
const retry = async () => settle(await write.retry(), () => emit('done'), props.onRefresh);
</script>

<template>
  <AdminModal :title="`为 ${user.username} 分配角色`" :write="write" @close="emit('close')"><WriteNotice :write="write" :on-retry="retry" :on-verify="onRefresh" />
    <KbAlert v-if="catalog.error" type="warning" :title="`角色目录读取失败：${catalog.error}`" style="margin-bottom: 12px"><template #action><ElButton @click="catalog.reload">重试</ElButton></template></KbAlert>
    <ElForm ref="form" :model="values" label-position="top" :disabled="write.busy" @submit.prevent="submit">
      <ElFormItem prop="roleId" label="角色" :rules="[{ required: true, message: '请选择角色' }]"><ElSelect v-model="values.roleId" aria-label="角色" :loading="catalog.loading"><ElOption v-for="role in options" :key="role.roleId" :value="role.roleId" :label="`${role.name}（${role.code}）`" /></ElSelect></ElFormItem>
      <p v-if="selected.loading">正在读取角色管理分类…</p><KbAlert v-else-if="selected.error && selected.status !== 404" type="warning" title="角色权限分类暂不可用，不能按旧事实分配期限。" /><p v-else-if="selected.status === 404" class="muted">当前服务未返回角色分类；不按角色名称推断期限，分配请求由服务端决定。</p>
      <template v-else-if="selected.data?.managementReviewScope"><p>该角色由服务端权限目录标记为管理角色，绑定将进入定期复核。</p><AuthorizationDeadlineFields /></template>
      <Note>每次提交只分配一个角色；普通角色不接受期限，管理角色按服务端分类决定是否记录期限与复核日。</Note><ElButton type="primary" native-type="submit" :loading="write.busy" :disabled="!catalog.data || (!!selected.error && selected.status !== 404)">确认分配</ElButton>
    </ElForm>
  </AdminModal>
</template>
