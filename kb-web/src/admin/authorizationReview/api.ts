import { ApiError, positiveId } from '../../api';
import type { QueryPage } from '../../types';
import type { Session } from '../../session';
import { adminWrite, exactVersion, type WriteIntent } from '../api';
import type { Version } from '../types';

export type AuthorizationType = 'SPACE_ACL' | 'DOCUMENT_ACL' | 'USER_ROLE';
export type AuthorizationStatus = 'ACTIVE' | 'EXPIRED' | 'REVOKED';
export type ReviewStatus = 'PENDING' | 'UPCOMING_REVIEW' | 'REVIEW_DUE' | 'CONFIRMED' | 'NOT_EVALUATED';
export type AuthorizationReviewFilterStatus = AuthorizationStatus | ReviewStatus;
export interface AuthorizationReviewItem {
  authorizationType: AuthorizationType; grantId: string; revision: Version; spaceId: string | null; documentId: string | null;
  userId: string | null; roleId: string | null; principalType: string | null; principalId: string | null; permission: string | null;
  expiresAt: string | null; reviewDueAt: string; lastReviewedAt: string | null; authorizationStatus: AuthorizationStatus; reviewStatus: ReviewStatus;
}
export interface AuthorizationReviewFilters { type?: AuthorizationType; status?: AuthorizationReviewFilterStatus; limit: number }
const base = '/api/admin/authorization-reviews';
const types: AuthorizationType[] = ['SPACE_ACL', 'DOCUMENT_ACL', 'USER_ROLE'];
const statuses: AuthorizationReviewFilterStatus[] = ['ACTIVE', 'EXPIRED', 'REVOKED', 'PENDING', 'UPCOMING_REVIEW', 'REVIEW_DUE', 'CONFIRMED', 'NOT_EVALUATED'];
const broken = () => new ApiError(503);

export function authorizationReviewPath(filters: AuthorizationReviewFilters, cursor?: string | null): string {
  if (!Number.isInteger(filters.limit) || filters.limit < 1 || filters.limit > 100) throw new ApiError(400);
  const query = new URLSearchParams({ limit: String(filters.limit) });
  if (filters.type !== undefined) { if (!types.includes(filters.type)) throw new ApiError(400); query.set('type', filters.type); }
  if (filters.status !== undefined) { if (!statuses.includes(filters.status)) throw new ApiError(400); query.set('status', filters.status); }
  if (cursor !== null && cursor !== undefined) query.set('cursor', cursor);
  return `${base}?${query}`;
}
function text(value: unknown): string { if (typeof value !== 'string') throw broken(); return value; }
function nullableId(value: unknown): string | null { if (value === null) return null; try { return positiveId(String(value)); } catch { throw broken(); } }
function requiredId(value: unknown): string { const id = nullableId(value); if (id === null) throw broken(); return id; }
function timestamp(value: unknown, nullable = false): string | null {
  if (value === null && nullable) return null;
  if (typeof value !== 'string' || Number.isNaN(Date.parse(value))) throw broken();
  return value;
}
function row(value: unknown): AuthorizationReviewItem {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw broken();
  const item = value as Record<string, unknown>;
  const type = text(item.authorizationType) as AuthorizationType, status = text(item.authorizationStatus) as AuthorizationStatus;
  const review = text(item.reviewStatus) as ReviewStatus;
  if (!types.includes(type) || !['ACTIVE', 'EXPIRED', 'REVOKED'].includes(status) || !statuses.includes(review)) throw broken();
  return { authorizationType: type, grantId: requiredId(item.grantId), revision: exactVersion(item.revision as Version),
    spaceId: nullableId(item.spaceId), documentId: nullableId(item.documentId), userId: nullableId(item.userId), roleId: nullableId(item.roleId),
    principalType: item.principalType === null ? null : text(item.principalType), principalId: nullableId(item.principalId),
    permission: item.permission === null ? null : text(item.permission), expiresAt: timestamp(item.expiresAt, true),
    reviewDueAt: timestamp(item.reviewDueAt)!, lastReviewedAt: timestamp(item.lastReviewedAt, true), authorizationStatus: status, reviewStatus: review };
}
export async function authorizationReviewPage(session: Session, filters: AuthorizationReviewFilters, cursor: string | null, signal: AbortSignal): Promise<QueryPage<AuthorizationReviewItem>> {
  const value = await session.json<unknown>(authorizationReviewPath(filters, cursor), { signal });
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw broken();
  const page = value as Record<string, unknown>;
  if (!Array.isArray(page.items) || typeof page.hasMore !== 'boolean' || (page.hasMore ? typeof page.nextCursor !== 'string' : page.nextCursor !== null)) throw broken();
  return { items: page.items.map(row), hasMore: page.hasMore, nextCursor: page.nextCursor as string | null };
}
export function authorizationReviewWrite(type: AuthorizationType, grantId: string, action: 'confirm' | 'revoke' | 'review-cycle', revision: Version, reviewCycleDays?: number): WriteIntent {
  if (!types.includes(type) || !['confirm', 'revoke', 'review-cycle'].includes(action)) throw new ApiError(400);
  const body = { expectedRevision: exactVersion(revision), ...(action === 'revoke' || reviewCycleDays === undefined ? {} : { reviewCycleDays }) };
  if (action !== 'revoke' && reviewCycleDays !== undefined && ![90, 180, 365].includes(reviewCycleDays)) throw new ApiError(400);
  return { method: 'POST', path: `${base}/${type}/${positiveId(grantId)}/${action}`, body };
}
export { adminWrite };
