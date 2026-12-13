import { parse, parseNumberAndBigInt } from 'lossless-json';
import { ApiError, encodeJson, positiveId } from '../api';
import type { Session } from '../session';

export type State = 'PENDING' | 'RUNNING' | 'COMPLETED' | 'INCOMPLETE' | 'UNAVAILABLE' | 'FAILED' | 'CANCELLED';
export type Decision = 'CONFLICT' | 'REASONABLE_DIFFERENCE' | 'NEEDS_REVIEW';
export interface Selection { documentId: string; versionId: string; applicabilityRevision: string }
export interface Source extends Selection { title: string; spaceName: string; versionNo: number | null;
  applicabilityKind: 'UNDECLARED' | 'OPEN_ENDED' | 'DATE'; effectiveFrom: string | null; effectiveUntil: string | null }
export interface Page<T> { items: T[]; hasMore: boolean; nextCursor: string | null }
export interface Summary { checkId: string; main: Source; state: State; createdAt: string; finishedAt: string | null;
  contentExpiresAt: string | null; visiblePairs: { total: number; pending: number; running: number; completed: number; unavailable: number; failed: number; cancelled: number } }
export interface Evidence { side: 'MAIN' | 'REFERENCE'; blockIndex: number; field: 'BODY' | 'TABLE_CELL'; row: number | null; column: number | null;
  startCodePoint: number; endCodePoint: number; quote: string; heading: string | null; page: number | null }
export interface Review { revision: string; decision: Decision; reason: string; createdAt: string }
export interface Finding { findingId: string; type: string; subject: string; mainStatement: string; referenceStatement: string;
  mainRawValue: string | null; referenceRawValue: string | null; mainUnit: string | null; referenceUnit: string | null;
  mainComparator: string | null; referenceComparator: string | null; conditions: string[]; reason: string; needsReview: string[]; evidence: Evidence[]; reviews: Review[] }
export interface Pair { pairId: string; reference: Source; state: State; freshness: 'CURRENT' | 'NEEDS_RECHECK' | 'UNVERIFIABLE'; failureCode: string | null;
  usage: { usageStatus: 'KNOWN' | 'UNKNOWN' | 'NOT_INVOKED'; promptTokens: number | bigint | null; completionTokens: number | bigint | null;
    totalTokens: number | bigint | null; settlementStatus: 'NOT_REQUIRED' | 'RESERVED' | 'PENDING' | 'SETTLED' | 'REVIEW' }; findings: Finding[]; canReview: boolean }
export interface Detail { summary: Summary; pairs: Pair[] }
export interface Accepted { checkId: string; state: State; acceptedAt: string }
export interface Receipt { requestId: string; operation: string; state: string; resultCode: string | null; completedAt: string | null }
export interface Execution { requestId: string; checkId: string; state: State; finishedAt: string }
export type Intent = { kind: 'create'; body: { requestId: string; main: Selection; references: Selection[] } }
  | { kind: 'cancel' | 'delete'; checkId: string; body: { requestId: string } }
  | { kind: 'review'; checkId: string; findingId: string; body: { requestId: string; expectedRevision: string; decision: Decision; reason: string } };

export const root = '/api/knowledge-conflict-checks';
const states: State[] = ['PENDING', 'RUNNING', 'COMPLETED', 'INCOMPLETE', 'UNAVAILABLE', 'FAILED', 'CANCELLED'];
const decisions: Decision[] = ['CONFLICT', 'REASONABLE_DIFFERENCE', 'NEEDS_REVIEW'];
const errorCodes = ['IDENTITY_INVALID', 'FORBIDDEN_OR_NOT_FOUND', 'VALIDATION_FAILED', 'SELF_REFERENCE', 'DUPLICATE_REFERENCE',
  'REFERENCE_LIMIT_EXCEEDED', 'NO_PUBLISHED_VERSION', 'SOURCE_CHANGED', 'SOURCE_UNAVAILABLE', 'IDEMPOTENCY_CONFLICT', 'REQUEST_NOT_FOUND',
  'REQUEST_RETIRED', 'CAPACITY_EXHAUSTED', 'CHECK_NOT_TERMINAL', 'SETTLEMENT_PENDING', 'REVIEW_VERSION_CONFLICT', 'FEATURE_DISABLED', 'DEPENDENCY_UNAVAILABLE'];
export class ConflictError extends ApiError {
  constructor(status: number, public readonly code: string | null = null) {
    super(status);
    this.message = ({ SOURCE_CHANGED: '来源版本或适用期已变化，请重新核对选择。', REVIEW_VERSION_CONFLICT: '复核已被其他页面修改，请重读后确认。',
      SETTLEMENT_PENDING: '额度尚待确认，暂不能提前删除。', CHECK_NOT_TERMINAL: '检查尚未结束，请先取消并等待收尾。',
      FEATURE_DISABLED: '新的冲突检查暂未开放。', REQUEST_RETIRED: '原请求内容已经清理，不能再次生成。',
      CAPACITY_EXHAUSTED: '检查容量已满，请稍后再确认。' } as Record<string, string>)[code ?? ''] ?? this.message;
  }
}
function require(value: unknown): asserts value { if (!value) throw new ConflictError(503); }
function object(value: unknown): Record<string, any> { require(value && typeof value === 'object' && !Array.isArray(value)); return value as Record<string, any>; }
function id(value: unknown): string { require(typeof value === 'string'); return positiveId(value); }
function version(value: unknown): string { require(typeof value === 'string' && /^(0|[1-9]\d{0,18})$/.test(value) && BigInt(value) <= 9223372036854775807n); return value; }
function text(value: unknown, max = 4000): string { require(typeof value === 'string' && [...value].length <= max); return value; }
function date(value: unknown, nullable = false): void { require(nullable && value === null || typeof value === 'string' && Number.isFinite(Date.parse(value))); }
function array(value: unknown, max: number): any[] { require(Array.isArray(value) && value.length <= max); return value; }
function choice<T extends string>(value: unknown, options: readonly T[]): T { require(typeof value === 'string' && options.includes(value as T)); return value as T; }
function source(value: unknown): Source {
  const row = object(value); id(row.documentId); id(row.versionId); version(row.applicabilityRevision); text(row.title); text(row.spaceName);
  choice(row.applicabilityKind, ['UNDECLARED', 'OPEN_ENDED', 'DATE']); date(row.effectiveFrom, true); date(row.effectiveUntil, true);
  require(row.versionNo === null || Number.isSafeInteger(row.versionNo)); return row as Source;
}
function summary(value: unknown): Summary {
  const row = object(value); id(row.checkId); source(row.main); choice(row.state, states); date(row.createdAt); date(row.finishedAt, true); date(row.contentExpiresAt, true);
  const counts = object(row.visiblePairs); for (const key of ['total', 'pending', 'running', 'completed', 'unavailable', 'failed', 'cancelled']) require(Number.isInteger(counts[key]) && counts[key] >= 0 && counts[key] <= 5);
  return row as Summary;
}
function review(value: unknown): Review {
  const row = object(value); id(row.revision); choice(row.decision, decisions); text(row.reason, 2000); date(row.createdAt); return row as Review;
}
function finding(value: unknown): Finding {
  const row = object(value); id(row.findingId); choice(row.type, ['AMOUNT', 'RATIO', 'QUANTITY', 'DATE', 'DEADLINE']);
  for (const key of ['subject', 'mainStatement', 'referenceStatement', 'reason']) text(row[key]);
  for (const key of ['mainRawValue', 'referenceRawValue', 'mainUnit', 'referenceUnit', 'mainComparator', 'referenceComparator']) if (row[key] !== null) text(row[key]);
  for (const key of ['conditions', 'needsReview']) array(row[key], 8).forEach(item => text(item));
  array(row.evidence, 16).forEach(item => { const evidence = object(item); choice(evidence.side, ['MAIN', 'REFERENCE']); choice(evidence.field, ['BODY', 'TABLE_CELL']); text(evidence.quote, 512);
    for (const key of ['blockIndex', 'startCodePoint', 'endCodePoint']) require(Number.isSafeInteger(evidence[key]) && evidence[key] >= 0);
    for (const key of ['row', 'column', 'page']) require(evidence[key] === null || Number.isSafeInteger(evidence[key]) && evidence[key] >= 0);
    require(evidence.endCodePoint > evidence.startCodePoint); if (evidence.heading !== null) text(evidence.heading);
  });
  array(row.reviews, 10000).forEach(review); return row as Finding;
}
function detail(value: unknown): Detail {
  const row = object(value); summary(row.summary);
  array(row.pairs, 5).forEach(item => {
    const pair = object(item); id(pair.pairId); source(pair.reference); choice(pair.state, states); choice(pair.freshness, ['CURRENT', 'NEEDS_RECHECK', 'UNVERIFIABLE']);
    require(typeof pair.canReview === 'boolean'); if (pair.failureCode !== null) text(pair.failureCode, 80);
    const usage = object(pair.usage); choice(usage.usageStatus, ['KNOWN', 'UNKNOWN', 'NOT_INVOKED']); choice(usage.settlementStatus, ['NOT_REQUIRED', 'RESERVED', 'PENDING', 'SETTLED', 'REVIEW']);
    for (const key of ['promptTokens', 'completionTokens', 'totalTokens']) require(usage.usageStatus === 'KNOWN'
      ? (typeof usage[key] === 'bigint' || Number.isSafeInteger(usage[key])) && usage[key] >= 0 : usage[key] === null);
    if (usage.usageStatus === 'KNOWN') require(BigInt(usage.promptTokens) + BigInt(usage.completionTokens) === BigInt(usage.totalTokens));
    array(pair.findings, 32).forEach(finding);
    require(pair.state === 'COMPLETED' || pair.findings.length === 0);
    require(pair.freshness !== 'UNVERIFIABLE' || pair.findings.length === 0);
    require(!pair.canReview || pair.freshness === 'CURRENT' && pair.state === 'COMPLETED');
  });
  return row as Detail;
}
function page<T>(value: unknown, parseItem: (item: unknown) => T): Page<T> {
  const row = object(value); const items = array(row.items, 100).map(parseItem); require(typeof row.hasMore === 'boolean');
  require(row.hasMore ? typeof row.nextCursor === 'string' && /^[A-Za-z0-9_-]{1,2731}$/.test(row.nextCursor) : row.nextCursor === null);
  return { items, hasMore: row.hasMore, nextCursor: row.nextCursor };
}
export function requestId(value: unknown): string { require(typeof value === 'string' && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(value)); return value; }
async function body(response: Response): Promise<any> {
  require(response.headers.get('Content-Type')?.includes('application/json') && response.body);
  const reader = response.body.getReader(), chunks: Uint8Array[] = []; let size = 0;
  try { for (;;) { const next = await reader.read(); if (next.done) break; size += next.value.length;
    if (size > 4 * 1024 * 1024) { await reader.cancel(); throw new ConflictError(503); } chunks.push(next.value); } }
  finally { reader.releaseLock(); }
  const bytes = new Uint8Array(size); let offset = 0; for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.length; }
  const encoded = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
  const stack: Array<{ object: boolean; key: boolean; seen: Set<string> }> = [];
  for (const match of encoded.matchAll(/"(?:\\[\s\S]|[^"\\])*"|[{}\[\],:]/g)) {
    const token = match[0], current = stack.at(-1);
    if (token === '{' || token === '[') { require(stack.length < 32); stack.push({ object: token === '{', key: token === '{', seen: new Set() }); }
    else if (token === '}' || token === ']') stack.pop();
    else if (current?.object && token === ':') current.key = false;
    else if (current?.object && token === ',') current.key = true;
    else if (current?.object && current.key && token.startsWith('"')) { const key = JSON.parse(token); require(!current.seen.has(key)); current.seen.add(key); }
  }
  return parse(encoded, undefined, token => {
    const value = parseNumberAndBigInt(token);
    return typeof value === 'bigint' && value <= BigInt(Number.MAX_SAFE_INTEGER) && value >= BigInt(Number.MIN_SAFE_INTEGER) ? Number(value) : value;
  });
}
async function call<T>(session: Session, path: string, signal: AbortSignal, validate: (value: unknown) => T, payload?: unknown): Promise<T> {
  const epoch = session.getSnapshot().epoch;
  if (session.getSnapshot().phase !== 'ready') throw new ConflictError(401);
  const stale = () => signal.aborted || epoch !== session.getSnapshot().epoch || session.getSnapshot().phase !== 'ready';
  try {
    const response = await session.send(path, { signal: AbortSignal.any([signal, AbortSignal.timeout(15000)]), cache: 'no-store', ...(payload === undefined ? {} : { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: encodeJson(payload) }) });
    const value = await body(response); if (stale()) throw new DOMException('请求已停止', 'AbortError');
    if (!response.ok) throw new ConflictError(response.status, errorCodes.includes(value?.data?.errorCode) ? value.data.errorCode : null);
    require(response.status === 200 && value?.code === 200); return validate(value.data);
  } catch (error) {
    if (stale()) throw new DOMException('请求已停止', 'AbortError');
    if (error instanceof ConflictError) throw error;
    throw new ConflictError(payload === undefined ? 503 : 0);
  }
}
export function candidates(session: Session, role: 'MAIN' | 'REFERENCE', keyword: string, cursor: string | null, signal: AbortSignal) {
  if ([...keyword].length > 100) throw new ConflictError(400);
  const query = new URLSearchParams({ role, keyword, limit: '20' }); if (cursor) query.set('cursor', cursor);
  return call(session, `${root}/candidates?${query}`, signal, value => page(value, source));
}
export function fixedCandidate(session: Session, role: 'MAIN' | 'REFERENCE', documentId: string, versionId: string, signal: AbortSignal) {
  const path = `${root}/candidates/${positiveId(documentId)}/versions/${positiveId(versionId)}?role=${role}`;
  return call(session, path, signal, source);
}
export function history(session: Session, cursor: string | null, signal: AbortSignal) {
  return call(session, `${root}?limit=20${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`, signal, value => page(value, summary));
}
export function getDetail(session: Session, checkId: string, signal: AbortSignal) { return call(session, `${root}/${positiveId(checkId)}`, signal, detail); }
export function command(session: Session, uuid: string, signal: AbortSignal) {
  return call(session, `${root}/commands/${requestId(uuid)}`, signal, value => { const row = object(value); require(row.requestId === uuid); text(row.operation, 20);
    choice(row.state, ['ACCEPTED', 'COMPLETED', 'REJECTED', 'CONTENT_ERASED']); date(row.completedAt, true); return row as Receipt; });
}
export function selection(source: Source): Selection { return { documentId: source.documentId, versionId: source.versionId, applicabilityRevision: source.applicabilityRevision }; }
export async function submit(session: Session, intent: Intent, signal: AbortSignal): Promise<Accepted | Execution | Receipt | Review> {
  requestId(intent.body.requestId);
  if (intent.kind === 'create') {
    const { main, references } = intent.body; const sources = [main, ...references];
    if (references.length < 1 || references.length > 5 || new Set(sources.map(item => item.documentId)).size !== sources.length) throw new ConflictError(400);
    sources.forEach(item => { id(item.documentId); id(item.versionId); version(item.applicabilityRevision); });
    const pick = (item: Selection) => ({ documentId: item.documentId, versionId: item.versionId, applicabilityRevision: item.applicabilityRevision });
    return call(session, root, signal, value => { const row = object(value); id(row.checkId); choice(row.state, states); date(row.acceptedAt); return row as Accepted; },
      { requestId: intent.body.requestId, main: pick(main), references: references.map(pick) });
  }
  const base = `${root}/${positiveId(intent.checkId)}`;
  if (intent.kind === 'review') {
    version(intent.body.expectedRevision); choice(intent.body.decision, decisions);
    if (!intent.body.reason.trim() || [...intent.body.reason].length > 2000) throw new ConflictError(400);
    return call(session, `${base}/findings/${positiveId(intent.findingId)}/reviews`, signal, review, intent.body);
  }
  return call(session, `${base}/${intent.kind === 'cancel' ? 'cancel' : 'content-deletion'}`, signal, value => {
    const row = object(value); require(row.requestId === intent.body.requestId);
    if (intent.kind === 'cancel') { require(row.checkId === intent.checkId); choice(row.state, ['COMPLETED', 'INCOMPLETE', 'CANCELLED']); date(row.finishedAt); }
    else require(row.state === 'CONTENT_ERASED'); return row as Execution | Receipt;
  }, intent.body);
}
