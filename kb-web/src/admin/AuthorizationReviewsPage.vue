<script setup lang="ts">
import { computed, onScopeDispose, ref } from 'vue';
import { ElButton, ElSpace, ElTable, ElTableColumn } from 'element-plus';
import Feedback from '../ui/Feedback.vue';
import KbAlert from '../ui/KbAlert.vue';
import PageHeader from '../ui/PageHeader.vue';
import { useSession } from '../SessionProvider';
import { perm, useAdminAccess } from './access';
import { useCursorList } from './hooks';
import { authorizationReviewPage, type AuthorizationReviewFilterStatus, type AuthorizationReviewFilters, type AuthorizationReviewItem, type AuthorizationType } from './authorizationReview/api';
import AuthorizationReviewAction from './authorizationReview/AuthorizationReviewAction.vue';

const auth = useSession(), access = useAdminAccess();
const draft = ref<{ type: AuthorizationType | ''; status: AuthorizationReviewFilterStatus | ''; limit: number }>({ type: '', status: '', limit: 20 });
const filters = ref<AuthorizationReviewFilters>({ limit: 20 });
const key = computed(() => JSON.stringify(filters.value));
const loader = computed(() => {
  if (auth.state.phase !== 'ready' || access.status !== 'ready' || !access.has(perm.reviewRead) || !auth.session) {
    return null;
  }
  const session = auth.session;
  return (cursor: string | null, signal: AbortSignal) => authorizationReviewPage(session, filters.value, cursor, signal);
});
const list = useCursorList<AuthorizationReviewItem>(loader, key);
const canAct = computed(() => access.status === 'ready' && access.has(perm.reviewAct));
function submit() { filters.value = { limit: draft.value.limit, ...(draft.value.type ? { type: draft.value.type } : {}), ...(draft.value.status ? { status: draft.value.status } : {}) }; }
function refresh() { list.reload(); }
function hidden() { if (document.visibilityState === 'hidden') list.reload(); }
document.addEventListener('visibilitychange', hidden); onScopeDispose(() => document.removeEventListener('visibilitychange', hidden));
function label(item: AuthorizationReviewItem): string { return item.authorizationType === 'SPACE_ACL' ? `空间 ${item.spaceId ?? '未知'} · ${item.permission ?? ''}` : item.authorizationType === 'DOCUMENT_ACL' ? `文档 ${item.documentId ?? '未知'} · ${item.permission ?? ''}` : `用户 ${item.userId ?? '未知'} · 角色 ${item.roleId ?? '未知'}`; }
function status(item: AuthorizationReviewItem): string { return `${item.authorizationStatus === 'ACTIVE' ? '授权有效' : item.authorizationStatus === 'EXPIRED' ? '已到期' : '已撤销'}；${item.reviewStatus === 'REVIEW_DUE' ? '复核逾期' : item.reviewStatus === 'UPCOMING_REVIEW' ? '即将复核' : item.reviewStatus === 'CONFIRMED' ? '已确认' : item.reviewStatus === 'NOT_EVALUATED' ? '未评估' : '待复核'}`; }
function review(value: unknown): AuthorizationReviewItem { return value as AuthorizationReviewItem; }
</script>

<template>
  <PageHeader title="授权复核工作台" description="复核状态与授权有效性分别展示；复核逾期不会自动撤销访问"><template #extra><ElButton :disabled="list.loading" @click="refresh">重新读取</ElButton></template></PageHeader>
  <KbAlert v-if="auth.state.phase !== 'ready' || access.status !== 'ready'" type="warning" title="当前身份或复核读取资格未确认，暂不读取清单。" />
  <KbAlert v-else-if="!access.has(perm.reviewRead)" type="info" title="当前账号没有授权复核读取资格。" />
  <template v-else>
    <section class="panel"><form aria-label="授权复核筛选" @submit.prevent="submit"><ElSpace wrap>
      <label>授权类型<select v-model="draft.type" aria-label="授权类型"><option value="">全部类型</option><option value="SPACE_ACL">空间 ACL</option><option value="DOCUMENT_ACL">文档例外</option><option value="USER_ROLE">管理角色绑定</option></select></label>
      <label>授权/复核状态<select v-model="draft.status" aria-label="授权或复核状态"><option value="">全部状态</option><option value="ACTIVE">授权有效</option><option value="EXPIRED">已到期</option><option value="REVOKED">已撤销</option><option value="PENDING">待复核</option><option value="UPCOMING_REVIEW">即将复核</option><option value="REVIEW_DUE">复核逾期</option><option value="CONFIRMED">已确认</option><option value="NOT_EVALUATED">未评估</option></select></label>
      <label>每页条数<select v-model.number="draft.limit" aria-label="每页条数"><option :value="20">20</option><option :value="50">50</option><option :value="100">100</option></select></label>
      <ElButton type="primary" native-type="submit">应用筛选</ElButton>
    </ElSpace></form><p class="muted">清单只返回当前可管理的最小授权摘要，不显示隐藏总数、资源标题或主体姓名。</p></section>
    <KbAlert v-if="list.error" type="error" :title="list.error"><template #action><ElButton @click="list.reload">重试读取</ElButton></template></KbAlert>
    <Feedback v-if="list.loading && !list.items.length" loading />
    <section v-else class="panel"><ElTable :row-key="row => `${row.authorizationType}:${row.grantId}`" :data="list.items" empty-text="当前没有可复核授权"><ElTableColumn label="授权对象"><template #default="{ row }">{{ label(review(row)) }}</template></ElTableColumn><ElTableColumn label="状态"><template #default="{ row }">{{ status(review(row)) }}</template></ElTableColumn><ElTableColumn label="到期时间"><template #default="{ row }">{{ review(row).expiresAt ? new Date(review(row).expiresAt!).toLocaleString() : '永久' }}</template></ElTableColumn><ElTableColumn label="复核日"><template #default="{ row }">{{ new Date(review(row).reviewDueAt).toLocaleString() }}</template></ElTableColumn><ElTableColumn label="操作"><template #default="{ row }"><AuthorizationReviewAction :item="review(row)" :can-act="canAct" @changed="list.reload" /></template></ElTableColumn></ElTable><ElButton v-if="list.hasMore" :loading="list.loading" style="margin-top: 16px" @click="list.more">继续读取</ElButton></section>
  </template>
</template>
