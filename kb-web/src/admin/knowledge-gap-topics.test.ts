import { ref, shallowReactive } from 'vue';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/vue';
import { flushPromises } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { Session, type SessionState } from '../session';
import { me, storage } from '../test/fixtures';
import { response, topic } from '../knowledgeGaps/testSupport';

const context = shallowReactive({ session: {} as Session, state: { phase: 'anonymous', me: null, epoch: 0 } as SessionState });
const codes = ref<string[]>([]);
const permissionCheck = vi.fn();
vi.mock('../SessionProvider', () => ({ useSession: () => context }));
vi.mock('../reviews/lifecycle', () => ({ useReviewScope: () => ({ active: true, key: 'identity' }) }));
vi.mock('./access', () => ({ perm: { gapRead: 'knowledge:gap:read', gapTopicManage: 'knowledge:gap:topic:manage' },
  useAdminAccess: () => ({ status: 'ready', has: (code: string) => codes.value.includes(code),
    get permissionFactsKey() { return codes.value.join('|'); }, check: permissionCheck }) }));
import KnowledgeGapTopicsPage from './KnowledgeGapTopicsPage.vue';

const mount = () => render(KnowledgeGapTopicsPage, { global: { stubs: {
  RouterLink: { template: '<a><slot /></a>' },
} } });

beforeEach(() => { codes.value = []; permissionCheck.mockReset(); });
afterEach(() => { Reflect.deleteProperty(document, 'visibilityState'); });

async function connect(next: (path: string, options: RequestInit) => Response | Promise<Response>) {
  const transport = vi.fn((path: string, options: RequestInit) => path === '/api/auth/me' ? response(me) : next(path, options));
  const session = new Session(storage(), transport as typeof fetch);
  await session.refresh();
  transport.mockClear();
  context.session = session;
  context.state = session.getSnapshot();
  session.subscribe(() => { if (context.session === session) context.state = session.getSnapshot(); });
  return { session, transport };
}

it('只有独立主题管理权限才读取全局目录', async () => {
  codes.value = ['knowledge:gap:read'];
  const { transport } = await connect(() => response([topic()]));
  mount();

  expect(await screen.findByText('当前没有已确认的主题目录管理资格。')).toBeTruthy();
  expect(transport).not.toHaveBeenCalled();
});

it('管理者可以创建、改名和停用主题，停用保留原身份且没有删除操作', async () => {
  codes.value = ['knowledge:gap:topic:manage'];
  let rows = [topic()];
  const { transport } = await connect((path, options) => {
    if (path === '/api/admin/knowledge-gap-topics' && options.method === 'POST') {
      rows = [...rows, topic({ topicId: 18n, name: '新主题' })];
      return response({ topicId: 18n, resultVersion: 0n, replayed: false }, 201);
    }
    if (path === '/api/admin/knowledge-gap-topics/17' && options.method === 'PUT') {
      rows = rows.map(row => row.topicId === 17n ? topic({ ...row, name: '改名后的主题', version: 1n }) : row);
      return response({ topicId: 17n, resultVersion: 1n, replayed: false });
    }
    if (path === '/api/admin/knowledge-gap-topics/17/enabled' && options.method === 'PATCH') {
      rows = rows.map(row => row.topicId === 17n ? topic({ ...row, enabled: false, version: 2n }) : row);
      return response({ topicId: 17n, resultVersion: 2n, replayed: false });
    }
    if (path === '/api/admin/knowledge-gap-topics') return response(rows);
    return response([]);
  });
  mount();
  await screen.findByText('稳定主题');

  await fireEvent.update(screen.getByRole('textbox', { name: '新主题名称' }), ' 新主题 ');
  await fireEvent.click(screen.getByRole('button', { name: '创建主题' }));
  await screen.findByText('新主题');

  await fireEvent.click(screen.getAllByRole('button', { name: '改名' })[0]);
  await fireEvent.update(screen.getByRole('textbox', { name: '主题 17 名称' }), '改名后的主题');
  await fireEvent.click(screen.getByRole('button', { name: '保存改名' }));
  await screen.findByText('改名后的主题');

  await fireEvent.click(screen.getAllByRole('button', { name: '停用' })[0]);
  await waitFor(() => expect(screen.getByText('改名后的主题').closest('li')?.textContent).toContain('版本 2'));
  const renamedTopic = screen.getByText('改名后的主题');
  expect(within(renamedTopic.closest('li')!).getByRole('button', { name: '重新启用' })).toBeTruthy();
  expect(screen.getByText(/停用不会删除历史问题的主题绑定/)).toBeTruthy();
  expect(screen.queryByRole('button', { name: /删除/ })).toBeNull();
  expect(transport.mock.calls.map(([path, options]) => options.method ?? 'GET')).toEqual([
    'GET', 'POST', 'GET', 'PUT', 'GET', 'PATCH', 'GET',
  ]);
  expect(transport.mock.calls.slice(1).filter(([, options]) => options.method !== undefined)
    .every(([, options]) => !!new Headers(options.headers).get('X-Request-Id'))).toBe(true);
});

it('写入回执未知时冻结原载荷并只允许复用原请求标识重试', async () => {
  codes.value = ['knowledge:gap:topic:manage'];
  let attempts = 0;
  const { transport } = await connect((path, options) => {
    if (path === '/api/admin/knowledge-gap-topics' && options.method === 'POST') {
      attempts++;
      if (attempts === 1) throw new TypeError('network unavailable');
      return response({ topicId: 18n, resultVersion: 0n, replayed: true });
    }
    return response([]);
  });
  mount();
  await screen.findByText('当前尚无主题，可按实际业务需要创建。');
  await fireEvent.update(screen.getByRole('textbox', { name: '新主题名称' }), '新主题');
  await fireEvent.click(screen.getByRole('button', { name: '创建主题' }));
  await screen.findByText(/写入结果待核对/);
  expect((screen.getByRole('textbox', { name: '新主题名称' }) as HTMLInputElement).disabled).toBe(true);
  await fireEvent.click(screen.getByRole('button', { name: '按原请求重试' }));
  await screen.findByText(/匹配重放/);

  const writes = transport.mock.calls.filter(([, options]) => options.method === 'POST');
  expect(writes).toHaveLength(2);
  expect(writes[0][1].body).toBe(writes[1][1].body);
  expect(new Headers(writes[0][1].headers).get('X-Request-Id'))
    .toBe(new Headers(writes[1][1].headers).get('X-Request-Id'));
  await flushPromises();
});
