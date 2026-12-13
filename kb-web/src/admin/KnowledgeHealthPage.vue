<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { RouterLink, useRoute, useRouter } from 'vue-router';
import { ElButton, ElTag } from 'element-plus';
import { positiveId } from '../api';
import { useSession } from '../SessionProvider';
import { lazyPage } from '../routing/lazyPage';
import { useAdminAccess, perm } from './access';
import { healthCountKeys, healthLabels, healthSignals, type HealthFilter } from './healthApi';
import { useHealthQuery } from './healthQuery';
import { useHealthInsightsQuery } from './healthInsightsQuery';
import { useHealthScanQuery } from './healthScanQuery';
import PageHeader from '../ui/PageHeader.vue';
import KbAlert from '../ui/KbAlert.vue';

const route = useRoute(), router = useRouter(), auth = useSession(), access = useAdminAccess();
const id = computed(() => String(route.params.spaceId ?? ''));
const valid = computed(() => { try { positiveId(id.value); return true; } catch { return false; } });
const query = useHealthQuery(() => id.value);
const insights = useHealthInsightsQuery(() => id.value);
const scan = useHealthScanQuery(() => id.value);
const emptyMessage = computed(() => {
  const report = query.data;
  if (!report) return '';
  if (report.affectedDocumentCount === '0') return '当前诊断范围内暂无可见维护信号。';
  if (report.signal !== 'ALL' && report.counts[healthCountKeys[healthSignals.indexOf(report.signal)]] === '0') return '所选类别暂无符合条件的文档，其他类别数量见上方统计。';
  return '本次翻页暂无符合条件的文档，可返回首页查看当前结果。';
});
const choices = computed(() => access.spaceStatus === 'ready' ? access.spaces.filter(space => space.manageable && !space.archived) : []);
const preview = ref<string | null>(null), VersionPreview = lazyPage(() => import('../office/VersionPreview.vue'));
watch(() => query.revision, () => { preview.value = null; }, { flush: 'sync' });
function chooseSpace(event: Event) {
  const target = (event.target as HTMLSelectElement).value;
  if (choices.value.some(space => space.spaceId === target)) void router.push(`/admin/spaces/${target}/health-radar`);
}
function chooseSignal(event: Event) { query.select((event.target as HTMLSelectElement).value as HealthFilter); }
function denied() { preview.value = null; query.previewDenied(); }
function openConflictCheck(candidate: NonNullable<typeof scan.candidates>['candidates'][number]) {
  void router.push({ path: '/knowledge-conflicts/new', state: { healthScanCandidate: {
    leftDocumentId: candidate.leftDocumentId,
    leftVersionId: candidate.leftVersionId,
    rightDocumentId: candidate.rightDocumentId,
    rightVersionId: candidate.rightVersionId,
  } } });
}
const coverageLabels = { BROAD: '较完整', PARTIAL: '部分覆盖', LIMITED: '覆盖有限' } as const;
const scanStatusLabels = { QUEUED: '排队中', RUNNING: '扫描中', SUCCEEDED: '已完成', FAILED: '未完成', CANCELLED: '已取消' } as const;
</script>

<template>
  <KbAlert v-if="!valid" type="warning" title="目标不可访问" />
  <template v-else-if="auth.state.phase === 'ready' && access.status === 'ready' && access.has(perm.healthRead)">
    <PageHeader title="知识健康雷达" description="按空间查看需要维护的资料"><template #extra><RouterLink :to="`/admin/spaces/${id}`">返回空间管理</RouterLink></template></PageHeader>
    <section class="panel" aria-label="诊断范围">
      <label>知识空间 <select aria-label="知识空间" :value="id" :disabled="access.spaceStatus !== 'ready'" @change="chooseSpace">
        <option v-if="!choices.some(space => space.spaceId === id)" :value="id" disabled>当前空间 {{ id }}</option>
        <option v-for="space in choices" :key="space.spaceId" :value="space.spaceId">{{ space.name }}</option>
      </select></label>
      <p v-if="access.spaceStatus === 'unavailable'" role="alert">空间目录暂不可用。<ElButton @click="access.check(true)">重试空间目录</ElButton></p>
      <p v-else-if="access.spaceStatus === 'ready' && !choices.length">没有可切换的未归档管理空间。</p>
      <p>责任人与复审统计覆盖本空间未删除、未归档的文档；适用期统计仅覆盖本人当前可读的当前发布版本。</p>
      <label>维护信号 <select aria-label="维护信号" :value="query.filter" :disabled="query.loading" @change="chooseSignal">
        <option value="ALL">全部信号</option><option v-for="signal in healthSignals" :key="signal" :value="signal">{{ healthLabels[signal] }}</option>
      </select></label>
      <ElButton :disabled="query.loading" @click="query.refresh">刷新当前筛选</ElButton>
    </section>
    <section class="panel" aria-label="评分与主题洞察">
      <div class="toolbar"><h2>评分与主题洞察</h2><ElButton :disabled="insights.loading" @click="insights.refresh">刷新洞察</ElButton></div>
      <p class="muted">洞察独立于六类维护清单加载；评分只反映当前可评估维护信号，不代表资料内容正确。</p>
      <p v-if="insights.loading" role="status">正在读取评分与主题洞察…</p>
      <KbAlert v-else-if="insights.error" type="warning" :title="insights.error"><template #action>
        <ElButton v-if="insights.reason !== 'SPACE_ARCHIVED'" @click="insights.retry">重试洞察</ElButton>
      </template></KbAlert>
      <template v-else-if="insights.data">
        <p>洞察时间：{{ insights.data.asOf }} · 主题窗口：{{ insights.data.topicWindow.fromDate }} 至 {{ insights.data.topicWindow.throughDate }}（90日）</p>
        <p>主题目录修订：{{ insights.data.topicCatalogRevision }}</p>
        <div role="region" aria-label="健康评分">
          <h3>维护健康评分</h3>
          <p v-if="insights.data.score.status === 'AVAILABLE'">
            评分：<strong>{{ insights.data.score.value?.toFixed(1) }} / 100</strong>
          </p>
          <p v-else>当前没有可评估信号，暂不生成评分。</p>
          <p v-if="insights.data.score.applicabilityCoverage">
            适用期覆盖：{{ coverageLabels[insights.data.score.applicabilityCoverage] }}
          </p>
          <p v-else>当前没有活动文档可用于适用期覆盖评估。</p>
          <p class="muted">{{ insights.data.score.explanation }} 覆盖等级不显示精确比例或隐藏资料数量。</p>
        </div>
        <div role="region" aria-label="高频主题">
          <h3>近期高频主题</h3>
          <p class="muted">仅统计明确绑定当前空间且至少有三位不同提问者的问题；不展示问题原文或提问者。</p>
          <p v-if="!insights.data.topics.length">暂无达到展示门槛的主题；这不表示不存在知识需求。</p>
          <ul v-else class="health-topics">
            <li v-for="topic in insights.data.topics" :key="topic.topicId">
              <strong>{{ topic.name }}</strong><span v-if="!topic.enabled">（已停用）</span>
              <span>· {{ topic.questionCount }} 个问题 · {{ topic.openQuestionCount }} 个未结束</span>
            </li>
          </ul>
        </div>
      </template>
    </section>
    <section class="panel" aria-label="可能相关资料扫描">
      <div class="toolbar"><h2>可能相关资料</h2><ElButton :disabled="scan.loading || scan.starting" @click="scan.refresh">刷新扫描状态</ElButton></div>
      <p class="muted">扫描为管理员显式启动的异步操作。候选仅表示固定版本可能相关，必须人工核对；系统不会自动替换版本或改变文档。</p>
      <ElButton v-if="access.has(perm.healthScan)" :disabled="!scan.canStart || scan.loading || scan.starting"
        :loading="scan.starting" @click="scan.launch">显式启动扫描</ElButton>
      <p v-else class="muted">当前身份没有独立的健康扫描权限；仍可读取本空间已发布的扫描状态和可读候选。</p>
      <p v-if="scan.loading && !scan.overview" role="status">正在读取扫描状态与可读候选…</p>
      <KbAlert v-if="scan.error" type="warning" :title="scan.error"><template #action>
        <ElButton @click="scan.retry">重试扫描状态</ElButton>
      </template></KbAlert>
      <template v-else-if="scan.overview">
        <p v-if="scan.overview.latestAttempt">最近尝试：{{ scanStatusLabels[scan.overview.latestAttempt.status] }} · 受理时间 {{ scan.overview.latestAttempt.acceptedAt }}</p>
        <p v-else>本空间尚未发起过扫描。</p>
        <p v-if="scan.overview.latestAttempt?.status === 'FAILED' && scan.overview.latestSuccessfulScan">最近一次尝试未完成；此前的最近成功结果仍保留。</p>
        <p v-else-if="scan.overview.latestAttempt?.status === 'FAILED'">最近一次尝试未完成，尚无成功结果。</p>
        <p v-if="scan.overview.latestAttempt?.status === 'CANCELLED' && scan.overview.latestSuccessfulScan">最近一次扫描已取消；此前的最近成功结果仍保留。</p>
        <p v-else-if="scan.overview.latestAttempt?.status === 'CANCELLED'">最近一次扫描已取消，尚无成功结果。</p>
        <p v-if="scan.overview.latestSuccessfulScan">最近成功结果：{{ scan.overview.latestSuccessfulScan.completedAt }}</p>
        <p v-else>本空间尚无完整成功结果，失败或运行中的尝试不会显示为空候选。</p>
        <p v-if="scan.loading && !scan.candidates" role="status">正在读取最近成功结果中的可读候选…</p>
        <KbAlert v-if="scan.startError" type="warning" :title="scan.startError" />
        <KbAlert v-if="scan.candidatesError" type="warning" :title="scan.candidatesError"><template #action>
          <ElButton @click="scan.retry">重试候选读取</ElButton>
        </template></KbAlert>
        <template v-else-if="scan.candidates?.available">
          <p v-if="!scan.candidates.candidates.length">当前没有可显示的候选；不可读候选不会占位或显示数量。</p>
          <ul v-else class="health-candidates">
            <li v-for="candidate in scan.candidates.candidates" :key="`${candidate.leftDocumentId}:${candidate.leftVersionId}:${candidate.rightDocumentId}:${candidate.rightVersionId}`">
              <p><strong>{{ candidate.leftTitle }}</strong>（文档 {{ candidate.leftDocumentId }}，固定版本 {{ candidate.leftVersionId }}）</p>
              <p>可能与 <strong>{{ candidate.rightTitle }}</strong>（文档 {{ candidate.rightDocumentId }}，固定版本 {{ candidate.rightVersionId }}）相关。</p>
               <p v-if="candidate.stale" class="muted">至少一个固定版本已不是当前发布版本；该过期候选不能发起逐对检查，请重新扫描当前版本。</p>
               <ElButton v-else @click="openConflictCheck(candidate)">按固定版本预填逐对检查</ElButton>
            </li>
          </ul>
        </template>
      </template>
    </section>
    <p v-if="query.loading" role="status">正在读取健康诊断…</p>
    <KbAlert v-else-if="query.error" type="warning" :title="query.error"><template #action>
      <ElButton v-if="query.reason !== 'SPACE_ARCHIVED'" @click="query.retry">{{ query.reason === 'RADAR_DATE_CHANGED' ? '从首页重新查询' : '重试读取' }}</ElButton>
    </template></KbAlert>
    <template v-else-if="query.data">
      <section class="panel" aria-label="维护信号数量">
        <p>统计时间：{{ query.data.asOf }} · 业务日期：{{ query.data.asOfDate }}（{{ query.data.dayTimeZone }}）</p>
        <p>受影响文档：<strong>{{ query.data.affectedDocumentCount }}</strong>。按文档去重，各类数量不可直接相加。</p>
        <div class="health-counts"><button v-for="(signal, index) in healthSignals" :key="signal" type="button" class="health-count" @click="query.select(signal)">
          <span>{{ healthLabels[signal] }}</span><strong>{{ query.data.counts[healthCountKeys[index]] }}</strong>
          <small>{{ index < 4 ? '空间内活动文档' : '当前可读的当前发布版本' }}</small>
        </button></div>
        <p class="muted">复审逾期表示需要重新确认准确性；适用期届满表示版本声明的截止日已过。零信号不代表所有内容均准确或仍然适用。</p>
      </section>
      <section class="panel" aria-label="维护文档清单">
        <h2>需要维护的资料</h2><p>每页最多20份文档，翻页重新读取当前事实。处理后返回或刷新可查看最新结果。</p>
        <p v-if="!query.data.items.length">{{ emptyMessage }}</p>
        <article v-for="item in query.data.items" :key="item.documentId" class="health-item">
          <h3>文档 {{ item.documentId }}</h3>
          <ElTag v-for="signal in item.signals" :key="signal">{{ healthLabels[signal] }}</ElTag>
          <p>责任人：{{ item.stewardship.responsible?.displayName ?? '未指定' }} · 复审到期：{{ item.stewardship.dueDate ?? '未设置' }}</p>
          <p v-if="item.applicability">固定版本 {{ item.applicability.versionId }} · 生效日：{{ item.applicability.effectiveFrom ?? '未声明' }} · 截止日：{{ item.applicability.effectiveUntil }}</p>
          <RouterLink :to="`/admin/documents/${item.documentId}`">管理责任人与复审</RouterLink>
          <template v-if="item.applicability">
            <ElButton @click="preview = `/api/documents/${item.documentId}/versions/${item.applicability.versionId}/preview`">核对此次诊断的版本</ElButton>
            <RouterLink :to="`/documents/${item.documentId}`">打开文档详情处理</RouterLink>
            <p class="muted">文档详情将重新读取当前可访问版本；复审确认由当前合格责任人完成，日期修改需要编辑资格。</p>
          </template>
        </article>
        <ElButton @click="query.refresh">返回首页</ElButton><ElButton v-if="query.data.hasMore" @click="query.next">下一页</ElButton>
      </section>
    </template>
    <VersionPreview v-if="preview && query.data" :path="preview" @close="preview = null" @denied="denied" />
  </template>
</template>

<style scoped>
.health-counts { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 12px; }
.health-count { display: grid; gap: 8px; padding: 16px; text-align: left; border: 1px solid var(--el-border-color); border-radius: 8px; background: var(--el-fill-color-blank); color: inherit; cursor: pointer; }
.health-count strong { font-size: 24px; overflow-wrap: anywhere; }
.health-count small { color: var(--el-text-color-secondary); }
.health-item { padding: 16px 0; border-top: 1px solid var(--el-border-color); }
.health-item a, .health-item .el-button, .health-item .el-tag { margin-right: 12px; }
.health-topics { padding-left: 20px; }
.health-topics li { padding: 6px 0; }
.health-candidates { padding-left: 20px; }
.health-candidates li { padding: 12px 0; border-top: 1px solid var(--el-border-color); }
.health-candidates p { margin: 6px 0; }
select { margin: 0 16px 0 8px; padding: 6px; }
</style>
