import { expect, it } from 'vitest';
import { candidates, getDetail, submit } from './api';
import { commands } from './commands';
import { detail, pair, ready, response, source, uuid } from './testSupport';
import { deferred } from '../test/fixtures';
const signal = () => new AbortController().signal;
it('精确ID和超过安全整数的已知用量保持完整', async () => {
  const usage = { usageStatus: 'KNOWN', promptTokens: 9007199254740993n, completionTokens: 2n, totalTokens: 9007199254740995n, settlementStatus: 'SETTLED' };
  const { session, transport } = await ready(() => response(detail([pair({ usage })])));
  const value = await getDetail(session, '9007199254740993', signal());
  expect(value.summary.checkId).toBe('9007199254740993'); expect(value.pairs[0].usage.totalTokens).toBe(9007199254740995n);
  expect(transport.mock.calls[0][0]).toBe('/api/knowledge-conflict-checks/9007199254740993');
});
it('拒绝伪造未知零值、重复字段及未清除的不可核验内容', async () => {
  const { session } = await ready(() => response(detail([pair({ usage: { usageStatus: 'UNKNOWN', promptTokens: 0, completionTokens: 0, totalTokens: 0, settlementStatus: 'PENDING' } })])));
  await expect(getDetail(session, '1', signal())).rejects.toThrow();
  const invalid = await ready(() => response(detail([pair({ freshness: 'UNVERIFIABLE' })])));
  await expect(getDetail(invalid.session, '1', signal())).rejects.toThrow();
  const duplicate = await ready(() => new Response('{"code":200,"code":200,"data":null}', { headers: { 'Content-Type': 'application/json' } }));
  await expect(getDetail(duplicate.session, '1', signal())).rejects.toThrow();
});
it('换号后迟到内容不能返回新会话', async () => {
  const late = deferred<Response>(), { session } = await ready(() => late.promise);
  const reading = getDetail(session, '1', signal()); const rejected = expect(reading).rejects.toMatchObject({ name: 'AbortError' });
  session.clear(); late.resolve(response(detail())); await rejected;
});
it('自比较和超额选择在发送前拒绝，不裁剪参考', async () => {
  const { session, transport } = await ready(); const main = source();
  await expect(submit(session, { kind: 'create', body: { requestId: uuid, main, references: [main] } }, signal())).rejects.toThrow();
  await expect(submit(session, { kind: 'create', body: { requestId: uuid, main, references: Array.from({ length: 6 }, (_, i) => source(String(i + 2))) } }, signal())).rejects.toThrow();
  expect(transport).not.toHaveBeenCalled();
});
it('未知写入保留原载荷，仅核对原UUID，不自动生成第二个请求', async () => {
  const { session, transport, saved } = await ready((path, options) => options.method === 'POST' ? Promise.reject(new Error('private body'))
    : response({ requestId: uuid, operation: 'SAVE_REVIEW', state: 'COMPLETED', resultCode: null, completedAt: '2026-12-01T12:00:00Z' }));
  const operation = commands(session), intent = { kind: 'review' as const, checkId: '1', findingId: '81', body: { requestId: uuid, expectedRevision: '0', decision: 'NEEDS_REVIEW' as const, reason: '私密意见' } };
  await expect(operation.send(intent)).rejects.toThrow(); expect(operation.state.pending?.intent).toEqual(intent);
  await operation.check(); expect(transport.mock.calls.filter(([, options]) => options.method === 'POST')).toHaveLength(1);
  expect(transport.mock.calls[1][0]).toBe(`/api/knowledge-conflict-checks/commands/${uuid}`);
  expect(saved.setItem).not.toHaveBeenCalled(); expect([...saved.values.values()].join('')).not.toContain('私密意见'); expect(operation.state.pending?.intent).toBeNull();
});
it('身份失效清空未确认意见及迟到确认，错误仅显示固定目录', async () => {
  const late = deferred<Response>(), { session } = await ready(() => late.promise);
  const operation = commands(session), writing = operation.send({ kind: 'cancel', checkId: '1', body: { requestId: uuid } });
  session.clear(); late.resolve(response({ reason: '私密正文' }, 500)); await writing;
  expect(operation.state.pending).toBeNull();
  const failed = await ready(() => response({ errorCode: 'SOURCE_CHANGED', message: '私密正文' }, 409));
  await expect(candidates(failed.session, 'MAIN', '', null, signal())).rejects.toMatchObject({ message: '来源版本或适用期已变化，请重新核对选择。' });
});

it('已确认创建的主动定位始终使用原UUID及精确选择，结果返回原检查', async () => {
  let writes = 0;
  const { session, transport } = await ready((_path, options) => {
    if (options.method === 'POST') {
      if (++writes === 1) return Promise.reject(new Error('lost'));
      return response({ checkId: '9007199254740993', state: 'COMPLETED', acceptedAt: '2026-12-01T12:00:00Z' });
    }
    return response({ requestId: uuid, operation: 'CREATE', state: 'ACCEPTED', resultCode: null, completedAt: null });
  });
  const operation = commands(session);
  await expect(operation.send({ kind: 'create', body: { requestId: uuid, main: source(), references: [source('2')] } })).rejects.toThrow();
  await operation.check(); expect(writes).toBe(1);
  expect(operation.state.pending?.intent).not.toHaveProperty('body.main.title');
  await expect(operation.locate()).resolves.toMatchObject({ checkId: '9007199254740993' });
  const payloads = transport.mock.calls.filter(([, options]) => options.method === 'POST').map(([, options]) => options.body);
  expect(payloads[1]).toBe(payloads[0]); expect(operation.state.pending?.intent).toBeNull();
});

it('创建载荷只含固定ID且合法Unicode复核在16KiB内完整发送', async () => {
  const { session, transport } = await ready((_path, options) => {
    const body = JSON.parse(String(options.body));
    return response(body.reason ? { revision: '1', decision: body.decision, reason: body.reason, createdAt: '2026-12-01T12:00:00Z' }
      : { checkId: '1', state: 'PENDING', acceptedAt: '2026-12-01T12:00:00Z' });
  });
  await submit(session, { kind: 'create', body: { requestId: uuid, main: source(), references: [source('2')] } }, signal());
  const created = JSON.parse(String(transport.mock.calls[0][1].body));
  expect(Object.keys(created.main).sort()).toEqual(['applicabilityRevision', 'documentId', 'versionId']);
  const reason = '😀'.repeat(2000);
  await submit(session, { kind: 'review', checkId: '1', findingId: '81', body: { requestId: uuid, expectedRevision: '0', decision: 'NEEDS_REVIEW', reason } }, signal());
  const encoded = String(transport.mock.calls[1][1].body);
  expect(JSON.parse(encoded).reason).toBe(reason); expect(new TextEncoder().encode(encoded).length).toBeLessThan(16384);
});
