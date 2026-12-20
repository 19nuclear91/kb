import { CardError, date, id, object as obj, person, text } from './protocol';
import type { Person } from './types';

export type ImpactStatus = 'PENDING' | 'EDITING' | 'IN_REVIEW' | 'BLOCKED' | 'COMPLETED';
export const impactLabels: Record<ImpactStatus, string> = { PENDING: '待复核', EDITING: '修订中', IN_REVIEW: '审核中', BLOCKED: '处理受阻', COMPLETED: '已完成' };
export const changeLabels = { PUBLICATION: '正式换版', APPLICABILITY: '适用期更正', INITIALIZATION: '历史初始化' };
export type Coverage = 'PENDING' | 'COMPLETE';
export type ChangeType = 'PUBLICATION' | 'APPLICABILITY' | 'INITIALIZATION';
export interface ImpactPage<T> { items: T[]; hasMore: boolean; nextCursor: string | null; asOfDate: string }
export interface ImpactTaskPage<T> extends ImpactPage<T> { taskId: string }
export interface ImpactDeclaration { effectiveFrom: string | null; untilKind: 'UNDECLARED' | 'OPEN_ENDED' | 'DATE'; effectiveUntil: string | null }
export interface ImpactSource {
  documentId: string; title: string; originalVersionId: string; originalVersionNo: string;
  targetVersionId: string; targetVersionNo: string; originalApplicabilityVersion: string;
  targetApplicabilityVersion: string; changeCount: number; firstImpactAt: string | null; lastImpactAt: string | null;
  initialized: boolean; changeTypes: ChangeType[];
  originalDates: ImpactDeclaration; targetDates: ImpactDeclaration;
}
export interface ImpactItem {
  taskId: string; cardId: string; spaceId: string; question: string; status: ImpactStatus; originalRevisionId: string;
  changeCount: number; firstImpactAt: string; lastImpactAt: string; initialized: boolean; matchedChangeTypes: ChangeType[]; sources: ImpactSource[];
}
export interface ImpactDocumentPage extends ImpactPage<ImpactItem> {
  documentId: string; versionId: string; coverage: Coverage; statusCounts: Record<ImpactStatus, string>;
}
export interface ImpactChange {
  changeId: string; documentId: string; changeType: ChangeType; eventAt: string; recordedAt: string;
  baseVersionId: string | null; targetVersionId: string | null; baseApplicabilityVersion: string | null;
  targetApplicabilityVersion: string | null; initialized: boolean;
}
export interface ImpactHistory {
  historyId: string; type: string; occurredAt: string; recordedAt: string; summary: string;
  revisionId: string | null; roundNo: string | null;
}
export interface ImpactTask {
  taskId: string; cardId: string; spaceId: string; question: string; status: ImpactStatus; originalRevisionId: string;
  createdAt: string; initialized: boolean; blocker: string | null; completedRevisionId: string | null;
  completedRoundNo: string | null; completedAt: string | null; reviewSourceChanged: boolean;
  responsible: Person | null;
  completedAvailability: 'AVAILABLE' | 'SOURCE_CHANGED' | 'NOT_YET_EFFECTIVE' | 'EXPIRED' | 'HISTORICAL' | null;
  sources: ImpactSource[];
}
export class ImpactProtocolError extends CardError {
  constructor() { super(503); this.message = '变更影响响应与请求不符或服务版本不受支持，无法确认结果。'; }
}
const fail = (): never => { throw new ImpactProtocolError(); };
function time(value: unknown): string {
  if (typeof value !== 'string' || !/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,9})?(?:Z|[+-]\d\d:\d\d)$/.test(value) || !Number.isFinite(Date.parse(value))) return fail();
  date(value.slice(0, 10));
  if (value.slice(11, 13) > '23') return fail();
  return value;
}
function nullable<T>(value: unknown, parse: (value: unknown) => T): T | null { return value === null ? null : parse(value); }
function status(value: unknown): ImpactStatus { if (typeof value === 'string' && ['PENDING', 'EDITING', 'IN_REVIEW', 'BLOCKED', 'COMPLETED'].includes(value)) return value as ImpactStatus; return fail(); }
function changeType(value: unknown): ChangeType { if (typeof value === 'string' && ['PUBLICATION', 'APPLICABILITY', 'INITIALIZATION'].includes(value)) return value as ChangeType; return fail(); }
function declaration(value: unknown): ImpactDeclaration {
  const row = obj(value, ['effectiveFrom', 'untilKind', 'effectiveUntil']);
  const untilKind = row.untilKind;
  if (typeof untilKind !== 'string' || !['UNDECLARED', 'OPEN_ENDED', 'DATE'].includes(untilKind)) return fail();
  const result = { effectiveFrom: nullable(row.effectiveFrom, date), untilKind: untilKind as ImpactDeclaration['untilKind'], effectiveUntil: nullable(row.effectiveUntil, date) };
  if ((result.untilKind === 'DATE') !== (result.effectiveUntil !== null) || result.effectiveFrom && result.effectiveUntil && result.effectiveFrom > result.effectiveUntil) return fail();
  return result;
}
function source(value: unknown): ImpactSource {
  const row = obj(value, ['documentId', 'title', 'originalVersionId', 'originalVersionNo', 'targetVersionId', 'targetVersionNo', 'originalApplicabilityVersion', 'targetApplicabilityVersion', 'changeCount', 'firstImpactAt', 'lastImpactAt', 'initialized', 'changeTypes', 'originalDates', 'targetDates']);
  if (!Number.isSafeInteger(row.changeCount) || (row.changeCount as number) < 0 || typeof row.initialized !== 'boolean' || !Array.isArray(row.changeTypes) || row.changeTypes.length > 3) return fail();
  const result = { documentId: id(row.documentId), title: text(row.title, 2000), originalVersionId: id(row.originalVersionId), originalVersionNo: id(row.originalVersionNo),
    targetVersionId: id(row.targetVersionId), targetVersionNo: id(row.targetVersionNo), originalApplicabilityVersion: id(row.originalApplicabilityVersion, true),
    targetApplicabilityVersion: id(row.targetApplicabilityVersion, true), changeCount: row.changeCount as number, firstImpactAt: nullable(row.firstImpactAt, time),
    lastImpactAt: nullable(row.lastImpactAt, time), initialized: row.initialized, changeTypes: row.changeTypes.map(changeType),
    originalDates: declaration(row.originalDates), targetDates: declaration(row.targetDates) };
  if (result.changeCount === 0 ? result.firstImpactAt !== null || result.lastImpactAt !== null || result.changeTypes.length !== 0 || result.initialized
    : result.firstImpactAt === null || result.lastImpactAt === null || result.changeTypes.length === 0) return fail();
  if ((result.targetVersionId === result.originalVersionId) !== (result.targetVersionNo === result.originalVersionNo)
    || result.initialized !== result.changeTypes.includes('INITIALIZATION') || result.changeCount < result.changeTypes.length
    || new Set(result.changeTypes).size !== result.changeTypes.length) return fail();
  return result;
}
function item(value: unknown): ImpactItem {
  const row = obj(value, ['taskId', 'cardId', 'spaceId', 'question', 'status', 'originalRevisionId', 'changeCount', 'firstImpactAt', 'lastImpactAt', 'initialized', 'matchedChangeTypes', 'sources']);
  if (!Array.isArray(row.matchedChangeTypes) || row.matchedChangeTypes.length > 3 || new Set(row.matchedChangeTypes).size !== row.matchedChangeTypes.length) return fail();
  if (!Number.isSafeInteger(row.changeCount) || (row.changeCount as number) < 1 || typeof row.initialized !== 'boolean' || !Array.isArray(row.sources) || !row.sources.length || row.sources.length > 10) return fail();
  const result = { taskId: id(row.taskId), cardId: id(row.cardId), spaceId: id(row.spaceId), question: text(row.question, 256), status: status(row.status), originalRevisionId: id(row.originalRevisionId),
    changeCount: row.changeCount as number, firstImpactAt: time(row.firstImpactAt), lastImpactAt: time(row.lastImpactAt), initialized: row.initialized, matchedChangeTypes: row.matchedChangeTypes.map(changeType), sources: row.sources.map(source) };
  if (new Set(result.sources.map(value => value.documentId)).size !== result.sources.length
    || result.sources.some(source => source.initialized) !== result.initialized
    || result.sources.reduce((sum, source) => sum + source.changeCount, 0) !== result.changeCount) return fail();
  return result;
}
function page<T>(value: unknown, parse: (value: unknown) => T, key: (value: T) => string): ImpactPage<T> {
  const row = obj(value, ['items', 'hasMore', 'nextCursor', 'asOfDate']);
  if (!Array.isArray(row.items) || row.items.length > 20 || typeof row.hasMore !== 'boolean' || !(row.nextCursor === null || typeof row.nextCursor === 'string' && /^[A-Za-z0-9_-]{1,2731}$/.test(row.nextCursor))) return fail();
  const items = row.items.map(parse);
  if (new Set(items.map(key)).size !== items.length || (row.hasMore ? !items.length || row.nextCursor === null : row.nextCursor !== null)) return fail();
  return { items, hasMore: row.hasMore, nextCursor: row.nextCursor as string | null, asOfDate: date(row.asOfDate) };
}
export function impactMine(value: unknown, space: string | null = null, state: string | null = null): ImpactPage<ImpactItem> {
  const result = page(value, item, value => value.taskId);
  if (result.items.some(row => row.matchedChangeTypes.length || space !== null && row.spaceId !== space
    || (state === null ? row.status === 'COMPLETED' : row.status !== state))) return fail();
  return result;
}
export function impactDocuments(value: unknown, documentId: string, versionId: string, state: string | null = null): ImpactDocumentPage {
  const row = obj(value, ['documentId', 'versionId', 'coverage', 'statusCounts', 'items', 'hasMore', 'nextCursor', 'asOfDate']);
  if (id(row.documentId) !== documentId || id(row.versionId) !== versionId || row.coverage !== 'PENDING' && row.coverage !== 'COMPLETE') return fail();
  const counts = obj(row.statusCounts, ['PENDING', 'EDITING', 'IN_REVIEW', 'BLOCKED', 'COMPLETED']) as Record<ImpactStatus, unknown>;
  const statusCounts = Object.fromEntries(Object.entries(counts).map(([key, value]) => {
    if (typeof value !== 'string' || !/^(0|[1-9]\d{0,18})$/.test(value) || BigInt(value) > 9223372036854775807n) return fail();
    return [key, value];
  })) as Record<ImpactStatus, string>;
  const resultPage = page({ items: row.items, hasMore: row.hasMore, nextCursor: row.nextCursor, asOfDate: row.asOfDate }, item, value => value.taskId);
  if (resultPage.items.some(entry => state !== null && entry.status !== state || !entry.matchedChangeTypes.length || !entry.sources.some(source =>
    source.documentId === documentId && entry.matchedChangeTypes.every(type => source.changeTypes.includes(type))))) return fail();
  for (const [key, amount] of Object.entries(statusCounts)) {
    if (BigInt(resultPage.items.filter(entry => entry.status === key).length) > BigInt(amount)) return fail();
  }
  return { ...resultPage, documentId, versionId, coverage: row.coverage as Coverage, statusCounts };
}
export function impactTask(value: unknown, expectedTaskId: string): ImpactTask {
  const row = obj(value, ['taskId', 'cardId', 'spaceId', 'question', 'status', 'originalRevisionId', 'createdAt', 'initialized', 'blocker', 'completedRevisionId', 'completedRoundNo', 'completedAt', 'reviewSourceChanged', 'responsible', 'completedAvailability', 'sources']);
  if (typeof row.reviewSourceChanged !== 'boolean') return fail();
  const taskId = id(row.taskId); if (taskId !== expectedTaskId || typeof row.initialized !== 'boolean' || !Array.isArray(row.sources) || !row.sources.length || row.sources.length > 10) return fail();
  const responsible = nullable(row.responsible, person);
  const availability = row.completedAvailability;
  if (availability !== null && (typeof availability !== 'string' || !['AVAILABLE', 'SOURCE_CHANGED', 'NOT_YET_EFFECTIVE', 'EXPIRED', 'HISTORICAL'].includes(availability))) return fail();
  const result = { taskId, cardId: id(row.cardId), spaceId: id(row.spaceId), question: text(row.question, 256), status: status(row.status), originalRevisionId: id(row.originalRevisionId),
    createdAt: time(row.createdAt), initialized: row.initialized, blocker: nullable(row.blocker, value => text(value, 256)), completedRevisionId: nullable(row.completedRevisionId, id),
    completedRoundNo: nullable(row.completedRoundNo, id), completedAt: nullable(row.completedAt, time), reviewSourceChanged: row.reviewSourceChanged, responsible,
    completedAvailability: availability as ImpactTask['completedAvailability'], sources: row.sources.map(source) };
  const completed = result.status === 'COMPLETED';
  if ([result.completedRevisionId, result.completedRoundNo, result.completedAt, availability].some(field => (field !== null) !== completed)
    || result.completedRevisionId === result.originalRevisionId || !result.sources.some(source => source.changeCount > 0)
    || result.sources.some(source => source.initialized) !== result.initialized
    || new Set(result.sources.map(source => source.documentId)).size !== result.sources.length
    || (completed && (result.reviewSourceChanged || result.responsible === null)) || (result.status === 'BLOCKED') !== (result.blocker !== null)
    || (result.blocker !== null && !['NEEDS_REASSIGN', 'ARCHIVED', 'NO_SOURCE'].includes(result.blocker))) return fail();
  return result;
}
export function impactChanges(value: unknown): ImpactPage<ImpactChange> {
  const parse = (value: unknown): ImpactChange => {
    const row = obj(value, ['changeId', 'documentId', 'changeType', 'eventAt', 'recordedAt', 'baseVersionId', 'targetVersionId', 'baseApplicabilityVersion', 'targetApplicabilityVersion', 'initialized']);
    if (row.initialized !== (row.changeType === 'INITIALIZATION') || (row.baseVersionId === null) !== (row.changeType === 'APPLICABILITY')
      || row.changeType === 'PUBLICATION' && row.baseVersionId === row.targetVersionId) return fail();
    const before = id(row.baseApplicabilityVersion, true), after = id(row.targetApplicabilityVersion, true);
    if (row.changeType === 'APPLICABILITY' && BigInt(before) + 1n !== BigInt(after)) return fail();
    return { changeId: id(row.changeId), documentId: id(row.documentId), changeType: changeType(row.changeType), eventAt: time(row.eventAt), recordedAt: time(row.recordedAt),
      baseVersionId: nullable(row.baseVersionId, id), targetVersionId: id(row.targetVersionId), baseApplicabilityVersion: before,
      targetApplicabilityVersion: after, initialized: row.initialized };
  };
  return page(value, parse, value => value.changeId);
}
export function impactTaskChanges(value: unknown, expectedTaskId: string): ImpactTaskPage<ImpactChange> {
  const row = obj(value, ['taskId', 'items', 'hasMore', 'nextCursor', 'asOfDate']);
  const taskId = id(row.taskId);
  if (taskId !== expectedTaskId) return fail();
  const decoded = impactChanges({ items: row.items, hasMore: row.hasMore, nextCursor: row.nextCursor, asOfDate: row.asOfDate });
  return { ...decoded, taskId };
}
export function impactHistory(value: unknown): ImpactPage<ImpactHistory> {
  const parse = (value: unknown): ImpactHistory => {
    const row = obj(value, ['historyId', 'type', 'occurredAt', 'recordedAt', 'summary', 'revisionId', 'roundNo']);
    const type = text(row.type, 64), review = ['IN_REVIEW', 'APPROVED', 'REJECTED', 'WITHDRAWN'].includes(type);
    if (!review && !['CREATED', 'MERGED', 'DRAFT', 'ASSIGNED', 'BLOCKED', 'RECOVERED'].includes(type)
      || review !== (row.roundNo !== null) || (review || type === 'DRAFT') !== (row.revisionId !== null)) return fail();
    return { historyId: id(row.historyId), type, occurredAt: time(row.occurredAt), recordedAt: time(row.recordedAt), summary: text(row.summary, 256),
      revisionId: nullable(row.revisionId, id), roundNo: nullable(row.roundNo, id) };
  };
  return page(value, parse, value => value.historyId);
}
export function impactTaskHistory(value: unknown, expectedTaskId: string): ImpactTaskPage<ImpactHistory> {
  const row = obj(value, ['taskId', 'items', 'hasMore', 'nextCursor', 'asOfDate']);
  const taskId = id(row.taskId);
  if (taskId !== expectedTaskId) return fail();
  const decoded = impactHistory({ items: row.items, hasMore: row.hasMore, nextCursor: row.nextCursor, asOfDate: row.asOfDate });
  return { ...decoded, taskId };
}
export function impactStatus(value: unknown): ImpactStatus | null { if (value == null) return null; return status(value); }
export function impactSpaceId(value: unknown): string | null { return value == null || value === '' ? null : id(value); }
export function impactId(value: unknown): string { return id(value); }
