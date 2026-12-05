import { beforeEach, expect, it, vi } from 'vitest';
import { reactive, nextTick } from 'vue';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/vue';
import { flushPromises } from '@vue/test-utils';
import type { Session } from '../../session';
import { deferred, me, turn } from '../../test/fixtures';
import { ApiError } from '../../api';
import { TOPIC_VERSION } from './api';
import TopicCreateDialog from './TopicCreateDialog.vue';
import ConversationPanel from '../ConversationPanel.vue';
import AssistantWorkspace from '../AssistantWorkspace.vue';
import { h } from 'vue';
import { mountRouter } from '../../test/app';

const context = reactive({ session: {} as Session, state: { phase: 'ready', me, epoch: 1 } });
vi.mock('../../SessionProvider', () => ({ useSession: () => context }));
vi.mock('../../stream', () => ({ openTurn: vi.fn() }));
import { openTurn } from '../../stream';
const base = { protocolVersion: TOPIC_VERSION };
const meta = { id: '1', title: '私有专题', kind: 'TOPIC', createdAt: '2026-12-05', lastTurnSeq: 0n, activeTurnId: null };
const savedScope = { ...base, conversationId: '1', scopeType: 'SPACES', members: [{ ordinal: 0, status: 'AVAILABLE', id: '2', label: '空间甲' },
  { ordinal: 1, status: 'UNAVAILABLE', id: null, label: null }], asOf: '2026-12-05T12:00:00Z' };
const options = { ...base, enabled: true, maxSpaces: 5, maxDocuments: 50 };

beforeEach(() => {
  context.state = { phase: 'ready', me, epoch: 1 };
  context.session = { getSnapshot: () => context.state,
    json: vi.fn(async (path: string) => path.endsWith('topic-options') ? options : path.endsWith('topic-scope') ? savedScope : path.includes('/turns?') ? { items: [], nextCursor: null } : meta),
    post: vi.fn(async (path: string) => ({ ...base, items: path.endsWith('spaces')
      ? [{ id: '2', label: '空间甲', spaceName: null }, { id: '3', label: '空间乙', spaceName: null }]
      : [{ id: '11', label: '文档甲', spaceName: '空间甲' }, { id: '22', label: '文档乙', spaceName: '空间乙' }], hasMore: false, nextCursor: null })),
    send: vi.fn(async () => new Response(JSON.stringify({ code: 200, data: { ...base, conversationId: '9', replayed: false } }), { status: 201, headers: { 'Content-Type': 'application/json' } })),
  } as unknown as Session;
  vi.mocked(openTurn).mockReset();
});
it('切换模式清选择，跨空间文档按原顺序提交且创建未知锁定原意图', async () => {
  const created = vi.fn(); render(TopicCreateDialog, { props: { onCreated: created } });
  await fireEvent.click(await screen.findByRole('button', { name: '选择空间甲' }));
  await fireEvent.click(screen.getByRole('radio', { name: '选择文档（可跨空间）' }));
  await screen.findByRole('button', { name: '选择文档乙' });
  expect(within(screen.getByRole('list', { name: '已选范围' })).queryByText('空间甲')).toBeNull();
  await fireEvent.click(screen.getByRole('button', { name: '选择文档乙' }));
  await fireEvent.click(screen.getByRole('button', { name: '选择文档甲' }));
  vi.mocked(context.session.send).mockRejectedValueOnce(new ApiError(0));
  await fireEvent.click(screen.getByRole('button', { name: '创建专题' }));
  await screen.findByText('创建结果尚未确认，请使用原意图匹配重试。');
  expect((screen.getByLabelText('专题标题') as HTMLInputElement).disabled).toBe(true);
  expect(created).not.toHaveBeenCalled();
  await fireEvent.click(screen.getByRole('button', { name: '匹配重试原创建' }));
  await waitFor(() => expect(created).toHaveBeenCalledWith('9'));
  const calls = vi.mocked(context.session.send).mock.calls;
  expect(calls[0][1]?.body).toBe(calls[1][1]?.body);
  expect(JSON.parse(String(calls[0][1]?.body))).toMatchObject({ scopeType: 'DOCUMENTS', documentIds: ['22', '11'] });
});
it('服务端下调上限禁选更多，候选分页失败只主动重读不丢已有选择', async () => {
  vi.mocked(context.session.json).mockResolvedValue({ ...options, maxSpaces: 1 });
  vi.mocked(context.session.post).mockResolvedValueOnce({ ...base, items: [{ id: '2', label: '空间甲', spaceName: null }], hasMore: true, nextCursor: 'opaque' })
    .mockRejectedValueOnce(new ApiError(503));
  render(TopicCreateDialog);
  await fireEvent.click(await screen.findByRole('button', { name: '选择空间甲' }));
  await fireEvent.click(screen.getByRole('button', { name: '更多候选' }));
  await screen.findByText('候选读取失败，请重新查询。');
  expect(within(screen.getByRole('list', { name: '已选范围' })).getByText('空间甲')).toBeTruthy();
  await fireEvent.click(screen.getByRole('button', { name: '查询候选' }));
  expect((await screen.findByRole('button', { name: '选择空间乙' }) as HTMLButtonElement).disabled).toBe(true);
  expect(vi.mocked(context.session.post).mock.calls[1][1]).toMatchObject({ cursor: 'opaque', limit: 20 });
});
it.each([['SPACES', 5], ['DOCUMENTS', 50]] as const)('%s选择达到%d时不能追加且提交全部原成员', async (type, max) => {
  const page = { ...base, items: Array.from({ length: max + 1 }, (_, index) => ({ id: String(index + 1), label: `资料${index + 1}`,
    spaceName: type === 'SPACES' ? null : `空间${index % 2}` })), hasMore: false, nextCursor: null };
  vi.mocked(context.session.post).mockResolvedValue(page);
  const created = vi.fn(); render(TopicCreateDialog, { props: { onCreated: created } });
  await screen.findByRole('radio', { name: '选择文档（可跨空间）' });
  if (type === 'DOCUMENTS') await fireEvent.click(screen.getByRole('radio', { name: '选择文档（可跨空间）' }));
  await screen.findByRole('button', { name: '选择资料1' });
  for (let index = 1; index <= max; index++) await fireEvent.click(screen.getByRole('button', { name: `选择资料${index}` }));
  expect((screen.getByRole('button', { name: `选择资料${max + 1}` }) as HTMLButtonElement).disabled).toBe(true);
  await fireEvent.click(screen.getByRole('button', { name: '创建专题' }));
  await waitFor(() => expect(created).toHaveBeenCalledOnce());
  const input = JSON.parse(String(vi.mocked(context.session.send).mock.calls[0][1]?.body));
  expect(input[type === 'SPACES' ? 'spaceIds' : 'documentIds']).toEqual(Array.from({ length: max }, (_, index) => String(index + 1)));
});
it('侧栏显式标识专题并使用原唯一会话地址，关闭新建不隐藏已有专题', async () => {
  vi.mocked(context.session.json).mockImplementation(async path => (path.endsWith('topic-options') ? { ...options, enabled: false }
    : { items: [meta], nextCursor: null }) as never);
  mountRouter(() => h(AssistantWorkspace));
  const link = await screen.findByRole('link', { name: '专题 · 私有专题' });
  expect(link.getAttribute('href')).toContain('/assistant/1');
  await flushPromises(); expect(screen.queryByRole('button', { name: '新建专题' })).toBeNull();
});
it('未知会话类型不能显示为普通会话或发送', async () => {
  vi.mocked(context.session.json).mockImplementation(async path => (path.includes('/turns?') ? { items: [], nextCursor: null }
    : { ...meta, kind: undefined }) as never);
  render(ConversationPanel, { props: { conversationId: '1' } });
  await screen.findByText('服务暂不可用，请稍后重试。');
  expect(screen.queryByLabelText('问题')).toBeNull(); expect(openTurn).not.toHaveBeenCalled();
});
it.each(['hidden', 'identity', 'leave'])('%s 清理候选且迟到结果不再创建或恢复名称', async mode => {
  const pending = deferred<unknown>(); let signal!: AbortSignal;
  vi.mocked(context.session.post).mockImplementation(async (_path, _body, _envelope, incoming) => { signal = incoming!; return pending.promise as never; });
  const close = vi.fn(), view = render(TopicCreateDialog, { props: { onClose: close } });
  await waitFor(() => expect(context.session.post).toHaveBeenCalledOnce());
  if (mode === 'hidden') { vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden'); await fireEvent(document, new Event('visibilitychange')); }
  else if (mode === 'identity') { context.state.epoch++; await nextTick(); }
  else view.unmount();
  expect(signal.aborted).toBe(true);
  pending.resolve({ ...base, items: [{ id: '2', label: '迟到秘密名称', spaceName: null }], hasMore: false, nextCursor: null });
  await flushPromises(); expect(screen.queryByText('迟到秘密名称')).toBeNull(); expect(context.session.send).not.toHaveBeenCalled();
});
it('范围读取成功后才发送专题请求，显示不可用占位并引导新建范围', async () => {
  const changed = vi.fn(); render(ConversationPanel, { props: { conversationId: '1', onCreateTopic: changed } });
  await screen.findByText('专题范围 · 创建后不可修改');
  expect(screen.getByText('当前不可用')).toBeTruthy();
  expect(screen.getByText(/空间内后续新增资料会参与/)).toBeTruthy();
  await fireEvent.click(screen.getByRole('button', { name: '以新范围创建专题' })); expect(changed).toHaveBeenCalledOnce();
  vi.mocked(openTurn).mockResolvedValue('eof');
  await fireEvent.update(screen.getByLabelText('问题'), '当前问题'); await fireEvent.click(screen.getByRole('button', { name: '发送问题' }));
  await waitFor(() => expect(openTurn).toHaveBeenCalledOnce());
  expect(vi.mocked(openTurn).mock.calls[0][6]).toBe(true);
  expect(Object.keys(vi.mocked(openTurn).mock.calls[0][2]).sort()).toEqual(['expectedLastTurnSeq', 'question', 'requestId']);
});
it('范围读取失败清旧范围并禁止新生成，仍可删除', async () => {
  vi.mocked(context.session.json).mockImplementation(async path => {
    if (path.endsWith('topic-scope')) throw new ApiError(503);
    return (path.includes('/turns?') ? { items: [], nextCursor: null } : meta) as never;
  });
  render(ConversationPanel, { props: { conversationId: '1' } });
  await screen.findByText('专题范围读取失败，暂不能开始新轮次。');
  expect((screen.getByRole('button', { name: '发送问题' }) as HTMLButtonElement).disabled).toBe(true);
  expect((screen.getByRole('button', { name: '删除会话' }) as HTMLButtonElement).disabled).toBe(false);
  expect(openTurn).not.toHaveBeenCalled();
});
it.each(['hidden', 'identity', 'leave'])('%s 后迟到范围不恢复且不提交普通助手', async mode => {
  const pending = deferred<unknown>(); let signal!: AbortSignal;
  vi.mocked(context.session.json).mockImplementation(async (path, init) => {
    if (path.endsWith('topic-scope')) { signal = init?.signal as AbortSignal; return pending.promise as never; }
    return (path.includes('/turns?') ? { items: [], nextCursor: null } : meta) as never;
  });
  const view = render(ConversationPanel, { props: { conversationId: '1' } });
  await waitFor(() => expect(signal).toBeDefined());
  if (mode === 'hidden') { vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden'); await fireEvent(document, new Event('visibilitychange')); }
  else if (mode === 'identity') { context.state.phase = 'anonymous'; context.state.epoch++; await nextTick(); }
  else view.unmount();
  expect(signal.aborted).toBe(true); pending.resolve(savedScope); await flushPromises();
  expect(screen.queryByText('空间甲')).toBeNull(); expect(openTurn).not.toHaveBeenCalled();
});
it.each(['hidden', 'delete'])('%s 立即取消历史分页且迟到正文不恢复', async mode => {
  const pending = deferred<unknown>(); let signal!: AbortSignal;
  vi.mocked(context.session.json).mockImplementation(async (path, init) => {
    if (path.includes('cursor=')) { signal = init?.signal as AbortSignal; return pending.promise as never; }
    if (init?.method === 'DELETE') return undefined as never;
    return (path.endsWith('topic-scope') ? savedScope : path.includes('/turns?') ? { items: [], nextCursor: 1n } : meta) as never;
  });
  render(ConversationPanel, { props: { conversationId: '1' } });
  await screen.findByText('专题范围 · 创建后不可修改');
  await fireEvent.click(screen.getByRole('button', { name: '更多轮次' }));
  await waitFor(() => expect(signal).toBeDefined());
  if (mode === 'hidden') {
    vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
    await fireEvent(document, new Event('visibilitychange'));
  } else {
    await fireEvent.click(screen.getByRole('button', { name: '删除会话' }));
    await fireEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: '删除会话' }));
  }
  expect(signal.aborted).toBe(true);
  pending.resolve({ items: [{ ...turn, answer: '旧分页秘密正文' }], nextCursor: null });
  await flushPromises(); expect(screen.queryByText('旧分页秘密正文')).toBeNull();
});
it('刷新后旧分页不能覆盖新的权限投影或占住分页入口', async () => {
  const oldPage = deferred<unknown>(), newPage = deferred<unknown>();
  const signals: AbortSignal[] = []; let refreshed = false;
  vi.mocked(context.session.json).mockImplementation(async (path, init) => {
    if (path.includes('cursor=')) {
      signals.push(init?.signal as AbortSignal);
      return (signals.length === 1 ? oldPage.promise : newPage.promise) as never;
    }
    return (path.endsWith('topic-scope') ? savedScope : path.includes('/turns?')
      ? { items: refreshed ? [{ ...turn, visibility: 'BLOCKED', answer: null, citations: [] }] : [], nextCursor: 1n } : meta) as never;
  });
  render(ConversationPanel, { props: { conversationId: '1' } });
  await screen.findByText('专题范围 · 创建后不可修改');
  await fireEvent.click(screen.getByRole('button', { name: '更多轮次' }));
  await waitFor(() => expect(signals).toHaveLength(1));
  refreshed = true; await fireEvent.click(screen.getByRole('button', { name: '刷新历史' }));
  await screen.findByText('专题范围 · 创建后不可修改');
  expect(signals[0].aborted).toBe(true);
  await fireEvent.click(screen.getByRole('button', { name: '更多轮次' }));
  await waitFor(() => expect(signals).toHaveLength(2));
  oldPage.resolve({ items: [{ ...turn, answer: '旧分页秘密正文' }], nextCursor: null });
  await flushPromises(); expect(screen.queryByText('旧分页秘密正文')).toBeNull();
  await fireEvent.click(screen.getByRole('button', { name: '更多轮次' }));
  await flushPromises(); expect(signals).toHaveLength(2);
  newPage.resolve({ items: [], nextCursor: null });
  await flushPromises(); expect(screen.queryByText('旧分页秘密正文')).toBeNull();
});
it('隐藏时取消未确认的删除请求，迟到成功不得导航', async () => {
  const pending = deferred<unknown>(); let signal!: AbortSignal;
  vi.mocked(context.session.json).mockImplementation(async (path, init) => {
    if (init?.method === 'DELETE') { signal = init.signal as AbortSignal; return pending.promise as never; }
    return (path.endsWith('topic-scope') ? savedScope : path.includes('/turns?') ? { items: [], nextCursor: null } : meta) as never;
  });
  const deleted = vi.fn(); render(ConversationPanel, { props: { conversationId: '1', onDeleted: deleted } });
  await screen.findByText('专题范围 · 创建后不可修改');
  await fireEvent.click(screen.getByRole('button', { name: '删除会话' }));
  await fireEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: '删除会话' }));
  await waitFor(() => expect(signal).toBeDefined());
  vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
  await fireEvent(document, new Event('visibilitychange'));
  expect(signal.aborted).toBe(true);
  pending.resolve(undefined); await flushPromises(); expect(deleted).not.toHaveBeenCalled();
});
