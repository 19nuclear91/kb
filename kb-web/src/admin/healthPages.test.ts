import { h as node, reactive } from 'vue';
import { fireEvent, screen } from '@testing-library/vue';
import { flushPromises } from '@vue/test-utils';
import { beforeEach, expect, it, vi } from 'vitest';
import { mountRouter } from '../test/app';
import { healthFixture, healthInsightsFixture } from '../test/healthFixtures';
import type { useHealthQuery } from './healthQuery';
import type { HealthScanCandidates, HealthScanOverview } from './healthScanApi';

let query: ReturnType<typeof useHealthQuery>;
let insights: { loading: boolean; data?: ReturnType<typeof healthInsightsFixture>; error?: string; reason?: string;
  retry: ReturnType<typeof vi.fn>; refresh: ReturnType<typeof vi.fn> };
let scan: { loading: boolean; starting: boolean; canStart: boolean; overview?: HealthScanOverview;
  candidates?: HealthScanCandidates; error?: string; candidatesError?: string; startError?: string;
  retry: ReturnType<typeof vi.fn>; refresh: ReturnType<typeof vi.fn>; launch: ReturnType<typeof vi.fn> };
const state = reactive({ allowed: true, scanAllowed: true, spaceStatus: 'ready' });
vi.mock('./healthQuery', () => ({ useHealthQuery: () => query }));
vi.mock('./healthInsightsQuery', () => ({ useHealthInsightsQuery: () => insights }));
vi.mock('./healthScanQuery', () => ({ useHealthScanQuery: () => scan }));
vi.mock('../SessionProvider', () => ({ useSession: () => ({ state: { phase: 'ready', epoch: 1 }, session: {} }) }));
vi.mock('./access', async original => ({ ...await original<typeof import('./access')>(), useAdminAccess: () => ({
  status: 'ready', has: (permission: string) => permission === 'knowledge:health:scan' ? state.scanAllowed : state.allowed,
  get spaceStatus() { return state.spaceStatus; }, check: vi.fn(),
  spaces: [{ spaceId: '2', name: '当前空间', manageable: true, archived: false }, { spaceId: '3', name: '另一个空间', manageable: true, archived: false },
    { spaceId: '4', name: '只读空间', manageable: false, archived: false }, { spaceId: '5', name: '归档空间', manageable: true, archived: true }],
}) }));
vi.mock('../office/VersionPreview.vue', () => ({ default: { props: ['path'], emits: ['denied', 'close'], template: '<section aria-label="固定预览">{{ path }}<button @click="$emit(\'denied\')">模拟撤权</button></section>' } }));
import KnowledgeHealthPage from './KnowledgeHealthPage.vue';
beforeEach(() => {
  state.allowed = true; state.scanAllowed = true; state.spaceStatus = 'ready';
  query = reactive({ loading: false, data: healthFixture(), filter: 'ALL', revision: 1, enabled: true,
    select: vi.fn(), retry: vi.fn(), refresh: vi.fn(), next: vi.fn(), previewDenied: vi.fn() });
  insights = reactive({ loading: false, data: healthInsightsFixture(), retry: vi.fn(), refresh: vi.fn() });
  scan = reactive({ loading: false, starting: false, canStart: true, retry: vi.fn(), refresh: vi.fn(), launch: vi.fn() });
});
const show = () => mountRouter(() => node(KnowledgeHealthPage), { path: '/admin/spaces/2/health-radar', routes: [{ path: '/admin/spaces/:spaceId/health-radar', component: KnowledgeHealthPage }, { path: '/:pathMatch(.*)*', component: { template: '<div />' } }] });
it('显示精确数量与ID并集、范围说明和原处理入口', async () => {
  show(); expect(screen.getByText('文档 9223372036854775807')).toBeTruthy();
  expect(screen.getByText(/各类数量不可直接相加/)).toBeTruthy();
  expect(screen.getByRole('link', { name: '管理责任人与复审' }).getAttribute('href')).toBe('/admin/documents/9223372036854775807');
  expect(screen.getByRole('link', { name: '打开文档详情处理' }).getAttribute('href')).toBe('/documents/9223372036854775807');
  expect(screen.queryByRole('option', { name: '只读空间' })).toBeNull(); expect(screen.queryByRole('option', { name: '归档空间' })).toBeNull();
  await fireEvent.update(screen.getByLabelText('维护信号'), 'REVIEW_OVERDUE'); expect(query.select).toHaveBeenCalledWith('REVIEW_OVERDUE');
});
it('预览固定身份且拒绝后清除，不直接提交写入', async () => {
  show(); await fireEvent.click(screen.getByRole('button', { name: '核对此次诊断的版本' }));
  expect((await screen.findByRole('region', { name: '固定预览' })).textContent).toContain('/api/documents/9223372036854775807/versions/99/preview');
  await fireEvent.click(screen.getByRole('button', { name: '模拟撤权' })); expect(query.previewDenied).toHaveBeenCalledOnce();
  expect(screen.queryByRole('region', { name: '固定预览' })).toBeNull();
  expect(screen.queryByRole('button', { name: '确认准确' })).toBeNull();
});
it('错误遮蔽全部旧数据、归档不提供重试，目录失败不遮蔽已确认目标', async () => {
  state.spaceStatus = 'unavailable'; show(); expect(screen.getByText('文档 9223372036854775807')).toBeTruthy();
  expect(screen.getByRole('button', { name: '重试空间目录' })).toBeTruthy();
  query.error = '空间已归档，诊断暂停。'; query.reason = 'SPACE_ARCHIVED'; await fireEvent.click(screen.getByRole('button', { name: '刷新当前筛选' }));
  expect(screen.queryByText('文档 9223372036854775807')).toBeNull(); expect(screen.queryByRole('button', { name: '重试读取' })).toBeNull();
});
it('没有内容资格时只给管理入口，成功空页不承诺全库健康', () => {
  const item = query.data!.items[0]; item.applicability = null; item.signals = ['REVIEW_OVERDUE'];
  show(); expect(screen.queryByRole('button', { name: '核对此次诊断的版本' })).toBeNull();
  expect(screen.queryByRole('link', { name: '打开文档详情处理' })).toBeNull();
  expect(screen.getByText(/零信号不代表所有内容均准确/)).toBeTruthy();
});
it('当前页为空保留空间汇总并提供返回首页，大整数原样显示', () => {
  query.data!.items = []; query.data!.affectedDocumentCount = '9007199254740993';
  query.data!.counts.reviewOverdue = '9007199254740993'; query.data!.counts.applicabilityExpired = '0';
  show(); expect(screen.getByText(/本次翻页暂无符合条件的文档/)).toBeTruthy();
  expect(screen.getAllByText('9007199254740993')).toHaveLength(2);
  expect(screen.getByRole('button', { name: '返回首页' })).toBeTruthy();
});
it('所选类别无项目与空间无可见信号分别表达', async () => {
  query.data!.items = []; query.data!.signal = 'REVIEW_DUE_SOON'; query.filter = 'REVIEW_DUE_SOON';
  show(); expect(screen.getByText(/所选类别暂无符合条件的文档/)).toBeTruthy();
  query.data!.affectedDocumentCount = '0';
  query.data!.counts = { stewardUnassigned: '0', stewardNeedsReassign: '0', reviewOverdue: '0', reviewDueSoon: '0', applicabilityExpired: '0', applicabilityExpiringSoon: '0' };
  await fireEvent.click(screen.getByRole('button', { name: '返回首页' }));
  expect(screen.getByText(/当前诊断范围内暂无可见维护信号/)).toBeTruthy();
});
it('评分与主题独立区块展示服务端值和隐私口径', () => {
  show();
  expect(screen.getByRole('region', { name: '评分与主题洞察' })).toBeTruthy();
  expect(screen.getByRole('region', { name: '健康评分' })).toBeTruthy();
  expect(screen.getByText('87.5 / 100')).toBeTruthy();
  expect(screen.getByText(/适用期覆盖：部分覆盖/)).toBeTruthy();
  expect(screen.getByText(/主题目录修订：17/)).toBeTruthy();
  expect(screen.getByText(/主题甲/)).toBeTruthy();
  expect(screen.getByText(/5 个问题 · 2 个未结束/)).toBeTruthy();
  expect(screen.getByText(/不展示问题原文或提问者/)).toBeTruthy();
});
it('洞察失败与空评分主题空态不会覆盖基础六类雷达结果', () => {
  insights.data = undefined;
  insights.error = '洞察暂不可用';
  show();
  expect(screen.getByText('洞察暂不可用')).toBeTruthy();
  expect(screen.getByRole('region', { name: '维护信号数量' })).toBeTruthy();

  insights.error = undefined;
  insights.data = { ...healthInsightsFixture(), topics: [], score: { status: 'NO_EVALUABLE_SIGNAL', value: null,
    applicabilityCoverage: null, explanation: '当前没有可评估项。' } };
  show();
  expect(screen.getByText('当前没有可评估信号，暂不生成评分。')).toBeTruthy();
  expect(screen.getByText(/暂无达到展示门槛的主题/)).toBeTruthy();
  expect(screen.getAllByRole('region', { name: '维护信号数量' }).length).toBeGreaterThan(0);
});

it('扫描仅由显式点击发起，独立扫描权限缺失时关闭入口并显示成功固定版本候选', async () => {
  scan.overview = { spaceId: '2', latestAttempt: { scanId: '73c03dd7-a6c6-4b85-953c-9ddb48a9b34b',
    status: 'FAILED', acceptedAt: '2026-12-12T12:00:00+08:00', startedAt: '2026-12-12T12:00:01+08:00',
    finishedAt: '2026-12-12T12:00:03+08:00' },
  latestSuccessfulScan: { scanId: 'd4c1bd66-78c5-42c4-9da8-62f85fa5dd48', completedAt: '2026-12-11T12:00:00+08:00' } };
  scan.candidates = { spaceId: '2', scanId: 'd4c1bd66-78c5-42c4-9da8-62f85fa5dd48',
    completedAt: '2026-12-11T12:00:00+08:00', available: true, candidates: [{ leftDocumentId: '11', leftVersionId: '21',
      leftTitle: '旧版甲资料', rightDocumentId: '12', rightVersionId: '22', rightTitle: '乙资料', stale: true }] };
  const view = show();
  expect(scan.launch).not.toHaveBeenCalled();
  expect(screen.getByText(/最近一次尝试未完成；此前的最近成功结果仍保留/)).toBeTruthy();
  expect(screen.getByText(/旧版甲资料/)).toBeTruthy();
  expect(screen.getByText(/该过期候选不能发起逐对检查/)).toBeTruthy();
  expect(screen.queryByRole('button', { name: '按固定版本预填逐对检查' })).toBeNull();
  await fireEvent.click(screen.getByRole('button', { name: '显式启动扫描' }));
  expect(scan.launch).toHaveBeenCalledOnce();
  view.unmount();

  state.scanAllowed = false;
  show();
  expect(screen.queryByRole('button', { name: '显式启动扫描' })).toBeNull();
  expect(screen.getByText(/没有独立的健康扫描权限/)).toBeTruthy();
});

it('从候选进入逐对检查时只在导航state携带双方固定ID，不放入URL或自动提交', async () => {
  scan.overview = { spaceId: '2', latestAttempt: null, latestSuccessfulScan: {
    scanId: 'd4c1bd66-78c5-42c4-9da8-62f85fa5dd48', completedAt: '2026-12-11T12:00:00+08:00' } };
  scan.candidates = { spaceId: '2', scanId: 'd4c1bd66-78c5-42c4-9da8-62f85fa5dd48',
    completedAt: '2026-12-11T12:00:00+08:00', available: true, candidates: [{ leftDocumentId: '11', leftVersionId: '21',
      leftTitle: '甲资料', rightDocumentId: '12', rightVersionId: '22', rightTitle: '乙资料', stale: false }] };
  const view = show();

  await fireEvent.click(screen.getByRole('button', { name: '按固定版本预填逐对检查' }));
  await flushPromises();

  expect(view.router.currentRoute.value.path).toBe('/knowledge-conflicts/new');
  expect(view.router.currentRoute.value.fullPath).toBe('/knowledge-conflicts/new');
  expect(view.router.options.history.state.healthScanCandidate).toEqual({
    leftDocumentId: '11', leftVersionId: '21', rightDocumentId: '12', rightVersionId: '22',
  });
  expect(scan.launch).not.toHaveBeenCalled();
});

it('没有历史成功结果的失败尝试不会暗示旧候选仍存在', () => {
  scan.overview = { spaceId: '2', latestAttempt: { scanId: '73c03dd7-a6c6-4b85-953c-9ddb48a9b34b',
    status: 'FAILED', acceptedAt: '2026-12-12T12:00:00+08:00', startedAt: '2026-12-12T12:00:01+08:00',
    finishedAt: '2026-12-12T12:00:03+08:00' }, latestSuccessfulScan: null };
  scan.candidates = { spaceId: '2', scanId: null, completedAt: null, available: false, candidates: [] };
  const view = show();

  expect(screen.getByText('最近一次尝试未完成，尚无成功结果。')).toBeTruthy();
  expect(screen.getByText(/尚无完整成功结果/)).toBeTruthy();
  expect(screen.queryByText(/此前的最近成功结果仍保留/)).toBeNull();
  view.unmount();
});
