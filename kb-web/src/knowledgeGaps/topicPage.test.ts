import { ref, shallowReactive } from 'vue';
import { fireEvent, render, screen, waitFor } from '@testing-library/vue';
import { flushPromises } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { Session, type SessionState } from '../session';
import { deferred, me, storage } from '../test/fixtures';
import { topic, topicHistoryItem, topicHistoryPage, topicReceipt, topicReference, response } from './testSupport';

const context = shallowReactive({ session: {} as Session, state: { phase: 'anonymous', me: null, epoch: 0 } as SessionState });
const codes = ref<string[]>([]);
vi.mock('../SessionProvider', () => ({ useSession: () => context }));
vi.mock('../admin/access', () => ({ perm: { gapAssign: 'knowledge:gap:assign', gapHandle: 'knowledge:gap:handle' },
  useAdminAccess: () => ({ status: 'ready', has: (code: string) => codes.value.includes(code),
    get permissionFactsKey() { return codes.value.join('|'); } }) }));
import GapTopicClassification from './GapTopicClassification.vue';

const gapId = '9007199254740993';
const baseProps = { gapId, state: 'IN_PROGRESS' as const, version: 3n, assigneeId: '1', canAssign: true, reception: true };
beforeEach(() => { codes.value = []; });
afterEach(() => { Reflect.deleteProperty(document, 'visibilityState'); });

async function connect(next: (path: string, options: RequestInit) => Response | Promise<Response>) {
  const value = await readySession(next);
  context.session = value.session;
  context.state = value.session.getSnapshot();
  value.session.subscribe(() => { if (context.session === value.session) context.state = value.session.getSnapshot(); });
  return value;
}

async function readySession(next: (path: string, options: RequestInit) => Response | Promise<Response>) {
  let identity = me;
  const saved = storage(), transport = vi.fn((path: string, options: RequestInit) => path === '/api/auth/me'
    ? response(identity) : next(path, options));
  const session = new Session(saved, transport as unknown as typeof fetch);
  await session.refresh();
  transport.mockClear();
  return { session, transport, setIdentity(value: typeof me) { identity = value; } };
}

function historyResponse(id = 17n, name = '稳定主题', revision = 1n) {
  return response(topicHistoryPage({ currentTopic: topicReference({ topicId: id, name }), topicRevision: revision,
    items: [topicHistoryItem({ revision, toTopic: topicReference({ topicId: id, name }) })] }));
}

async function selectOption(name: string) {
  await fireEvent.click(screen.getByRole('combobox', { name: '选择主主题' }));
  await fireEvent.click(await screen.findByRole('option', { name }));
}

it.each([
  { label: '只读 read', codes: ['knowledge:gap:read'], state: 'IN_PROGRESS' as const },
  { label: '只有雷达权限', codes: ['knowledge:health:read'], state: 'IN_PROGRESS' as const },
  { label: '终态问题', codes: ['knowledge:gap:assign'], state: 'CLOSED' as const },
])('%s 只读当前主题和历史，不请求候选或展示分类控件', async scenario => {
  codes.value = scenario.codes;
  const { transport } = await connect(path => path.includes('/topic-history?') ? historyResponse() : response([]));
  render(GapTopicClassification, { props: { ...baseProps, state: scenario.state, canAssign: false } });

  await screen.findByText(/当前主主题：稳定主题/);
  await screen.findByText(/修订 1：未分类 → 稳定主题/);
  expect(screen.queryByRole('combobox', { name: '选择主主题' })).toBeNull();
  expect(transport.mock.calls.some(([path]) => path === '/api/knowledge-gaps/topics')).toBe(false);
});

it('只允许当前合格负责人通过 handle 读取候选並提交独立 topic revision', async () => {
  codes.value = ['knowledge:gap:handle'];
  let written = false;
  const { transport } = await connect(path => {
    if (path === '/api/knowledge-gaps/topics') return response([topic(), topic({ topicId: 18n, name: '另一主题' })]);
    if (path.includes('/topic-history?')) return written
      ? response(topicHistoryPage({ currentTopic: topicReference({ topicId: 18n, name: '另一主题' }), topicRevision: 2n,
        items: [topicHistoryItem(), topicHistoryItem({ revision: 2n, fromTopic: topicReference(),
          toTopic: topicReference({ topicId: 18n, name: '另一主题' }) })] })) : historyResponse();
    if (path.endsWith('/topic')) { written = true; return response(topicReceipt({ topicId: 18n, topicRevision: 2n })); }
    return response([]);
  });
  render(GapTopicClassification, { props: { ...baseProps, reception: false, canAssign: false } });

  await screen.findByText(/当前主主题：稳定主题/);
  await screen.findByRole('combobox', { name: '选择主主题' });
  await selectOption('另一主题');
  await fireEvent.click(screen.getByRole('checkbox', { name: /我已核对问题/ }));
  await fireEvent.click(screen.getByRole('button', { name: '明确提交分类' }));
  await screen.findByText(/当前主主题：另一主题 · 独立主题修订 2/);

  const patch = transport.mock.calls.find(([path, options]) => path.endsWith('/topic') && options.method === 'PATCH')!;
  expect(patch[1].body).toBe('{"topicId":18,"expectedTopicRevision":1}');
  expect(new Headers(patch[1].headers).get('X-Request-Id')).toMatch(/^[0-9a-f-]{36}$/);
  expect(patch[1].body).not.toContain('expectedVersion');
});

it('分类结果未知只允许原请求显式重试，不自动发第二次命令', async () => {
  codes.value = ['knowledge:gap:assign'];
  let writes = 0, committed = false;
  const { transport } = await connect(path => {
    if (path === '/api/knowledge-gaps/topics') return response([topic(), topic({ topicId: 18n, name: '另一主题' })]);
    if (path.includes('/topic-history?')) return committed ? historyResponse(18n, '另一主题', 2n) : historyResponse();
    if (path.endsWith('/topic') && writes++ === 0) { committed = true; return new Response(null, { status: 503 }); }
    return response(topicReceipt({ topicId: 18n, topicRevision: 2n, replayed: true }));
  });
  render(GapTopicClassification, { props: baseProps });
  await screen.findByRole('combobox', { name: '选择主主题' });
  await selectOption('另一主题');
  await fireEvent.click(screen.getByRole('checkbox', { name: /我已核对问题/ }));
  await fireEvent.click(screen.getByRole('button', { name: '明确提交分类' }));
  await screen.findByText(/分类提交结果待核对/);
  expect(transport.mock.calls.filter(([, options]) => options.method === 'PATCH')).toHaveLength(1);

  await fireEvent.click(screen.getByRole('button', { name: '按原分类请求重试' }));
  await screen.findByText(/按原回执确认/);
  const requests = transport.mock.calls.filter(([, options]) => options.method === 'PATCH');
  expect(requests).toHaveLength(2);
  expect(requests[1][1].body).toBe(requests[0][1].body);
  expect(new Headers(requests[1][1].headers).get('X-Request-Id'))
    .toBe(new Headers(requests[0][1].headers).get('X-Request-Id'));
});

it('切换问题并换号后清空旧分类请求，迟到回执不会覆盖新问题事实', async () => {
  codes.value = ['knowledge:gap:assign'];
  const pending = deferred<Response>(), pendingWrite = deferred<Response>();
  const { session, transport, setIdentity } = await connect(path => {
    if (path === '/api/knowledge-gaps/topics') return response([topic(), topic({ topicId: 18n, name: '另一主题' })]);
    if (path === '/api/knowledge-gaps/11/topic-history?limit=20') return pending.promise;
    if (path.includes('/topic-history?')) return historyResponse(17n, '新问题主题', 2n);
    if (path.endsWith('/topic')) return pendingWrite.promise;
    return response([]);
  });
  const view = render(GapTopicClassification, { props: { ...baseProps, gapId: '11' } });
  await waitFor(() => expect(transport.mock.calls.some(([path]) => path === '/api/knowledge-gaps/11/topic-history?limit=20')).toBe(true));
  const oldHistorySignal = transport.mock.calls.find(([path]) => path === '/api/knowledge-gaps/11/topic-history?limit=20')![1].signal!;

  await view.rerender({ ...baseProps, gapId: '12' });
  await screen.findByText(/当前主主题：新问题主题/);
  expect(oldHistorySignal.aborted).toBe(true);
  pending.resolve(historyResponse(17n, '迟到旧主题'));
  await flushPromises();
  expect(screen.queryByText(/迟到旧主题/)).toBeNull();

  await selectOption('另一主题');
  await fireEvent.click(screen.getByRole('checkbox', { name: /我已核对问题/ }));
  await fireEvent.click(screen.getByRole('button', { name: '明确提交分类' }));
  await waitFor(() => expect(transport.mock.calls.some(([, options]) => options.method === 'PATCH')).toBe(true));
  const writeSignal = transport.mock.calls.find(([, options]) => options.method === 'PATCH')![1].signal!;
  setIdentity({ ...me, user: { ...me.user, userId: '2' } });
  await session.refresh();
  pendingWrite.resolve(response(topicReceipt({ gapId: 12n, topicId: 18n, topicRevision: 3n })));
  await flushPromises();
  expect(writeSignal.aborted).toBe(true);
  expect(document.body.textContent).not.toContain('迟到旧主题');
  view.unmount();
});
