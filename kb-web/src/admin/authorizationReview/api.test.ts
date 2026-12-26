import { describe, expect, it, vi } from 'vitest';
import { ApiError } from '../../api';
import type { Session } from '../../session';
import { authorizationReviewPage, authorizationReviewPath, authorizationReviewWrite } from './api';

describe('授权复核 API 客户端', () => {
  it('按类型、状态和游标构造有界查询', () => {
    expect(authorizationReviewPath({ limit: 20, type: 'SPACE_ACL', status: 'REVIEW_DUE' }, 'opaque+/=')).toBe('/api/admin/authorization-reviews?limit=20&type=SPACE_ACL&status=REVIEW_DUE&cursor=opaque%2B%2F%3D');
    expect(() => authorizationReviewPath({ limit: 0 })).toThrow(ApiError);
    expect(() => authorizationReviewPath({ limit: 20, type: 'BAD' as never })).toThrow(ApiError);
    expect(authorizationReviewPath({ limit: 20, status: 'EXPIRED' })).toBe('/api/admin/authorization-reviews?limit=20&status=EXPIRED');
  });
  it('期限和复核事实按最小投影解码，大整数修订保持精确', async () => {
    const session = { json: vi.fn().mockResolvedValue({ items: [{ authorizationType: 'SPACE_ACL', grantId: 9n, revision: 9007199254740993n,
      spaceId: 7n, documentId: null, userId: null, roleId: null, principalType: 'USER', principalId: 3n, permission: 'view',
      expiresAt: '2027-01-01T00:00:00Z', reviewDueAt: '2026-12-30T00:00:00Z', lastReviewedAt: null, authorizationStatus: 'ACTIVE', reviewStatus: 'REVIEW_DUE' }], hasMore: false, nextCursor: null }) } as unknown as Session;
    const page = await authorizationReviewPage(session, { limit: 20 }, null, new AbortController().signal);
    expect(page.items[0]).toMatchObject({ grantId: '9', revision: 9007199254740993n, expiresAt: '2027-01-01T00:00:00Z', reviewStatus: 'REVIEW_DUE' });
  });
  it('缺少必填授权标识时拒绝损坏投影', async () => {
    const session = { json: vi.fn().mockResolvedValue({ items: [{ grantId: null }], hasMore: false, nextCursor: null }) } as unknown as Session;
    await expect(authorizationReviewPage(session, { limit: 20 }, null, new AbortController().signal)).rejects.toMatchObject({ status: 503 });
  });
  it('写入绑定类别、来源 ID、修订和周期，撤销不携带周期', () => {
    expect(authorizationReviewWrite('DOCUMENT_ACL', '8', 'confirm', 4, 90)).toEqual({ method: 'POST', path: '/api/admin/authorization-reviews/DOCUMENT_ACL/8/confirm', body: { expectedRevision: 4n, reviewCycleDays: 90 } });
    expect(authorizationReviewWrite('USER_ROLE', '8', 'revoke', 5)).toEqual({ method: 'POST', path: '/api/admin/authorization-reviews/USER_ROLE/8/revoke', body: { expectedRevision: 5n } });
  });
});
