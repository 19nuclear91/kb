import { expect, it, vi } from 'vitest';
import { conversation } from '../api';
import { create, parseCandidates, parseCreated, parseOptions, parseScope, TOPIC_VERSION } from './api';
import type { Session } from '../../session';
import { decodeJson } from '../../api';

const base = { protocolVersion: TOPIC_VERSION };
it('明确类型与精确大ID不可缺省，旧会话不能推断为CHAT', () => {
  const meta = decodeJson('{"id":9223372036854775807,"kind":"TOPIC","title":"研究","createdAt":"2026-12-05","lastTurnSeq":0,"activeTurnId":null}');
  expect(conversation(meta).id).toBe('9223372036854775807');
  for (const kind of [undefined, null, '', 'OTHER']) expect(() => conversation({ ...meta as object, kind })).toThrow();
  expect(parseCreated({ ...base, conversationId: '9223372036854775807', replayed: false }, 201).conversationId).toBe('9223372036854775807');
  for (const id of [9223372036854775807n, '01', '9223372036854775808']) expect(() => parseCreated({ ...base, conversationId: id, replayed: false }, 201)).toThrow();
  expect(() => parseCreated({ ...base, conversationId: '1', replayed: true }, 201)).toThrow();
  expect(() => parseOptions({ enabled: true, maxSpaces: 5, maxDocuments: 50 })).toThrow();
  expect(() => parseOptions({ ...base, enabled: true, maxSpaces: 6, maxDocuments: 50 })).toThrow();
});
it('范围保持连续顺序并拒绝不可用项带旧名称，5和50硬边界独立于创建配置', () => {
  const scope = { ...base, conversationId: '1', scopeType: 'SPACES', asOf: '2026-12-05T12:00:00Z',
    members: [{ ordinal: 0, status: 'UNAVAILABLE', id: null, label: null }, { ordinal: 1, status: 'AVAILABLE', id: '2', label: '新名称' }] };
  expect(parseScope(scope, '1').members[0].label).toBeNull();
  for (const invalid of [{ ...scope, conversationId: '2' }, { ...scope, protocolVersion: 'OLD' },
    { ...scope, members: scope.members.toReversed() }, { ...scope, members: [{ ...scope.members[0], label: '旧秘密' }] }, { ...scope, members: [] }]) {
    expect(() => parseScope(invalid, '1')).toThrow();
  }
  for (const [scopeType, max] of [['SPACES', 5], ['DOCUMENTS', 50]] as const) {
    const members = Array.from({ length: max }, (_, ordinal) => ({ ordinal, status: 'AVAILABLE', id: String(ordinal + 1), label: '资料' }));
    expect(parseScope({ ...scope, scopeType, members }, '1').members).toHaveLength(max);
    expect(() => parseScope({ ...scope, scopeType, members: [...members, { ...members[0], ordinal: max, id: '100' }] }, '1')).toThrow();
  }
});
it('候选完整分页协议、跨空间名称与成功包装严格校验', async () => {
  expect(parseCandidates({ ...base, items: [{ id: '9', label: '资料', spaceName: '另一空间' }], hasMore: true, nextCursor: 'next' }, 'DOCUMENTS').hasMore).toBe(true);
  for (const invalid of [{ ...base, items: [], hasMore: true, nextCursor: 'next' }, { ...base, items: [], hasMore: false },
    { ...base, items: [{ id: '9', label: '资料', spaceName: null }], hasMore: false, nextCursor: null }]) {
    expect(() => parseCandidates(invalid, 'DOCUMENTS')).toThrow();
  }
  const session = { getSnapshot: () => ({ epoch: 1 }), send: vi.fn().mockResolvedValue(new Response(JSON.stringify({ code: 500, data: { ...base, conversationId: '1', replayed: false } }),
    { status: 201, headers: { 'Content-Type': 'application/json' } })) } as unknown as Session;
  await expect(create(session, { title: '研究', requestId: 'r', scopeType: 'SPACES', spaceIds: ['1'] }, new AbortController().signal)).rejects.toMatchObject({ status: 503 });
});
