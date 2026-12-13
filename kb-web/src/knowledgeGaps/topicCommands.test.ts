import { expect, it, vi } from 'vitest';
import { ApiError } from '../api';
import { deferred } from '../test/fixtures';
import { GapTopicCommands } from './topicCommands';
import type { GapTopicClassificationReceipt } from './types';
import { eventId, ready } from './testSupport';

const receipt: GapTopicClassificationReceipt = {
  gapId: '11', topicId: '17', topicRevision: 5n, changed: true, replayed: false,
};
const selection = { gapId: '11', topicId: '17', expectedTopicRevision: 4n };

it('结果未知时不自动重发；仅显式重试复用分类载荷、独立修订和请求标识', async () => {
  const { session, saved } = await ready();
  const execute = vi.fn().mockRejectedValueOnce(new ApiError(503)).mockResolvedValueOnce({ ...receipt, replayed: true });
  const requestId = vi.fn(() => eventId), commands = new GapTopicCommands(session, '11', execute, requestId);

  expect(await commands.submit(selection)).toEqual({ status: 'uncertain' });
  expect(execute).toHaveBeenCalledTimes(1);
  expect(commands.getSnapshot().message).toContain('重读当前主题事实');
  expect(commands.matches(selection)).toBe(true);
  expect(await commands.retry()).toMatchObject({ status: 'confirmed', value: { replayed: true, topicRevision: 5n } });

  expect(execute.mock.calls[1].slice(1, 5)).toEqual(execute.mock.calls[0].slice(1, 5));
  expect(execute.mock.calls[0][3]).toBe(4n);
  expect(execute.mock.calls[0][4]).toBe(eventId);
  expect(requestId).toHaveBeenCalledOnce();
  expect(saved.setItem).not.toHaveBeenCalled();
  commands.dispose();
});

it('分类修订变化或权限冲突拒绝后清除重试绑定', async () => {
  const { session } = await ready();
  const execute = vi.fn().mockRejectedValueOnce(new ApiError(409));
  const commands = new GapTopicCommands(session, '11', execute);

  expect(await commands.submit(selection)).toMatchObject({ status: 'rejected', error: { status: 409 } });
  expect(commands.matches(selection)).toBe(false);
  expect(await commands.retry()).toEqual({ status: 'ignored' });
  expect(execute).toHaveBeenCalledOnce();
  commands.dispose();
});

it('目标切换和换号会取消旧发送，迟到回执不能污染新分类上下文', async () => {
  const { session } = await ready();
  const old = deferred<GapTopicClassificationReceipt>(), next = deferred<GapTopicClassificationReceipt>();
  const execute = vi.fn().mockReturnValueOnce(old.promise).mockReturnValueOnce(next.promise);
  const commands = new GapTopicCommands(session, '11', execute);
  const first = commands.submit(selection);
  commands.setScope('12');
  expect(execute.mock.calls[0][5].aborted).toBe(true);
  const second = commands.submit({ ...selection, gapId: '12' });
  old.resolve(receipt);
  expect(await first).toEqual({ status: 'ignored' });
  expect(commands.getSnapshot().phase).toBe('submitting');
  next.resolve({ ...receipt, gapId: '12' });
  await second;

  const pending = deferred<GapTopicClassificationReceipt>();
  execute.mockReturnValueOnce(pending.promise);
  const changedIdentity = commands.submit({ ...selection, gapId: '12', expectedTopicRevision: 5n });
  session.clear();
  expect(execute.mock.calls[2][5].aborted).toBe(true);
  pending.resolve({ ...receipt, gapId: '12', topicRevision: 6n });
  expect(await changedIdentity).toEqual({ status: 'ignored' });
  expect(await commands.retry()).toEqual({ status: 'ignored' });
  commands.dispose();
});
