import { isAbort } from '../api';
import type { Session } from '../session';
import { CardError } from './protocol';
import { readCardResponse } from './api';
import { ImpactProtocolError, impactTaskChanges, impactDocuments, impactTaskHistory, impactId, impactMine, impactSpaceId, impactStatus, impactTask } from './impactProtocol';
import type { ImpactDocumentPage, ImpactHistory, ImpactItem, ImpactPage, ImpactTask, ImpactTaskPage, ImpactChange } from './impactProtocol';

const base = '/api/answer-cards/impacts';
function query(values: Record<string, string | number | null | undefined>): string {
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(values)) if (value != null) params.set(key, String(value));
  return params.size ? `?${params}` : '';
}
async function call<T>(session: Session, path: string, signal: AbortSignal, decode: (value: unknown) => T): Promise<T> {
  const state = session.getSnapshot();
  if (state.phase !== 'ready') throw new CardError(state.phase === 'anonymous' ? 401 : state.phase === 'password' ? 403 : 503);
  const epoch = state.epoch, stale = () => signal.aborted || session.getSnapshot().epoch !== epoch || session.getSnapshot().phase !== 'ready';
  let response: Response;
  try { response = await session.send(path, { signal, cache: 'no-store' }); }
  catch (error) { if (isAbort(error)) throw error; throw new CardError(503); }
  if (stale()) { await response.body?.cancel().catch(() => {}); throw new DOMException('请求已停止', 'AbortError'); }
  if (!response.ok) { await response.body?.cancel().catch(() => {}); throw new CardError(response.status); }
  try {
    if (response.status !== 200) throw new ImpactProtocolError();
    const value = decode(await readCardResponse(response, 8 * 1024 * 1024));
    if (stale()) throw new DOMException('请求已停止', 'AbortError');
    return value;
  } catch (error) { if (stale() || isAbort(error)) throw new DOMException('请求已停止', 'AbortError'); throw new ImpactProtocolError(); }
}
function paging(cursor: string | null | undefined, limit = 20) {
  if (!Number.isInteger(limit) || limit < 1 || limit > 100 || (cursor != null && (typeof cursor !== 'string' || !/^[A-Za-z0-9_-]{1,2731}$/.test(cursor)))) throw new CardError(400);
  return { cursor: cursor ?? null, limit };
}
function requestId(value: unknown): string { try { return impactId(value); } catch { throw new CardError(400); } }
function requestSpace(value: unknown): string | null { try { return impactSpaceId(value); } catch { throw new CardError(400); } }
function requestStatus(value: unknown): string | null {
  if (value !== null && (typeof value !== 'string' || !['PENDING', 'EDITING', 'IN_REVIEW', 'BLOCKED', 'COMPLETED'].includes(value))) throw new CardError(400);
  return impactStatus(value);
}
export const impactApi = {
  documents(session: Session, documentId: string, versionId: string, status: string | null, cursor: string | null, signal: AbortSignal): Promise<ImpactDocumentPage> {
    const document = requestId(documentId), version = requestId(versionId), state = requestStatus(status);
    return call(session, `${base}/documents/${document}/versions/${version}${query({ status: state, ...paging(cursor) })}`, signal, value => impactDocuments(value, document, version, state));
  },
  async mine(session: Session, spaceId: string | null, status: string | null, cursor: string | null, signal: AbortSignal): Promise<ImpactPage<ImpactItem>> {
    const space = requestSpace(spaceId), state = requestStatus(status);
    return call(session, `${base}/mine${query({ spaceId: space, status: state, ...paging(cursor) })}`, signal, value => impactMine(value, space, state));
  },
  task(session: Session, taskId: string, signal: AbortSignal): Promise<ImpactTask> {
    const id = requestId(taskId); return call(session, `${base}/tasks/${id}`, signal, value => impactTask(value, id));
  },
  changes(session: Session, taskId: string, cursor: string | null, signal: AbortSignal): Promise<ImpactTaskPage<ImpactChange>> {
    const id = requestId(taskId); return call(session, `${base}/tasks/${id}/changes${query(paging(cursor))}`, signal, value => impactTaskChanges(value, id));
  },
  history(session: Session, taskId: string, cursor: string | null, signal: AbortSignal): Promise<ImpactTaskPage<ImpactHistory>> {
    const id = requestId(taskId); return call(session, `${base}/tasks/${id}/history${query(paging(cursor))}`, signal, value => impactTaskHistory(value, id));
  },
};
