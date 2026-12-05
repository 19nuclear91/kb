import { ApiError, encodeJson, positiveId, readJson } from '../../api';
import type { Session } from '../../session';

export const TOPIC_VERSION = 'TOPIC_RESEARCH_V1';
export type ScopeType = 'SPACES' | 'DOCUMENTS';
export interface TopicOptions { protocolVersion: typeof TOPIC_VERSION; enabled: boolean; maxSpaces: number; maxDocuments: number }
export interface Candidate { id: string; label: string; spaceName: string | null }
export interface Candidates { protocolVersion: typeof TOPIC_VERSION; items: Candidate[]; hasMore: boolean; nextCursor: string | null }
export interface Member { ordinal: number; status: 'AVAILABLE' | 'UNAVAILABLE'; id: string | null; label: string | null }
export interface TopicScope { protocolVersion: typeof TOPIC_VERSION; conversationId: string; scopeType: ScopeType; members: Member[]; asOf: string }
export interface Created { protocolVersion: typeof TOPIC_VERSION; conversationId: string; replayed: boolean }
export type CreateTopic = { title: string; requestId: string } & ({ scopeType: 'SPACES'; spaceIds: string[] } | { scopeType: 'DOCUMENTS'; documentIds: string[] });

function object(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new ApiError(503);
  return value as Record<string, unknown>;
}
function version(value: unknown) {
  const data = object(value);
  if (data.protocolVersion !== TOPIC_VERSION) throw new ApiError(503);
  return data;
}
function id(value: unknown): string {
  if (typeof value !== 'string') throw new ApiError(503);
  try { return positiveId(value); } catch { throw new ApiError(503); }
}
function label(value: unknown): string {
  if (typeof value !== 'string' || !value || value.length > 4000) throw new ApiError(503);
  return value;
}
export function parseOptions(value: unknown): TopicOptions {
  const data = version(value);
  if (typeof data.enabled !== 'boolean' || !Number.isInteger(data.maxSpaces) || Number(data.maxSpaces) < 1 || Number(data.maxSpaces) > 5
    || !Number.isInteger(data.maxDocuments) || Number(data.maxDocuments) < 1 || Number(data.maxDocuments) > 50) throw new ApiError(503);
  return data as unknown as TopicOptions;
}
export function parseCandidates(value: unknown, type: ScopeType): Candidates {
  const data = version(value);
  if (!Array.isArray(data.items) || data.items.length > 100 || typeof data.hasMore !== 'boolean'
    || (data.hasMore ? typeof data.nextCursor !== 'string' || !data.nextCursor || data.nextCursor.length > 4096 : data.nextCursor !== null)) throw new ApiError(503);
  const items = data.items.map(value => {
    const entry = object(value);
    if (type === 'SPACES' && entry.spaceName !== null) throw new ApiError(503);
    return { id: id(entry.id), label: label(entry.label), spaceName: type === 'SPACES' ? null : label(entry.spaceName) };
  });
  if (new Set(items.map(item => item.id)).size !== items.length || (data.hasMore && !items.length)) throw new ApiError(503);
  return { protocolVersion: TOPIC_VERSION, items, hasMore: data.hasMore, nextCursor: data.nextCursor as string | null };
}
export function parseScope(value: unknown, conversationId: string): TopicScope {
  const data = version(value);
  if (id(data.conversationId) !== conversationId || !['SPACES', 'DOCUMENTS'].includes(String(data.scopeType))
    || !Array.isArray(data.members) || !data.members.length || data.members.length > (data.scopeType === 'SPACES' ? 5 : 50)
    || typeof data.asOf !== 'string' || !Number.isFinite(Date.parse(data.asOf))) throw new ApiError(503);
  const members: Member[] = data.members.map((value, ordinal) => {
    const item = object(value);
    if (item.ordinal !== ordinal) throw new ApiError(503);
    if (item.status === 'UNAVAILABLE' && item.id === null && item.label === null) return { ordinal, status: 'UNAVAILABLE', id: null, label: null };
    if (item.status !== 'AVAILABLE') throw new ApiError(503);
    return { ordinal, status: 'AVAILABLE', id: id(item.id), label: label(item.label) };
  });
  const ids = members.flatMap(member => member.id ? [member.id] : []);
  if (new Set(ids).size !== ids.length) throw new ApiError(503);
  return { protocolVersion: TOPIC_VERSION, conversationId, scopeType: data.scopeType as ScopeType, members, asOf: data.asOf };
}
export function parseCreated(value: unknown, status: number): Created {
  const data = version(value);
  if (![200, 201].includes(status) || typeof data.replayed !== 'boolean' || data.replayed !== (status === 200)) throw new ApiError(503);
  return { protocolVersion: TOPIC_VERSION, conversationId: id(data.conversationId), replayed: data.replayed };
}
export async function options(session: Session, signal: AbortSignal) {
  return parseOptions(await session.json('/api/conversations/topic-options', { signal }));
}
export async function candidates(session: Session, type: ScopeType, keyword: string, cursor: string | null, signal: AbortSignal) {
  return parseCandidates(await session.post(`/api/conversations/topic-candidates/${type === 'SPACES' ? 'spaces' : 'documents'}`,
    { keyword, limit: 20, ...(cursor ? { cursor } : {}) }, true, signal), type);
}
export async function scope(session: Session, conversationId: string, signal: AbortSignal) {
  return parseScope(await session.json(`/api/conversations/${positiveId(conversationId)}/topic-scope`, { signal }), conversationId);
}
export async function create(session: Session, input: CreateTopic, signal: AbortSignal) {
  const epoch = session.getSnapshot().epoch;
  const response = await session.send('/api/conversations/topics', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: encodeJson(input), signal });
  const result = parseCreated(await readJson(response), response.status);
  if (signal.aborted || epoch !== session.getSnapshot().epoch) throw new DOMException('请求已停止', 'AbortError');
  return result;
}
