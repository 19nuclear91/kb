import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { nextTick, reactive } from 'vue';
import { fireEvent, screen, waitFor } from '@testing-library/vue';
import type { Session } from '../session';
import { renderHost } from '../test/render';
import type { AuthorizationReviewItem } from './authorizationReview/api';

const h = reactive({ epoch: 1, phase: 'ready', permissionStatus: 'ready', reviewRead: false, reviewAct: false, session: null as unknown as Session });
vi.mock('../SessionProvider', () => ({ useSession: () => ({ get state() { return { phase: h.phase, epoch: h.epoch }; }, get session() { return h.session; } }) }));
vi.mock('./access', () => ({
  perm: { reviewRead: 'authorization:review:read', reviewAct: 'authorization:review:act' },
  useAdminAccess: () => ({ get status() { return h.permissionStatus; }, get factsKey() { return `${h.reviewRead}|${h.reviewAct}`; }, has: (code: string) => code === 'authorization:review:read' ? h.reviewRead : code === 'authorization:review:act' && h.reviewAct }),
}));

import AuthorizationReviewsPage from './AuthorizationReviewsPage.vue';

function page(items: AuthorizationReviewItem[] = []) { return { items, hasMore: false, nextCursor: null }; }
function item(overrides: Partial<AuthorizationReviewItem> = {}): AuthorizationReviewItem {
  return { authorizationType: 'SPACE_ACL', grantId: '9', revision: 3, spaceId: '7', documentId: null, userId: null, roleId: null,
    principalType: 'USER', principalId: '4', permission: 'view', expiresAt: '2027-01-01T00:00:00Z', reviewDueAt: '2026-12-30T00:00:00Z',
    lastReviewedAt: null, authorizationStatus: 'ACTIVE', reviewStatus: 'REVIEW_DUE', ...overrides };
}

beforeEach(() => {
  h.epoch += 1;
  h.phase = 'ready';
  h.permissionStatus = 'ready';
  h.reviewRead = false;
  h.reviewAct = false;
  h.session = { json: vi.fn().mockResolvedValue(page()) } as unknown as Session;
});
afterEach(() => { vi.restoreAllMocks(); });

describe('授权复核工作台读取资格与筛选', () => {
  it('读取资格缺失时不发清单请求', async () => {
    renderHost(AuthorizationReviewsPage);
    expect(await screen.findByText('当前账号没有授权复核读取资格。')).toBeTruthy();
    expect(h.session.json).not.toHaveBeenCalled();
  });

  it('资格确认后读取清单，可筛选授权到期状态并重新开始游标', async () => {
    h.reviewRead = true;
    h.session = { json: vi.fn().mockResolvedValue(page([item()])) } as unknown as Session;
    renderHost(AuthorizationReviewsPage);
    await waitFor(() => expect(h.session.json).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(screen.getByText('授权有效；复核逾期')).toBeTruthy());
    expect(screen.getByText('授权有效；复核逾期')).toBeTruthy();
    await fireEvent.update(screen.getByLabelText('授权或复核状态'), 'EXPIRED');
    await fireEvent.submit(screen.getByRole('form', { name: '授权复核筛选' }));
    await waitFor(() => expect(h.session.json).toHaveBeenCalledTimes(2));
    expect(vi.mocked(h.session.json).mock.calls[1]?.[0]).toBe('/api/admin/authorization-reviews?limit=20&status=EXPIRED');
    expect(vi.mocked(h.session.json).mock.calls[1]?.[1]).toMatchObject({ signal: expect.any(AbortSignal) });
  });

  it('撤销读取资格时中止清单并隔离迟到结果', async () => {
    h.reviewRead = true;
    let finish: ((result: unknown) => void) | undefined;
    h.session = { json: vi.fn(() => new Promise(resolve => { finish = resolve; })) } as unknown as Session;
    renderHost(AuthorizationReviewsPage);
    await waitFor(() => expect(h.session.json).toHaveBeenCalledTimes(1));
    const signal = vi.mocked(h.session.json).mock.calls[0]?.[1]?.signal;
    h.reviewRead = false;
    await nextTick();
    expect(signal?.aborted).toBe(true);
    finish?.(page([item({ permission: 'late-result' })]));
    await nextTick();
    expect(screen.getByText('当前账号没有授权复核读取资格。')).toBeTruthy();
    expect(screen.queryByText(/late-result/)).toBeNull();
  });
});
