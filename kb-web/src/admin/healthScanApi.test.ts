import { expect, it, vi } from 'vitest';
import { ApiError } from '../api';
import { healthScanCandidates, healthScanOverview, startHealthScan } from './healthScanApi';

function response(data: unknown, status = 200) {
  return new Response(JSON.stringify({ code: 200, data }), { status, headers: { 'Content-Type': 'application/json' } });
}

const session = (send: ReturnType<typeof vi.fn>) => ({
  getSnapshot: () => ({ epoch: 7 }),
  send,
}) as never;

const overview = {
  spaceId: '9',
  latestAttempt: { scanId: '73c03dd7-a6c6-4b85-953c-9ddb48a9b34b', status: 'FAILED',
    acceptedAt: '2026-12-12T12:00:00+08:00', startedAt: '2026-12-12T12:00:01+08:00', finishedAt: '2026-12-12T12:00:03+08:00' },
  latestSuccessfulScan: { scanId: 'd4c1bd66-78c5-42c4-9da8-62f85fa5dd48', completedAt: '2026-12-11T12:00:00+08:00' },
};

it('读取最近失败尝试与之前成功结果，并使用空间范围固定路径', async () => {
  const send = vi.fn().mockResolvedValue(response(overview));
  const result = await healthScanOverview(session(send), '9', new AbortController().signal);

  expect(result.latestAttempt?.status).toBe('FAILED');
  expect(result.latestSuccessfulScan?.scanId).toBe('d4c1bd66-78c5-42c4-9da8-62f85fa5dd48');
  expect(send).toHaveBeenCalledWith('/api/admin/spaces/9/health-scans', expect.objectContaining({ method: 'GET' }), false, false);
});

it('只解析不含隐藏候选计数的固定版本对，并拒绝不完整字段', async () => {
  const data = { spaceId: '9', scanId: overview.latestSuccessfulScan.scanId,
    completedAt: overview.latestSuccessfulScan.completedAt, available: true, candidates: [{
      leftDocumentId: '11', leftVersionId: '21', leftTitle: '甲资料', rightDocumentId: '12', rightVersionId: '22',
      rightTitle: '乙资料', stale: true,
    }] };
  const send = vi.fn().mockResolvedValue(response(data));
  const result = await healthScanCandidates(session(send), '9', new AbortController().signal);
  expect(result.candidates[0]).toMatchObject({ leftVersionId: '21', rightVersionId: '22', stale: true });
  expect(send).toHaveBeenCalledWith('/api/admin/spaces/9/health-scans/current/candidates', expect.objectContaining({ method: 'GET' }), false, false);

  const malformed = { ...data, hiddenCandidateCount: '4' };
  await expect(healthScanCandidates(session(vi.fn().mockResolvedValue(response(malformed))), '9', new AbortController().signal))
    .rejects.toBeInstanceOf(ApiError);
});

it('拒绝时间字段中被JavaScript自动归一化的非法日期', async () => {
  const invalid = { ...overview, latestAttempt: { ...overview.latestAttempt,
    acceptedAt: '2026-02-30T12:00:00+08:00' } };
  await expect(healthScanOverview(session(vi.fn().mockResolvedValue(response(invalid))), '9', new AbortController().signal))
    .rejects.toBeInstanceOf(ApiError);
});

it('启动操作只使用显式POST和独立幂等请求标识', async () => {
  const send = vi.fn().mockResolvedValue(response({ scanId: '73c03dd7-a6c6-4b85-953c-9ddb48a9b34b', spaceId: '9',
    status: 'QUEUED', acceptedAt: '2026-12-12T12:00:00+08:00', replayed: false }, 201));
  const result = await startHealthScan(session(send), '9', new AbortController().signal);

  expect(result.status).toBe('QUEUED');
  const [path, options] = send.mock.calls[0];
  expect(path).toBe('/api/admin/spaces/9/health-scans');
  expect(options.method).toBe('POST');
  expect(options.headers['X-Request-Id']).toMatch(/^[0-9a-f-]{36}$/i);
});
