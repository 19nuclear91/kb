import { h } from 'vue';
import { screen } from '@testing-library/vue';
import { flushPromises } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';
import App from '../App.vue';
import { Session } from '../session';
import { safeReturnPath } from '../navigation';
import { mountRouter } from '../test/app';
import { me, storage } from '../test/fixtures';
import { conflictRoute } from './routes';
import { page, response } from './testSupport';
vi.mock('../pages/LoginPage.vue', () => import('../test/stubs').then(value => value.stubFromPage('登录返回：')));
vi.mock('../pages/ChangePasswordPage.vue', () => import('../test/stubs').then(value => value.stubPage('先修改密码')));
function harness(path: string, password = false, saved = true) {
  const transport = vi.fn(async (url: RequestInfo | URL) => {
    const path = String(url);
    if (path === '/api/auth/me') return response({ ...me, mustChangePassword: password });
    if (path === '/api/auth/permissions') return response([]);
    if (path === '/api/notifications/unread-count') return response({ count: '0', asOf: '2026-12-01T12:00:00Z' });
    return response(page([]));
  });
  const session = new Session(storage(saved), transport as typeof fetch);
  return { transport, view: mountRouter(() => h(App, { session }), { path }) };
}
it('所有安全返回路径无正文参数且保持Long上限', () => {
  for (const value of ['/knowledge-conflicts', '/knowledge-conflicts/new', '/knowledge-conflicts/new/1', '/knowledge-conflicts/9223372036854775807']) expect(safeReturnPath(value)).toBe(value);
  for (const value of ['/knowledge-conflicts/01', '/knowledge-conflicts/9223372036854775808', '/knowledge-conflicts/new?reason=private', '/knowledge-conflicts/1#private']) {
    expect(conflictRoute(value)).toBeNull(); expect(safeReturnPath(value)).toBe('/documents');
  }
});
it('实际懒加载路由允许普通维护者进入本人列表且不读取管理目录', async () => {
  const app = harness('/knowledge-conflicts'); await screen.findByRole('heading', { name: '我的冲突检查' }); await screen.findByText('当前没有可见检查。');
  expect(app.transport.mock.calls.some(([path]) => String(path).startsWith('/api/admin/'))).toBe(false);
  expect(app.transport.mock.calls.some(([path]) => String(path).startsWith('/api/knowledge-conflict-checks'))).toBe(true);
});
it('强制改密和匿名访问不会预取检查数据', async () => {
  const password = harness('/knowledge-conflicts/new', true); await screen.findByText('先修改密码');
  expect(password.transport.mock.calls.some(([path]) => String(path).includes('conflict-checks'))).toBe(false); password.view.unmount();
  const anonymous = harness('/knowledge-conflicts/1', false, false); await screen.findByText('登录返回：/knowledge-conflicts/1');
  expect(anonymous.transport.mock.calls.some(([path]) => String(path).includes('conflict-checks'))).toBe(false);
});
it('正文参数或超出Long范围的地址不读取业务数据', async () => {
  const app = harness('/knowledge-conflicts/9223372036854775808'); await screen.findByText('检查地址无效，请从我的冲突检查重新进入。');
  await flushPromises(); expect(app.transport.mock.calls.some(([path]) => String(path).includes('conflict-checks'))).toBe(false);
});
