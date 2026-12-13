import { reactive } from 'vue';
import { flushPromises } from '@vue/test-utils';
import { beforeEach, expect, it, vi } from 'vitest';
import { renderHook } from '../test/render';
import { deferred } from '../test/fixtures';
import { healthInsightsFixture } from '../test/healthFixtures';
import { ApiError } from '../api';

const state = reactive({ epoch: 1, phase: 'ready', status: 'ready', allowed: true, facts: 'facts', check: vi.fn() });
const session = { getSnapshot: () => ({ epoch: state.epoch }) };
vi.mock('../SessionProvider', () => ({ useSession: () => ({ session, get state() { return { epoch: state.epoch, phase: state.phase }; } }) }));
vi.mock('./access', () => ({ perm: { healthRead: 'knowledge:health:read' }, useAdminAccess: () => ({
  get status() { return state.status; }, get permissionFactsKey() { return state.facts; },
  has: () => state.allowed, check: (...args: unknown[]) => state.check(...args),
}) }));
vi.mock('./healthApi', async original => ({ ...await original<typeof import('./healthApi')>(), healthInsights: vi.fn() }));
import { healthInsights } from './healthApi';
import { useHealthInsightsQuery } from './healthInsightsQuery';

beforeEach(() => {
  state.epoch++; state.phase = 'ready'; state.status = 'ready'; state.allowed = true; state.facts = 'facts'; state.check.mockReset();
  vi.mocked(healthInsights).mockReset().mockResolvedValue(healthInsightsFixture());
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' });
});
const show = () => renderHook(() => useHealthInsightsQuery(() => '2'));

it('当前雷达读取权限确认后独立读取完整洞察，不受六类筛选状态影响', async () => {
  const hook = show();
  await flushPromises();
  expect(hook.result.current.data?.topicCatalogRevision).toBe('17');
  expect(healthInsights).toHaveBeenCalledOnce();
  expect(vi.mocked(healthInsights).mock.calls[0][1]).toBe('2');
  hook.unmount();
});

it('洞察读取失败保持独立错误，显式重试恢复，不把失败伪装成零主题', async () => {
  vi.mocked(healthInsights).mockRejectedValueOnce(new ApiError(503));
  const hook = show();
  await flushPromises();
  expect(hook.result.current.error).toBeDefined();
  expect(hook.result.current.data).toBeUndefined();
  hook.result.current.retry();
  await flushPromises();
  expect(hook.result.current.data?.topics).toHaveLength(1);
  expect(healthInsights).toHaveBeenCalledTimes(2);
  hook.unmount();
});

it('目标空间改变和迟到响应隔离；当前目标撤权后清空旧洞察并重核资格', async () => {
  const pending = deferred<ReturnType<typeof healthInsightsFixture>>();
  vi.mocked(healthInsights).mockReturnValueOnce(pending.promise)
    .mockResolvedValueOnce({ ...healthInsightsFixture(), spaceId: '3' });
  const space = reactive({ id: '2' });
  const hook = renderHook(() => useHealthInsightsQuery(() => space.id));
  await flushPromises();
  const signal = vi.mocked(healthInsights).mock.calls[0][2];
  space.id = '3';
  await flushPromises();
  expect(signal.aborted).toBe(true);
  pending.resolve(healthInsightsFixture());
  await flushPromises();
  expect(hook.result.current.data?.spaceId).toBe('3');

  vi.mocked(healthInsights).mockRejectedValueOnce(new ApiError(403));
  hook.result.current.refresh();
  await flushPromises();
  expect(hook.result.current.data).toBeUndefined();
  expect(state.check).toHaveBeenCalledWith(true);
  hook.unmount();
});

it('隐藏清空旧洞察，身份代次变化取消迟到响应', async () => {
  const pending = deferred<ReturnType<typeof healthInsightsFixture>>();
  vi.mocked(healthInsights).mockResolvedValueOnce(healthInsightsFixture()).mockReturnValueOnce(pending.promise);
  const hook = show();
  await flushPromises();
  hook.result.current.refresh();
  await flushPromises();
  const signal = vi.mocked(healthInsights).mock.calls.at(-1)![2];
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' });
  document.dispatchEvent(new Event('visibilitychange'));
  expect(signal.aborted).toBe(true);
  expect(hook.result.current.data).toBeUndefined();
  state.epoch++;
  pending.resolve(healthInsightsFixture());
  await flushPromises();
  expect(hook.result.current.data).toBeUndefined();
  hook.unmount();
});

it('页面恢复后先重新核对身份资格，再单独加载洞察', async () => {
  const hook = show();
  await flushPromises();
  expect(hook.result.current.data?.spaceId).toBe('2');

  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' });
  document.dispatchEvent(new Event('visibilitychange'));
  expect(hook.result.current.data).toBeUndefined();
  const callsBeforeResume = vi.mocked(healthInsights).mock.calls.length;

  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' });
  document.dispatchEvent(new Event('visibilitychange'));
  expect(healthInsights).toHaveBeenCalledTimes(callsBeforeResume);
  state.status = 'loading';
  state.status = 'ready';
  await flushPromises();

  expect(healthInsights).toHaveBeenCalledTimes(callsBeforeResume + 1);
  expect(hook.result.current.data?.spaceId).toBe('2');
  hook.unmount();
});
