import { reactive, ref } from 'vue';
import { flushPromises } from '@vue/test-utils';
import { beforeEach, expect, it, vi } from 'vitest';
import { renderHook } from '../test/render';
import { deferred } from '../test/fixtures';
import { ApiError } from '../api';

const state = reactive({ epoch: 1, phase: 'ready', accessStatus: 'ready', readAllowed: true,
  scanAllowed: true, facts: 'facts', check: vi.fn() });
const session = { getSnapshot: () => ({ epoch: state.epoch }) };
vi.mock('../SessionProvider', () => ({ useSession: () => ({ session, get state() { return { epoch: state.epoch, phase: state.phase }; } }) }));
vi.mock('./access', async original => ({ ...await original<typeof import('./access')>(), useAdminAccess: () => ({
  get status() { return state.accessStatus; }, get permissionFactsKey() { return state.facts; },
  get factsKey() { return state.facts; },
  has: (permission: string) => permission === 'knowledge:health:scan' ? state.scanAllowed : state.readAllowed,
  check: (...args: unknown[]) => state.check(...args),
}) }));
vi.mock('./healthScanApi', () => ({
  healthScanOverview: vi.fn(), healthScanCandidates: vi.fn(), startHealthScan: vi.fn(),
}));
import { healthScanCandidates, healthScanOverview, startHealthScan } from './healthScanApi';
import { useHealthScanQuery } from './healthScanQuery';

const successId = 'd4c1bd66-78c5-42c4-9da8-62f85fa5dd48';
const candidate = { leftDocumentId: '11', leftVersionId: '21', leftTitle: '甲资料', rightDocumentId: '12',
  rightVersionId: '22', rightTitle: '乙资料', stale: false };
const overview = (status: 'RUNNING' | 'FAILED' = 'RUNNING') => ({ spaceId: '9',
  latestAttempt: { scanId: '73c03dd7-a6c6-4b85-953c-9ddb48a9b34b', status,
    acceptedAt: '2026-12-12T12:00:00+08:00', startedAt: '2026-12-12T12:00:01+08:00',
    finishedAt: status === 'FAILED' ? '2026-12-12T12:00:03+08:00' : null },
  latestSuccessfulScan: { scanId: successId, completedAt: '2026-12-11T12:00:00+08:00' } });
const candidates = () => ({ spaceId: '9', scanId: successId, completedAt: '2026-12-11T12:00:00+08:00',
  available: true, candidates: [candidate] });

beforeEach(() => {
  state.epoch++; state.phase = 'ready'; state.accessStatus = 'ready'; state.readAllowed = true;
  state.scanAllowed = true; state.facts = 'facts'; state.check.mockReset();
  vi.mocked(healthScanOverview).mockReset().mockResolvedValue(overview());
  vi.mocked(healthScanCandidates).mockReset().mockResolvedValue(candidates());
  vi.mocked(startHealthScan).mockReset().mockResolvedValue({ scanId: '73c03dd7-a6c6-4b85-953c-9ddb48a9b34b',
    spaceId: '9', status: 'QUEUED', acceptedAt: '2026-12-12T12:00:00+08:00', replayed: false });
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' });
});

const show = (spaceId = ref('9')) => renderHook(() => useHealthScanQuery(() => spaceId.value));

it('只读取异步状态和候选，不在进入页面时自动启动扫描', async () => {
  const hook = show();
  await flushPromises();

  expect(hook.result.current.overview?.latestAttempt?.status).toBe('RUNNING');
  expect(hook.result.current.candidates?.candidates).toHaveLength(1);
  expect(healthScanOverview).toHaveBeenCalledOnce();
  expect(healthScanCandidates).toHaveBeenCalledOnce();
  expect(startHealthScan).not.toHaveBeenCalled();
  hook.unmount();
});

it('扫描权限独立门禁；显式启动受理后刷新状态与候选', async () => {
  state.scanAllowed = false;
  const hook = show();
  await flushPromises();
  expect(hook.result.current.canStart).toBe(false);
  hook.result.current.launch();
  expect(startHealthScan).not.toHaveBeenCalled();

  state.scanAllowed = true;
  await flushPromises();
  expect(hook.result.current.canStart).toBe(true);
  hook.result.current.launch();
  await flushPromises();
  await flushPromises();
  expect(startHealthScan).toHaveBeenCalledOnce();
  expect(healthScanOverview).toHaveBeenCalledTimes(3);
  hook.unmount();
});

it('最近尝试失败时仍读取之前成功结果，不把失败替换成空候选', async () => {
  vi.mocked(healthScanOverview).mockResolvedValueOnce(overview('FAILED'));
  const hook = show();
  await flushPromises();

  expect(hook.result.current.overview?.latestAttempt?.status).toBe('FAILED');
  expect(hook.result.current.overview?.latestSuccessfulScan?.scanId).toBe(successId);
  expect(hook.result.current.candidates?.candidates).toEqual([candidate]);
  hook.unmount();
});

it('身份代次改变时中止并清除旧候选，迟到状态不回填', async () => {
  const pending = deferred<ReturnType<typeof overview>>();
  vi.mocked(healthScanOverview).mockReturnValueOnce(pending.promise);
  const space = ref('9');
  const hook = show(space);
  await flushPromises();
  const signal = vi.mocked(healthScanOverview).mock.calls[0][2];

  state.epoch++;
  state.readAllowed = false;
  await flushPromises();
  expect(signal.aborted).toBe(true);
  pending.resolve(overview());
  await flushPromises();
  expect(hook.result.current.candidates).toBeUndefined();
  hook.unmount();
});

it('资格拒绝时清除已读取候选并触发资格重核', async () => {
  vi.mocked(healthScanCandidates).mockRejectedValueOnce(new ApiError(403));
  const hook = show();
  await flushPromises();

  expect(hook.result.current.candidates).toBeUndefined();
  expect(hook.result.current.error).toBeDefined();
  expect(state.check).toHaveBeenCalledWith(true);
  hook.unmount();
});

it('切换空间时旧候选立即替换为新空间的数据', async () => {
  vi.mocked(healthScanOverview).mockResolvedValueOnce(overview()).mockResolvedValueOnce({ ...overview(), spaceId: '3' });
  vi.mocked(healthScanCandidates).mockResolvedValueOnce(candidates()).mockResolvedValueOnce({
    ...candidates(), spaceId: '3', candidates: [{ ...candidate, leftTitle: '新空间资料' }],
  });
  const space = ref('9');
  const hook = show(space);
  await flushPromises();
  expect(hook.result.current.candidates?.candidates[0]?.leftTitle).toBe('甲资料');

  space.value = '3';
  await flushPromises();

  expect(hook.result.current.candidates?.spaceId).toBe('3');
  expect(hook.result.current.candidates?.candidates[0]?.leftTitle).toBe('新空间资料');
  hook.unmount();
});

it('页面卸载会中止在途状态请求', async () => {
  const pending = deferred<ReturnType<typeof overview>>();
  vi.mocked(healthScanOverview).mockReturnValueOnce(pending.promise);
  const hook = show();
  await flushPromises();
  const signal = vi.mocked(healthScanOverview).mock.calls[0][2];

  hook.unmount();

  expect(signal.aborted).toBe(true);
  pending.resolve(overview());
  await flushPromises();
});
