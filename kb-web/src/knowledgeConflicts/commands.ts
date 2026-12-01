import { shallowReactive } from 'vue';
import type { Session } from '../session';
import { ConflictError, command, submit, type Intent } from './api';

export interface PendingCommand { requestId: string; kind: Intent['kind']; target: string | null; intent: Intent | null;
  state: 'sending' | 'unknown' | 'confirmed' | 'rejected'; message: string; result?: Awaited<ReturnType<typeof submit>> }
const scopes = new WeakMap<Session, ReturnType<typeof createScope>>();
function createScope(session: Session) {
  const state = shallowReactive<{ pending: PendingCommand | null }>({ pending: null });
  let epoch = session.getSnapshot().epoch;
  session.subscribe(() => {
    const next = session.getSnapshot();
    if (next.epoch !== epoch || next.phase !== 'ready') { state.pending = null; epoch = next.epoch; }
  });
  async function send(intent: Intent) {
    if (state.pending?.state === 'sending' || state.pending?.state === 'unknown') throw new ConflictError(409);
    const frozen = structuredClone(intent), requestId = frozen.body.requestId;
    if (frozen.kind === 'create') {
      // 恢复只保留实际协议中的ID和修订，不把候选标题带入会话内存。
      frozen.body.main = { documentId: frozen.body.main.documentId, versionId: frozen.body.main.versionId, applicabilityRevision: frozen.body.main.applicabilityRevision };
      frozen.body.references = frozen.body.references.map(item => ({ documentId: item.documentId, versionId: item.versionId, applicabilityRevision: item.applicabilityRevision }));
    }
    const pending: PendingCommand = { requestId, kind: intent.kind, target: intent.kind === 'create' ? null : intent.checkId,
      intent: frozen, state: 'sending', message: '正在提交…' };
    state.pending = pending;
    try {
      const result = await submit(session, frozen, new AbortController().signal);
      if (state.pending !== pending) return;
      state.pending = { ...pending, state: 'confirmed', result, message: '服务端已确认。', intent: null };
      return result;
    } catch (error) {
      if (state.pending !== pending) return;
      const uncertain = !(error instanceof ConflictError) || error.status === 0 || error.status >= 500;
      state.pending = { ...pending, state: uncertain ? 'unknown' : 'rejected',
        intent: uncertain ? frozen : null, message: uncertain ? '结果尚未确认，请核对原请求。' : error instanceof ConflictError ? error.message : '请求未能完成。' };
      throw error;
    }
  }
  async function check() {
    const pending = state.pending; if (!pending || pending.state === 'sending') return;
    try {
      const receipt = await command(session, pending.requestId, new AbortController().signal);
      if (state.pending !== pending) return;
      const expected = { create: 'CREATE', cancel: 'CANCEL', delete: 'DELETE_CONTENT', review: 'SAVE_REVIEW' }[pending.kind];
      if (receipt.operation !== expected) throw new ConflictError(503);
      state.pending = { ...pending, state: receipt.state === 'REJECTED' ? 'rejected' : 'confirmed',
        result: receipt, intent: pending.kind === 'create' && ['ACCEPTED', 'COMPLETED'].includes(receipt.state) ? pending.intent : null,
        message: receipt.state === 'CONTENT_ERASED' ? '原请求内容已清理。' : receipt.state === 'REJECTED' ? '原请求已被拒绝。' : '原请求已由服务端确认，请读取检查状态。' };
      return receipt;
    } catch (error) {
      if (state.pending === pending) state.pending = { ...pending, message: error instanceof ConflictError && error.status === 404
        ? '尚未查到原回执，请继续核对；系统不会自动重发。' : '暂时无法核对原请求。' };
    }
  }
  async function locate() {
    const pending = state.pending;
    if (pending?.state !== 'confirmed' || pending.intent?.kind !== 'create') return;
    // 只有已确认受理的创建可主动匹配原载荷，不生成新UUID。
    return send(pending.intent);
  }
  function clear() { if (state.pending?.state !== 'sending') state.pending = null; }
  function conceal() { if (state.pending) state.pending = { ...state.pending, intent: null, result: undefined,
    state: state.pending.state === 'sending' ? 'unknown' : state.pending.state }; }
  return { state, send, check, locate, clear, conceal };
}
export function commands(session: Session) {
  let scope = scopes.get(session); if (!scope) { scope = createScope(session); scopes.set(session, scope); } return scope;
}
