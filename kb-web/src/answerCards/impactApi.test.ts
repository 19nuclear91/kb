import { expect, it, vi } from 'vitest';
import type { Session } from '../session';
import { CardError } from './protocol';
import { impactApi } from './impactApi';
import { ImpactProtocolError, impactDocuments, impactTask, impactMine, type ImpactItem, type ImpactSource } from './impactProtocol';
import { cardRouteKind } from './routes';
import { safeReturnPath } from '../navigation';

const source: ImpactSource = { documentId: '9007199254740993', title: '依据甲', originalVersionId: '9007199254740995', originalVersionNo: '1', targetVersionId: '9223372036854775807', targetVersionNo: '3',
  originalApplicabilityVersion: '0', targetApplicabilityVersion: '2', changeCount: 2, firstImpactAt: '2026-11-01T10:00:00Z', lastImpactAt: '2026-11-02T10:00:00Z', initialized: false, changeTypes: ['PUBLICATION'],
  originalDates: { effectiveFrom: null, untilKind: 'UNDECLARED', effectiveUntil: null }, targetDates: { effectiveFrom: '2026-11-02', untilKind: 'DATE', effectiveUntil: '2027-12-31' } };
const item: ImpactItem = { taskId: '9223372036854775807', cardId: '9007199254740993', spaceId: '8', question: '标准问题', status: 'PENDING', originalRevisionId: '70', changeCount: 2,
  firstImpactAt: '2026-11-01T10:00:00Z', lastImpactAt: '2026-11-02T10:00:00Z', initialized: false, matchedChangeTypes: [], sources: [source] };
const page = { items: [item], hasMore: false, nextCursor: null, asOfDate: '2026-11-03' };
const documentPage = { ...page, items: [{ ...item, matchedChangeTypes: ['PUBLICATION'] }] };
const counts = { PENDING: '1', EDITING: '0', IN_REVIEW: '0', BLOCKED: '0', COMPLETED: '0' };
const task = { taskId: item.taskId, cardId: item.cardId, spaceId: item.spaceId, question: item.question, status: item.status, originalRevisionId: item.originalRevisionId,
  createdAt: '2026-11-01T10:00:00Z', initialized: item.initialized, blocker: null, completedRevisionId: null, completedRoundNo: null, completedAt: null,
  reviewSourceChanged: false, responsible: { userId: '8', displayName: '当前责任人' }, completedAvailability: null, sources: item.sources };
const body = (data: unknown) => new Response(JSON.stringify({ code: 200, message: 'ok', data }), { headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Answer-Card-Version': '1' } });
function session(data: unknown) {
  const state = { phase: 'ready', epoch: 3 };
  const send = vi.fn(async (_path: string, _options?: RequestInit) => body(data));
  return { state, value: { getSnapshot: () => state, send } as unknown as Session, send };
}
const signal = () => new AbortController().signal;

it('严格解码固定版本影响页、精确字符串 ID、覆盖计数与合法空页', () => {
  const result = impactDocuments({ documentId: item.sources[0]!.documentId, versionId: source.targetVersionId!, coverage: 'PENDING', statusCounts: counts, ...documentPage }, source.documentId, source.targetVersionId!);
  expect(result.items[0]?.matchedChangeTypes).toEqual(['PUBLICATION']);
  expect(() => impactMine(documentPage)).toThrow();
  expect(result.items[0]?.taskId).toBe('9223372036854775807');
  expect(result.statusCounts.COMPLETED).toBe('0');
  expect(impactMine({ items: [], hasMore: false, nextCursor: null, asOfDate: '2026-11-03' }).items).toEqual([]);
  expect(() => impactDocuments({ documentId: source.documentId, versionId: '4', coverage: 'COMPLETE', statusCounts: counts, ...page }, source.documentId, '3')).toThrow();
  for (const changed of [{ ...page, total: 1 }, { ...page, items: [{ ...item, cardId: 9007199254740992 }] },
    { ...page, items: [{ ...item, status: 'ATTENTION' }] }, { ...page, items: [{ ...item, question: undefined }] },
    { ...page, asOfDate: '2026-02-30' }]) expect(() => impactMine(changed)).toThrow();
});

it('通过 /api/answer-cards/impacts 固定接口请求，拒绝 ID 错配和旧服务协议', async () => {
  const auth = session({ documentId: source.documentId, versionId: source.targetVersionId, coverage: 'COMPLETE', statusCounts: counts, ...documentPage });
  const result = await impactApi.documents(auth.value, source.documentId, source.targetVersionId!, null, null, signal());
  expect(result.items[0]?.taskId).toBe(item.taskId);
  expect(auth.send.mock.calls[0]?.[0]).toBe(`/api/answer-cards/impacts/documents/${source.documentId}/versions/${source.targetVersionId}?limit=20`);
  expect(auth.send.mock.calls[0]?.[1]).toMatchObject({ cache: 'no-store' });
  await expect(impactApi.task(session(task).value, '2', signal())).rejects.toMatchObject({ status: 503 });
  await expect(impactApi.mine(session(page).value, null, 'ATTENTION', null, signal())).rejects.toMatchObject({ status: 400 });
  await expect(impactApi.mine(session(page).value, null, null, null, signal())).resolves.toBeTruthy();
  await expect(impactApi.mine(session(page).value, null, null, null, signal())).resolves.toBeTruthy();
  const broken = session(page); broken.send.mockResolvedValueOnce(new Response(JSON.stringify({ code: 200, message: 'ok', data: page }), { headers: { 'Content-Type': 'application/json' } }));
  await expect(impactApi.mine(broken.value, null, null, null, signal())).rejects.toBeInstanceOf(CardError);
});

it('固定待办详情校验请求目标；路由接受规范正十进制管理与任务身份', () => {
  expect(impactTask(task, task.taskId).taskId).toBe(task.taskId);
  expect(() => impactTask({ ...task, taskId: '2' }, task.taskId)).toThrow();
  expect(cardRouteKind('/answer-cards/impacts')).toBe('impact-list');
  expect(cardRouteKind('/answer-cards/impacts/9223372036854775807')).toBe('impact-task');
  expect(cardRouteKind('/answer-cards/management/9007199254740993')).toBe('impact-management');
  for (const path of ['/answer-cards/impacts/01', '/answer-cards/impacts/9223372036854775808', '/answer-cards/management/0']) {
    expect(cardRouteKind(path)).toBeNull(); expect(safeReturnPath(path)).toBe('/documents');
  }
  expect(safeReturnPath('/answer-cards/impacts')).toBe('/answer-cards/impacts');
  expect(safeReturnPath('/answer-cards/impacts/9')).toBe('/answer-cards/impacts/9');
  expect(safeReturnPath('/answer-cards/management/9')).toBe('/answer-cards/management/9');
});

it('筛选、原依据、处理状态或已完成证据错配时拒绝整页', async () => {
  const doc = { ...documentPage, documentId: source.documentId, versionId: '33', coverage: 'COMPLETE', statusCounts: counts };
  await expect(impactApi.documents(session(doc).value, source.documentId, '33', 'EDITING', null, signal())).rejects.toBeInstanceOf(ImpactProtocolError);
  await expect(impactApi.mine(session(page).value, '7', null, null, signal())).rejects.toBeInstanceOf(ImpactProtocolError);
  await expect(impactApi.mine(session(page).value, '8', 'COMPLETED', null, signal())).rejects.toBeInstanceOf(ImpactProtocolError);
  expect(() => impactMine({ ...page, items: [{ ...item, status: 'COMPLETED' }] })).toThrow();
  expect(() => impactDocuments({ ...doc, statusCounts: { ...counts, PENDING: '0' } }, source.documentId, '33')).toThrow();
  for (const invalid of [{ completedAvailability: 'AVAILABLE' }, { status: 'UNKNOWN' }, { originalRevisionId: null },
    { responsible: { userId: 1, displayName: '姓名' } }, { sources: [source, source] }, { sources: [{ ...source, targetDates: null }] },
    { sources: [{ ...source, originalDates: { ...source.originalDates, untilKind: ['UNDECLARED'] } }] },
    { sources: [{ ...source, targetDates: { ...source.targetDates, effectiveUntil: '2027-02-30' } }] }]) {
    expect(() => impactTask({ ...task, ...invalid }, task.taskId)).toThrow();
  }
});

it('变化与处理历史校验固定待办、类别、日期更正修订和决定轮次', async () => {
  const history = { historyId: '11', type: 'APPROVED', occurredAt: item.firstImpactAt, recordedAt: item.lastImpactAt,
    summary: '批准', revisionId: '72', roundNo: '2' };
  const change = { changeId: '13', documentId: source.documentId, changeType: 'APPLICABILITY', eventAt: item.firstImpactAt,
    recordedAt: item.lastImpactAt, baseVersionId: null, targetVersionId: source.originalVersionId, baseApplicabilityVersion: '3',
    targetApplicabilityVersion: '4', initialized: false };
  const input = (entry: unknown, taskId = task.taskId) => session({ ...page, taskId, items: [entry] }).value;
  await expect(impactApi.history(input(history), task.taskId, null, signal())).resolves.toMatchObject({ taskId: task.taskId, items: [history] });
  await expect(impactApi.changes(input(change), task.taskId, null, signal())).resolves.toMatchObject({ taskId: task.taskId, items: [change] });
  for (const invalid of [input(history, '38'), input({ ...history, type: 'UNKNOWN' }), input({ ...history, roundNo: null })]) {
    await expect(impactApi.history(invalid, task.taskId, null, signal())).rejects.toBeInstanceOf(ImpactProtocolError);
  }
  for (const invalid of [input(change, '38'), input({ ...change, initialized: true }), input({ ...change, targetApplicabilityVersion: '5' })]) {
    await expect(impactApi.changes(invalid, task.taskId, null, signal())).rejects.toBeInstanceOf(ImpactProtocolError);
  }
});
