import { beforeEach, expect, it, vi } from 'vitest';
import { defineComponent, h, reactive, ref } from 'vue';
import { fireEvent, screen, waitFor } from '@testing-library/vue';
import { flushPromises } from '@vue/test-utils';
import type { Session } from '../session';
import { mountRouter } from '../test/app';
import { impactApi } from './impactApi';
import { CardError } from './protocol';
import type { ImpactDocumentPage, ImpactHistory, ImpactItem, ImpactPage, ImpactSource, ImpactTask, ImpactTaskPage } from './impactProtocol';
import ImpactList from './ImpactList.vue';
import TaskPage from '../pages/AnswerCardImpactTaskPage.vue';

const identity = reactive({ phase: 'ready', epoch: 1 });
const accessState = reactive({ canManageSpace: false, write: true, review: true });
const mockSession = { getSnapshot: () => identity, send: vi.fn() } as unknown as Session;
vi.mock('../SessionProvider', () => ({ useSession: () => ({ state: identity, session: mockSession }) }));
vi.mock('../admin/access', async original => ({ ...await original<typeof import('../admin/access')>(), useAdminAccess: () => ({
  canManageSpace: () => accessState.canManageSpace, has: (code: string) => code === 'answer:card:write' ? accessState.write : accessState.review,
}) }));
vi.mock('../office/VersionPreview.vue', () => ({ default: { props: ['path'], template: '<output>{{ path }}</output>' } }));
const source: ImpactSource = { documentId: '3', title: '制度', originalVersionId: '4', originalVersionNo: '1', targetVersionId: '5', targetVersionNo: '2',
  originalApplicabilityVersion: '0', targetApplicabilityVersion: '1', changeCount: 1, firstImpactAt: '2026-11-01T00:00:00Z', lastImpactAt: '2026-11-02T00:00:00Z', initialized: true, changeTypes: ['INITIALIZATION'],
  originalDates: { effectiveFrom: null, untilKind: 'UNDECLARED', effectiveUntil: null }, targetDates: { effectiveFrom: null, untilKind: 'UNDECLARED', effectiveUntil: null } };
const firstImpactAt = source.firstImpactAt!, lastImpactAt = source.lastImpactAt!;
const item: ImpactItem = { taskId: '9', cardId: '7', spaceId: '2', question: '工作日津贴', status: 'PENDING', originalRevisionId: '8', changeCount: 1,
  firstImpactAt, lastImpactAt, initialized: true, matchedChangeTypes: [], sources: [source] };
const page = (items: ImpactItem[], cursor: string | null = null, more = false): ImpactPage<ImpactItem> => ({ items, hasMore: more, nextCursor: cursor, asOfDate: '2026-11-03' });
const task: ImpactTask = { taskId: item.taskId, cardId: item.cardId, spaceId: item.spaceId, question: item.question, status: item.status, originalRevisionId: item.originalRevisionId,
  createdAt: firstImpactAt, initialized: item.initialized, blocker: null, completedRevisionId: null, completedRoundNo: null, completedAt: null,
  reviewSourceChanged: false, responsible: { userId: '7', displayName: '责任人' }, completedAvailability: null, sources: item.sources };
beforeEach(() => {
  vi.restoreAllMocks();
  identity.phase = 'ready'; identity.epoch = 1;
  accessState.canManageSpace = false; accessState.write = true; accessState.review = true;
  vi.mocked(mockSession.send).mockReset();
  vi.mocked(mockSession.send).mockResolvedValue(new Response(JSON.stringify({ code: 200,
    data: { items: [], nextCursor: null, asOfDate: '2026-11-03' } }), { headers: { 'Content-Type': 'application/json' } }));
  vi.spyOn(impactApi, 'mine').mockResolvedValue(page([item], 'next', true));
  vi.spyOn(impactApi, 'documents').mockResolvedValue({ ...page([{ ...item, matchedChangeTypes: ['INITIALIZATION'] }]), documentId: '3', versionId: '5', coverage: 'PENDING', statusCounts: { PENDING: '1', EDITING: '0', IN_REVIEW: '0', BLOCKED: '0', COMPLETED: '0' } });
  vi.spyOn(impactApi, 'task').mockResolvedValue(task);
  vi.spyOn(impactApi, 'changes').mockResolvedValue({ ...page([]), taskId: '9', items: [{ changeId: '11', documentId: '3', changeType: 'INITIALIZATION', eventAt: lastImpactAt,
    recordedAt: lastImpactAt, baseVersionId: '4', targetVersionId: '5', baseApplicabilityVersion: '0', targetApplicabilityVersion: '1', initialized: true }] });
  vi.spyOn(impactApi, 'history').mockResolvedValue({ ...page([]), taskId: '9', items: [{ historyId: '12', type: 'CREATED', occurredAt: task.createdAt, recordedAt: task.createdAt, summary: '初始化补建', revisionId: null, roundNo: null }] });
});

it('本人清单按条件重新读取、展示多来源次数与初始化标记并分页', async () => {
  mountRouter(() => h(ImpactList), { path: '/answer-cards/impacts' });
  await screen.findByText('工作日津贴');
  expect(impactApi.mine).toHaveBeenCalledWith(mockSession, null, null, null, expect.any(AbortSignal));
  expect(screen.getByText(/1 次影响/)).toBeTruthy(); expect(screen.getByText(/历史初始化/)).toBeTruthy();
  vi.mocked(impactApi.mine).mockResolvedValueOnce(page([{ ...item, status: 'BLOCKED' }], 'next', true))
    .mockResolvedValueOnce(page([{ ...item, status: 'BLOCKED', taskId: '8', cardId: '6', question: '另一受阻事项' }]));
  await fireEvent.update(screen.getByLabelText('处理状态'), 'BLOCKED'); await waitFor(() => expect(impactApi.mine).toHaveBeenLastCalledWith(mockSession, null, 'BLOCKED', null, expect.any(AbortSignal)));
  await fireEvent.click(screen.getByRole('button', { name: '下一页' }));
  await waitFor(() => expect(impactApi.mine).toHaveBeenLastCalledWith(mockSession, null, 'BLOCKED', 'next', expect.any(AbortSignal)));
  await screen.findByText('另一受阻事项');
  expect(screen.getByText('工作日津贴')).toBeTruthy();
  expect(screen.queryByRole('button', { name: '下一页' })).toBeNull();
});

it('本人清单续页重复返回旧待办时清空结果并提示协议异常', async () => {
  mountRouter(() => h(ImpactList), { path: '/answer-cards/impacts' });
  await screen.findByText(item.question);
  vi.mocked(impactApi.mine).mockResolvedValueOnce(page([item]));
  await fireEvent.click(screen.getByRole('button', { name: '下一页' }));
  await screen.findByText(/变更影响响应与请求不符/);
  expect(screen.queryByText(item.question)).toBeNull();
  expect(screen.queryByRole('button', { name: '下一页' })).toBeNull();
});

it('文档反查切到已完成时从首页读取，按原待办打开并使用服务端状态计数', async () => {
  const counts = { PENDING: '2', EDITING: '0', IN_REVIEW: '0', BLOCKED: '0', COMPLETED: '1' };
  const doc = { documentId: '3', versionId: '5', coverage: 'COMPLETE' as const, statusCounts: counts };
  const hit = { ...item, matchedChangeTypes: ['INITIALIZATION'] as ImpactItem['matchedChangeTypes'] };
  vi.mocked(impactApi.documents).mockResolvedValueOnce({ ...doc, ...page([hit], 'more', true) })
    .mockResolvedValueOnce({ ...doc, ...page([{ ...hit, taskId: '8', cardId: '6', question: '续页问题' }]) })
    .mockResolvedValueOnce({ ...doc, ...page([{ ...hit, status: 'COMPLETED', taskId: '7', question: '旧修订问题' }]) });
  mountRouter(() => h(ImpactList, { documentId: '3', versionId: '5', initialStatus: 'PENDING' }), { path: '/documents/3' });
  await fireEvent.click(await screen.findByRole('button', { name: '下一页' }));
  await screen.findByText('续页问题');
  await fireEvent.update(screen.getByLabelText('变更影响状态'), 'COMPLETED');
  expect((await screen.findByRole('link', { name: '旧修订问题' })).getAttribute('href')).toBe('/answer-cards/impacts/7');
  expect(screen.queryByText('续页问题')).toBeNull();
  expect(screen.getByText('已完成 1')).toBeTruthy();
  expect(impactApi.documents).toHaveBeenLastCalledWith(mockSession, '3', '5', 'COMPLETED', null, expect.any(AbortSignal));
});

it('文档版本影响查询按选定目标隔离，身份代次改变清除旧问题', async () => {
  const view = mountRouter(() => h(ImpactList, { documentId: '3', versionId: '5' }), { path: '/documents/3' });
  await screen.findByText('工作日津贴');
  expect(impactApi.documents).toHaveBeenCalledWith(mockSession, '3', '5', null, null, expect.any(AbortSignal));
  expect(screen.getByText('所选版本命中：历史初始化')).toBeTruthy();
  identity.phase = 'anonymous'; identity.epoch++;
  await flushPromises();
  expect(screen.queryByText('工作日津贴')).toBeNull();
  view.unmount();
});

it('固定待办页面呈现来源、实际历史、固定对比入口且不预取正文', async () => {
  const view = mountRouter(() => h(TaskPage), { path: '/answer-cards/impacts/9' });
  await screen.findByText('工作日津贴'); await screen.findByText('初始化补建');
  expect(impactApi.task).toHaveBeenCalledWith(mockSession, '9', expect.any(AbortSignal));
  expect(screen.getByRole('link', { name: /固定版本对比/ }).getAttribute('href')).toContain('/documents/3/compare/4/5');
  expect(screen.queryByText(/工作答案正文/)).toBeNull();
  expect(screen.queryByRole('link', { name: '空间责任人管理' })).toBeNull();
  expect(screen.getByText(/当前责任人：责任人（7）/)).toBeTruthy();
  await fireEvent.click(screen.getByRole('button', { name: '查看原依据 v1' }));
  await screen.findByText('/api/documents/3/versions/4/preview');
  await fireEvent.click(screen.getByRole('button', { name: '查看核对目标 v2' }));
  await screen.findByText('/api/documents/3/versions/5/preview');
  view.unmount();
});

it('适用期变更只在展开后按原绑定版本读取授权历史', async () => {
  const dateSource: ImpactSource = { ...source, targetVersionId: source.originalVersionId,
    targetVersionNo: source.originalVersionNo, originalApplicabilityVersion: '3', targetApplicabilityVersion: '5', changeTypes: ['APPLICABILITY'], initialized: false, changeCount: 2,
    originalDates: { effectiveFrom: '2026-01-01', untilKind: 'DATE', effectiveUntil: '2027-12-31' },
    targetDates: { effectiveFrom: '2026-01-01', untilKind: 'DATE', effectiveUntil: '2027-12-31' } };
  vi.mocked(impactApi.task).mockResolvedValue({ ...task, initialized: false, sources: [dateSource] });
  vi.mocked(impactApi.changes).mockResolvedValue({ ...page([]), taskId: '9', items: [{ changeId: '14', documentId: '3',
    changeType: 'APPLICABILITY', eventAt: lastImpactAt, recordedAt: lastImpactAt, baseVersionId: null,
    targetVersionId: '4', baseApplicabilityVersion: '4', targetApplicabilityVersion: '5', initialized: false }] });
  vi.mocked(mockSession.send).mockResolvedValue(new Response(JSON.stringify({ code: 200, data: {
    items: [{ id: '13', documentId: '3', versionId: '4', changedAt: lastImpactAt,
      beforeEffectiveFrom: null, beforeUntilKind: 'UNDECLARED', beforeEffectiveUntil: null,
      afterEffectiveFrom: null, afterUntilKind: 'DATE', afterEffectiveUntil: '2027-01-01',
      visibleToReaders: true, reason: '范围更正' }], nextCursor: null, asOfDate: '2026-11-03',
  } }), { headers: { 'Content-Type': 'application/json' } }));
  const view = mountRouter(() => h(TaskPage), { path: '/answer-cards/impacts/9' });

  await screen.findByText(/同一文件版本的日期更正/);
  expect(screen.getByText(/原日期声明：.*2026-01-01.*2027-12-31/)).toBeTruthy();
  expect(screen.getByText(/目标日期声明：.*2026-01-01.*2027-12-31/)).toBeTruthy();
  expect(screen.queryByRole('link', { name: /对比/ })).toBeNull();
  expect(mockSession.send).not.toHaveBeenCalled();
  await fireEvent.click(screen.getByRole('button', { name: '查看适用期修改历史' }));
  await screen.findByText(/原因：范围更正/);
  expect(mockSession.send).toHaveBeenCalledWith('/api/documents/3/versions/4/applicability/history?',
    expect.objectContaining({ signal: expect.any(AbortSignal) }));
  expect(screen.getByText(/适用期修订 4 → 5/)).toBeTruthy();
  view.unmount();
});

it('合并待办固定保留原 V1 并可指定 V3 对比，不改指到后续版本', async () => {
  const v3 = { ...source, targetVersionId: '6', targetVersionNo: '3', changeCount: 2, initialized: false,
    changeTypes: ['PUBLICATION'] as ImpactSource['changeTypes'] };
  vi.mocked(impactApi.task).mockResolvedValue({ ...task, initialized: false, sources: [v3] });
  vi.mocked(impactApi.changes).mockResolvedValue({ ...page([]), taskId: '9', items: [
    { changeId: '14', documentId: '3', changeType: 'PUBLICATION', eventAt: lastImpactAt, recordedAt: lastImpactAt,
      baseVersionId: '4', targetVersionId: '5', baseApplicabilityVersion: '0', targetApplicabilityVersion: '0', initialized: false },
    { changeId: '15', documentId: '3', changeType: 'PUBLICATION', eventAt: lastImpactAt, recordedAt: lastImpactAt,
      baseVersionId: '4', targetVersionId: '6', baseApplicabilityVersion: '0', targetApplicabilityVersion: '0', initialized: false },
  ] });
  const view = mountRouter(() => h(TaskPage), { path: '/answer-cards/impacts/9' });

  await screen.findByText(/原依据 v1 · 原适用期修订 0/);
  expect(screen.getByRole('link', { name: '固定版本对比 v1 → v3' }).getAttribute('href'))
    .toContain('/documents/3/compare/4/6');
  expect(screen.getAllByRole('link', { name: '对比本次变更' })[0]!.getAttribute('href')).toContain('/documents/3/compare/4/5');
  expect(impactApi.task).toHaveBeenCalledWith(mockSession, '9', expect.any(AbortSignal));
  view.unmount();
});

it('冻结轮次依据失效时提示重新核对并保留原工作区入口', async () => {
  vi.mocked(impactApi.task).mockResolvedValue({ ...task, status: 'IN_REVIEW', reviewSourceChanged: true });
  const view = mountRouter(() => h(TaskPage), { path: '/answer-cards/impacts/9' });
  await screen.findByText(/待审依据已变化/);
  expect(screen.getByRole('link', { name: /打开原卡片工作区/ }).getAttribute('href')).toBe('/answer-cards/7/workspace');
  expect(screen.queryByRole('button', { name: /批准/ })).toBeNull();
  view.unmount();
});

it('旧通知打开已结案的固定待办时保留原目标，不跳到同卡新待办', async () => {
  vi.mocked(impactApi.task).mockResolvedValue({ ...task, status: 'COMPLETED', completedRevisionId: '10',
    completedRoundNo: '3', completedAt: lastImpactAt, completedAvailability: 'NOT_YET_EFFECTIVE' });
  const view = mountRouter(() => h(TaskPage), { path: '/answer-cards/impacts/9' });

  await screen.findByText(/已由修订 10、审核轮次 3/);
  expect(screen.getByText(/批准修订当前状态：尚未生效/)).toBeTruthy();
  expect(screen.getByText(/结案责任人：责任人/)).toBeTruthy();
  expect(view.router.currentRoute.value.path).toBe('/answer-cards/impacts/9');
  expect(impactApi.mine).not.toHaveBeenCalled();
  expect(impactApi.task).toHaveBeenCalledWith(mockSession, '9', expect.any(AbortSignal));
  view.unmount();
});

it('受阻待办保留原工作区入口，空间管理入口只在当前用户确有管理资格时出现', async () => {
  vi.mocked(impactApi.task).mockResolvedValue({ ...task, status: 'BLOCKED', blocker: 'NEEDS_REASSIGN' });
  accessState.canManageSpace = true;
  const view = mountRouter(() => h(TaskPage), { path: '/answer-cards/impacts/9' });

  await screen.findByText('处理受阻：NEEDS_REASSIGN');
  expect(screen.getByRole('link', { name: /打开原卡片工作区/ }).getAttribute('href')).toBe('/answer-cards/7/workspace');
  expect(screen.getByRole('link', { name: '空间责任人管理' }).getAttribute('href')).toBe('/answer-cards/management/2');
  expect(screen.queryByRole('button', { name: /批准/ })).toBeNull();
  view.unmount();
});

it.each([403, 404])('原待办当前失权或不可见（%s）时清除内容且不回退到其他待办', async status => {
  vi.mocked(impactApi.task).mockRejectedValue(new CardError(status));
  const view = mountRouter(() => h(TaskPage), { path: '/answer-cards/impacts/9' });

  expect(await screen.findByText('此待办不存在或当前不可访问。')).toBeTruthy();
  expect(screen.queryByText('工作日津贴')).toBeNull();
  expect(view.router.currentRoute.value.path).toBe('/answer-cards/impacts/9');
  expect(impactApi.mine).not.toHaveBeenCalled();
  expect(impactApi.changes).not.toHaveBeenCalled();
  expect(impactApi.history).not.toHaveBeenCalled();
  view.unmount();
});

it('离开固定目标后丢弃迟到详情和历史', async () => {
  let resolve!: (value: ImpactTask) => void;
  vi.mocked(impactApi.task).mockReturnValueOnce(new Promise<ImpactTask>(done => { resolve = done; }));
  const view = mountRouter(() => h(TaskPage), { path: '/answer-cards/impacts/9' });
  await waitFor(() => expect(impactApi.task).toHaveBeenCalled());
  await view.router.push('/answer-cards/impacts'); await flushPromises(); resolve(task); await flushPromises();
  expect(screen.queryByText('工作日津贴')).toBeNull(); view.unmount();
});

it('仅审核者可查看固定待办；确认失权后立即清空内容', async () => {
  accessState.write = false;
  mountRouter(() => h(TaskPage), { path: '/answer-cards/impacts/9' });
  await screen.findByText('工作日津贴');
  expect(screen.queryByRole('link', { name: /本人变更复核/ })).toBeNull();
  accessState.review = false; await flushPromises();
  expect(screen.queryByText('工作日津贴')).toBeNull();
  expect(impactApi.task).toHaveBeenCalledOnce();
});

it('从文档打开前失权，仅重查原版本与原筛选的列表和数量', async () => {
  vi.mocked(impactApi.task).mockRejectedValueOnce(new CardError(404));
  vi.mocked(impactApi.documents).mockResolvedValueOnce({ ...page([]), documentId: '3', versionId: '5', coverage: 'COMPLETE',
    statusCounts: { PENDING: '0', EDITING: '0', IN_REVIEW: '0', BLOCKED: '0', COMPLETED: '0' } });
  mountRouter(() => h(TaskPage), { path: '/answer-cards/impacts/9', state: {
    impactOrigin: { taskId: '9', epoch: 1, documentId: '3', versionId: '5', status: 'BLOCKED' },
  } });
  await screen.findByText('此待办不存在或当前不可访问。');
  await screen.findByText('当前条件下暂无可见影响。');
  expect(impactApi.documents).toHaveBeenCalledWith(mockSession, '3', '5', 'BLOCKED', null, expect.any(AbortSignal));
  expect(screen.getByText('处理受阻 0')).toBeTruthy();
  expect(screen.queryByText(item.question)).toBeNull();
});

it('刷新确认撤权后，迟到的处理历史续页不能恢复标题或入口', async () => {
  let finish!: (v: ImpactTaskPage<ImpactHistory>) => void;
  const entry = { historyId: '16', type: 'CREATED', occurredAt: firstImpactAt, recordedAt: firstImpactAt,
    summary: '首次建立', revisionId: null, roundNo: null };
  vi.mocked(impactApi.history).mockResolvedValueOnce({ ...page([], 'old', true), taskId: '9', items: [entry] })
    .mockReturnValueOnce(new Promise(done => { finish = done; }));
  mountRouter(() => h(TaskPage), { path: '/answer-cards/impacts/9' });
  await fireEvent.click(await screen.findByRole('button', { name: '下一页处理历史' }));
  vi.mocked(impactApi.task).mockRejectedValueOnce(new CardError(404));
  await fireEvent.click(screen.getByRole('button', { name: '重新读取固定待办' }));
  await screen.findByText('此待办不存在或当前不可访问。');
  expect(vi.mocked(impactApi.history).mock.calls[1]?.[3].aborted).toBe(true);
  finish({ ...page([]), taskId: '9', items: [{ ...entry, historyId: '15', summary: '迟到的处理记录' }] });
  await flushPromises();
  expect(screen.queryByText(/工作日津贴|首次建立|迟到的处理记录|打开原卡片工作区/)).toBeNull();
});

it('换号后清除固定待办和历史，并丢弃旧身份的迟到历史页', async () => {
  let resolveOld!: (value: ImpactTaskPage<ImpactHistory>) => void;
  vi.mocked(impactApi.history).mockReturnValueOnce(new Promise<ImpactTaskPage<ImpactHistory>>(done => { resolveOld = done; }))
    .mockResolvedValueOnce({ ...page([]), taskId: '9', items: [] });
  const view = mountRouter(() => h(TaskPage), { path: '/answer-cards/impacts/9' });

  await screen.findByText('工作日津贴');
  await waitFor(() => expect(impactApi.history).toHaveBeenCalledTimes(1));
  identity.epoch++;
  await waitFor(() => expect(impactApi.history).toHaveBeenCalledTimes(2));
  resolveOld({ ...page([]), taskId: '9', items: [{ historyId: '19', type: 'DRAFT', occurredAt: lastImpactAt,
    recordedAt: lastImpactAt, summary: '旧身份迟到的私有历史', revisionId: null, roundNo: null }] });
  await flushPromises();

  expect(screen.getByText('工作日津贴')).toBeTruthy();
  expect(screen.queryByText('旧身份迟到的私有历史')).toBeNull();
  const persisted = [localStorage, sessionStorage].flatMap(storage => Object.keys(storage)
    .map(key => `${key}:${storage.getItem(key)}`)).join('\n');
  expect(persisted).not.toContain('旧身份迟到的私有历史');
  expect(persisted).not.toContain('工作日津贴');
  view.unmount();
});

it('影响读取故障提示结果未知，不显示零影响', async () => {
  vi.mocked(impactApi.documents).mockRejectedValueOnce(new CardError(503));
  const view = mountRouter(() => h(ImpactList, { documentId: '3', versionId: '5' }), { path: '/documents/3' });

  await screen.findByText(/标准答案功能暂不可用/);
  expect(view.container.textContent).not.toContain('当前条件下暂无可见影响');
  view.unmount();
});

it('切换固定文档版本后丢弃旧影响列表的迟到响应', async () => {
  let resolveOld!: (value: ImpactDocumentPage) => void;
  vi.mocked(impactApi.documents).mockReturnValueOnce(new Promise<ImpactDocumentPage>(done => { resolveOld = done; }))
    .mockResolvedValueOnce({ ...page([{ ...item, question: '新版本影响问题' }]), documentId: '3', versionId: '6',
      coverage: 'COMPLETE', statusCounts: { PENDING: '1', EDITING: '0', IN_REVIEW: '0', BLOCKED: '0', COMPLETED: '0' } });
  const versionId = ref('5');
  const Wrapper = defineComponent({ setup: () => () => h(ImpactList, { documentId: '3', versionId: versionId.value }) });
  const view = mountRouter(() => h(Wrapper), { path: '/documents/3' });
  await waitFor(() => expect(impactApi.documents).toHaveBeenCalledTimes(1));
  versionId.value = '6'; await flushPromises();
  await waitFor(() => expect(view.container.textContent).toContain('新版本影响问题'));
  resolveOld({ ...page([{ ...item, question: '旧版本迟到问题' }]), documentId: '3', versionId: '5',
    coverage: 'COMPLETE', statusCounts: { PENDING: '1', EDITING: '0', IN_REVIEW: '0', BLOCKED: '0', COMPLETED: '0' } });
  await flushPromises();

  expect(view.container.textContent).toContain('新版本影响问题');
  expect(view.container.textContent).not.toContain('旧版本迟到问题');
  expect(impactApi.documents).toHaveBeenCalledTimes(2);
  view.unmount();
});
