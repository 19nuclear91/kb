import { ApiError, positiveId, readJson } from '../api';
import type { Session } from '../session';

export interface HealthScanOverview {
  spaceId: string;
  latestAttempt: { scanId: string; status: 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';
    acceptedAt: string; startedAt: string | null; finishedAt: string | null } | null;
  latestSuccessfulScan: { scanId: string; completedAt: string } | null;
}

export interface HealthScanCandidates {
  spaceId: string;
  scanId: string | null;
  completedAt: string | null;
  available: boolean;
  candidates: Array<{ leftDocumentId: string; leftVersionId: string; leftTitle: string;
    rightDocumentId: string; rightVersionId: string; rightTitle: string; stale: boolean }>;
}

export interface HealthScanReceipt {
  scanId: string;
  spaceId: string;
  status: 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';
  acceptedAt: string;
  replayed: boolean;
}

type HealthScanState = HealthScanReceipt['status'];

const broken = (): never => { throw new ApiError(503); };
function object(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return broken();
  return value as Record<string, unknown>;
}
function exact(row: Record<string, unknown>, keys: string[]) {
  if (Object.keys(row).length !== keys.length || keys.some(key => !Object.hasOwn(row, key))) broken();
}
function text(value: unknown): string { return typeof value === 'string' ? value : broken(); }
function uuid(value: unknown): string {
  const result = text(value);
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(result)) broken();
  return result;
}
function validCalendarDate(value: string) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const parsed = new Date(`${value}T00:00:00Z`);
  return Number.isFinite(parsed.getTime()) && parsed.toISOString().slice(0, 10) === value;
}
function timestamp(value: unknown): string {
  const result = text(value);
  if (!/^\d{4}-\d{2}-\d{2}T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d{1,9})?(?:Z|[+-](?:0\d|1[0-7]):[0-5]\d|[+-]18:00)$/.test(result)
      || !validCalendarDate(result.slice(0, 10)) || !Number.isFinite(Date.parse(result))) broken();
  return result;
}
function nullableTimestamp(value: unknown): string | null { return value === null ? null : timestamp(value); }
function status(value: unknown): HealthScanState {
  if (value === 'QUEUED' || value === 'RUNNING' || value === 'SUCCEEDED' || value === 'FAILED' || value === 'CANCELLED') return value;
  return broken();
}
function parseOverview(value: unknown, spaceId: string): HealthScanOverview {
  const row = object(value);
  exact(row, ['spaceId', 'latestAttempt', 'latestSuccessfulScan']);
  if (positiveId(row.spaceId) !== spaceId) broken();
  let latestAttempt: HealthScanOverview['latestAttempt'] = null;
  if (row.latestAttempt !== null) {
    const attempt = object(row.latestAttempt);
    exact(attempt, ['scanId', 'status', 'acceptedAt', 'startedAt', 'finishedAt']);
    latestAttempt = { scanId: uuid(attempt.scanId), status: status(attempt.status), acceptedAt: timestamp(attempt.acceptedAt),
      startedAt: nullableTimestamp(attempt.startedAt), finishedAt: nullableTimestamp(attempt.finishedAt) };
    if (latestAttempt.status === 'QUEUED' && (latestAttempt.startedAt !== null || latestAttempt.finishedAt !== null)
        || latestAttempt.status === 'RUNNING' && (latestAttempt.startedAt === null || latestAttempt.finishedAt !== null)
        || !['QUEUED', 'RUNNING'].includes(latestAttempt.status) && latestAttempt.finishedAt === null) broken();
  }
  let latestSuccessfulScan: HealthScanOverview['latestSuccessfulScan'] = null;
  if (row.latestSuccessfulScan !== null) {
    const scan = object(row.latestSuccessfulScan);
    exact(scan, ['scanId', 'completedAt']);
    latestSuccessfulScan = { scanId: uuid(scan.scanId), completedAt: timestamp(scan.completedAt) };
  }
  return { spaceId, latestAttempt, latestSuccessfulScan };
}
function parseCandidates(value: unknown, spaceId: string): HealthScanCandidates {
  const row = object(value);
  exact(row, ['spaceId', 'scanId', 'completedAt', 'available', 'candidates']);
  if (positiveId(row.spaceId) !== spaceId) broken();
  const available = typeof row.available === 'boolean' ? row.available : broken();
  const candidateRows: unknown[] = Array.isArray(row.candidates) ? row.candidates : broken();
  if (candidateRows.length > 10_000) broken();
  const scanId = row.scanId === null ? null : uuid(row.scanId);
  const completedAt = nullableTimestamp(row.completedAt);
  if (available !== (scanId !== null && completedAt !== null) || !available && candidateRows.length !== 0) broken();
  const candidates = candidateRows.map((value: unknown) => {
    const candidate = object(value);
    exact(candidate, ['leftDocumentId', 'leftVersionId', 'leftTitle', 'rightDocumentId', 'rightVersionId', 'rightTitle', 'stale']);
    const stale = typeof candidate.stale === 'boolean' ? candidate.stale : broken();
    const leftDocumentId = positiveId(candidate.leftDocumentId), leftVersionId = positiveId(candidate.leftVersionId);
    const rightDocumentId = positiveId(candidate.rightDocumentId), rightVersionId = positiveId(candidate.rightVersionId);
    const leftTitle = text(candidate.leftTitle), rightTitle = text(candidate.rightTitle);
    if (BigInt(leftDocumentId) >= BigInt(rightDocumentId) || !leftTitle.trim() || !rightTitle.trim()
        || [...leftTitle].length > 300 || [...rightTitle].length > 300 || /\p{Cc}/u.test(leftTitle + rightTitle)) broken();
    return { leftDocumentId, leftVersionId, leftTitle, rightDocumentId, rightVersionId, rightTitle, stale };
  });
  return { spaceId, scanId, completedAt, available, candidates };
}
function parseReceipt(value: unknown, spaceId: string): HealthScanReceipt {
  const row = object(value);
  exact(row, ['scanId', 'spaceId', 'status', 'acceptedAt', 'replayed']);
  if (positiveId(row.spaceId) !== spaceId) broken();
  const replayed = typeof row.replayed === 'boolean' ? row.replayed : broken();
  return { scanId: uuid(row.scanId), spaceId, status: status(row.status), acceptedAt: timestamp(row.acceptedAt), replayed };
}

async function send(session: Session, path: string, init: RequestInit, signal: AbortSignal, epoch: number) {
  const response = await session.send(path, { ...init, signal }, false, false);
  if (signal.aborted || epoch !== session.getSnapshot().epoch) {
    void response.body?.cancel().catch(() => {});
    throw new DOMException('请求已停止', 'AbortError');
  }
  if (!response.ok) {
    const reason = response.headers.get('X-Kb-Health-Error');
    await response.body?.cancel().catch(() => {});
    throw new ApiError(response.status === 405 || response.status === 404 && reason !== 'NOT_FOUND' ? 503 : response.status);
  }
  return response;
}

export async function healthScanOverview(session: Session, spaceId: string, signal: AbortSignal): Promise<HealthScanOverview> {
  positiveId(spaceId);
  const epoch = session.getSnapshot().epoch;
  const response = await send(session, `/api/admin/spaces/${spaceId}/health-scans`, { method: 'GET' }, signal, epoch);
  return parseOverview(await readJson<unknown>(response), spaceId);
}

export async function healthScanCandidates(session: Session, spaceId: string, signal: AbortSignal): Promise<HealthScanCandidates> {
  positiveId(spaceId);
  const epoch = session.getSnapshot().epoch;
  const response = await send(session, `/api/admin/spaces/${spaceId}/health-scans/current/candidates`, { method: 'GET' }, signal, epoch);
  return parseCandidates(await readJson<unknown>(response), spaceId);
}

export async function startHealthScan(session: Session, spaceId: string, signal: AbortSignal): Promise<HealthScanReceipt> {
  positiveId(spaceId);
  const epoch = session.getSnapshot().epoch;
  const response = await send(session, `/api/admin/spaces/${spaceId}/health-scans`, {
    method: 'POST', headers: { 'X-Request-Id': crypto.randomUUID() },
  }, signal, epoch);
  return parseReceipt(await readJson<unknown>(response), spaceId);
}
