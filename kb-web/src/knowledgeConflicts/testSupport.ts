import { vi } from 'vitest';
import { encodeJson } from '../api';
import { Session } from '../session';
import { me, storage } from '../test/fixtures';
export const time = '2026-12-01T12:00:00Z', uuid = 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee';
export const source = (documentId = '1') => ({ documentId, versionId: String(BigInt(documentId) + 10n), title: `资料${documentId}`, spaceName: `空间${documentId}`,
  versionNo: 1, applicabilityRevision: '1', applicabilityKind: 'DATE', effectiveFrom: '2026-01-01', effectiveUntil: '2026-12-31' });
export const finding = () => ({ findingId: '81', type: 'AMOUNT', subject: '住宿标准', mainStatement: '上限500元', referenceStatement: '上限800元',
  mainRawValue: '500', referenceRawValue: '800', mainUnit: '元', referenceUnit: '元', mainComparator: '上限', referenceComparator: '上限',
  conditions: ['相同地区'], reason: '同一条件下标准可能不同', needsReview: ['适用岗位需确认'], reviews: [],
  evidence: [{ side: 'MAIN', blockIndex: 0, field: 'BODY', row: null, column: null, startCodePoint: 0, endCodePoint: 4, quote: '500元', heading: null, page: null },
    { side: 'REFERENCE', blockIndex: 1, field: 'TABLE_CELL', row: 1, column: 2, startCodePoint: 0, endCodePoint: 4, quote: '800元', heading: '费用表', page: 3 }] });
export const pair = (over: Record<string, unknown> = {}) => ({ pairId: '71', reference: source('2'), state: 'COMPLETED', freshness: 'CURRENT', failureCode: null,
  usage: { usageStatus: 'KNOWN', promptTokens: 100, completionTokens: 20, totalTokens: 120, settlementStatus: 'SETTLED' }, findings: [finding()], canReview: true, ...over });
export const summary = () => ({ checkId: '9007199254740993', main: source(), state: 'COMPLETED', createdAt: time, finishedAt: time, contentExpiresAt: '2027-05-30T12:00:00Z',
  visiblePairs: { total: 1, pending: 0, running: 0, completed: 1, unavailable: 0, failed: 0, cancelled: 0 } });
export const detail = (pairs: unknown[] = [pair()]) => ({ summary: summary(), pairs });
export const page = (items: unknown[], nextCursor: string | null = null) => ({ items, hasMore: !!nextCursor, nextCursor });
export const response = (data: unknown, status = 200) => new Response(encodeJson({ code: status === 200 ? 200 : 500, message: 'ok', data }), { status, headers: { 'Content-Type': 'application/json' } });
export async function ready(next: (path: string, options: RequestInit) => Response | Promise<Response> = () => response(page([]))) {
  const saved = storage(), transport = vi.fn((path: string, options: RequestInit) => path === '/api/auth/me' ? response(me) : next(path, options));
  const session = new Session(saved, transport as unknown as typeof fetch); await session.refresh(); transport.mockClear(); return { session, transport, saved };
}
