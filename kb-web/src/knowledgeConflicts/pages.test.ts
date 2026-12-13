import { h, shallowReactive } from 'vue';
import { fireEvent, screen, within } from '@testing-library/vue';
import { flushPromises } from '@vue/test-utils';
import { afterEach, expect, it, vi } from 'vitest';
import type { Session, SessionState } from '../session';
import { mountRouter } from '../test/app';
import { deferred } from '../test/fixtures';
import { detail, finding, page, pair, ready, response, source, summary, time } from './testSupport';
const auth = shallowReactive({ session: {} as Session, state: { phase: 'anonymous', me: null, epoch: 0 } as SessionState });
afterEach(() => { vi.useRealTimers(); Reflect.deleteProperty(document, 'visibilityState'); });
vi.mock('../SessionProvider', () => ({ useSession: () => auth }));
const previews = vi.fn();
vi.mock('../office/VersionPreview.vue', () => ({ default: { props: ['path'], setup(props: { path: string }) { previews(props.path); return () => h('output', props.path); } } }));
import ConflictCreate from './ConflictCreate.vue';
import ConflictDetail from './ConflictDetail.vue';
import ConflictList from './ConflictList.vue';
import ConflictPage from './ConflictPage.vue';
async function connect(next: (path: string, options: RequestInit) => Response | Promise<Response>) {
  const value = await ready(next); auth.session = value.session; auth.state = value.session.getSnapshot();
  value.session.subscribe(() => { auth.state = value.session.getSnapshot(); }); return value;
}
const showDetail = () => mountRouter(() => h(ConflictDetail, { checkId: '9007199254740993' }), { path: '/knowledge-conflicts/9007199254740993' });
it('候选允许跨空间，阻止重复、自比较及第六份参考，进入页面不发起分析', async () => {
  const { transport } = await connect(path => response(page(path.includes('role=MAIN') ? [source()] : Array.from({ length: 7 }, (_, i) => source(String(i + 1))))));
  mountRouter(() => h(ConflictCreate), { path: '/knowledge-conflicts/new' });
  const main = await screen.findByRole('region', { name: '主文档候选' }), refs = screen.getByRole('region', { name: '参考文档候选' });
  await screen.findAllByRole('button', { name: /资料1 · 空间1/ });
  await fireEvent.click(within(main).getByRole('button', { name: /资料1 · 空间1/ }));
  await fireEvent.click(within(refs).getByRole('button', { name: /资料1 · 空间1/ })); await screen.findByText('不能将主文档与自身比较。');
  for (let i = 2; i <= 6; i++) await fireEvent.click(within(refs).getByRole('button', { name: new RegExp(`资料${i} · 空间${i}`) }));
  await fireEvent.click(within(refs).getByRole('button', { name: /资料2 · 空间2/ })); await screen.findByText('参考文档已选择，请勿重复添加。');
  await fireEvent.click(within(refs).getByRole('button', { name: /资料7 · 空间7/ })); await screen.findByText('每次检查最多五份参考，请先移除一份。');
  expect(transport.mock.calls.every(([, options]) => options.method !== 'POST')).toBe(true);
});
it('空疑点、无法检查、未知用量与结算待确认分别显示', async () => {
  await connect(() => response(detail([pair({ findings: [] }), pair({ pairId: '72', reference: source('3'), state: 'UNAVAILABLE', failureCode: 'INPUT_TOO_LARGE', findings: [], canReview: false,
    usage: { usageStatus: 'UNKNOWN', promptTokens: null, completionTokens: null, totalTokens: null, settlementStatus: 'PENDING' } })])));
  showDetail(); await screen.findByText(/本次未发现疑点；/); await screen.findByText(/完整输入超过容量或模型预算/); await screen.findByText('未知，不能按零计算');
  expect((screen.getByRole('button', { name: '提前删除个人内容' }) as HTMLButtonElement).disabled).toBe(true);
});
it('双方证据与表格位置安全显示，预览指向固定版本，过期意见只读', async () => {
  const entry = finding(); entry.subject = '<img src=x onerror=alert(1)>';
  await connect(() => response(detail([pair({ freshness: 'NEEDS_RECHECK', canReview: false, findings: [{ ...entry, reviews: [{ revision: '1', decision: 'REASONABLE_DIFFERENCE', reason: '原意见', createdAt: time }] }] })])));
  const view = showDetail(); await screen.findByText(/<img src=x onerror=alert\(1\)>/); expect(view.container.querySelector('img')).toBeNull();
  await screen.findByText(/原件页码未知/); await screen.findByText(/表格行 1 \/ 列 2/); await screen.findByText('原意见');
  expect(screen.queryByRole('button', { name: '保存本人意见' })).toBeNull();
  await fireEvent.click(screen.getByRole('button', { name: '预览参考固定版本' })); await screen.findByText('/api/documents/2/versions/12/preview');
});
it('刷新后撤权或不可核验立即清空旧正文和复核草稿', async () => {
  let revoked = false;
  await connect(() => response(detail(revoked ? [pair({ freshness: 'UNVERIFIABLE', findings: [], canReview: false })] : [pair()])));
  showDetail(); const reason = await screen.findByRole('textbox', { name: /复核原因/ }); await fireEvent.update(reason, '尚未提交的原因');
  revoked = true; await fireEvent.click(screen.getByRole('button', { name: '重新读取当前资格与结果' })); await screen.findByText(/原证据已无法核验/);
  expect(screen.queryByText('住宿标准 · AMOUNT')).toBeNull(); expect(screen.queryByDisplayValue('尚未提交的原因')).toBeNull();
});
it('创建响应未知时仅保存原请求，核对不会自动重发', async () => {
  let requestId = '';
  const { transport } = await connect((path, options) => {
    if (options.method === 'POST') { requestId = JSON.parse(String(options.body)).requestId; return Promise.reject(new Error('private')); }
    if (path.includes('/commands/')) return response({ requestId, operation: 'CREATE', state: 'ACCEPTED', resultCode: null, completedAt: null });
    return response(page([source(path.includes('role=MAIN') ? '1' : '2')]));
  });
  mountRouter(() => h(ConflictCreate), { path: '/knowledge-conflicts/new' });
  await fireEvent.click(await screen.findByRole('button', { name: /资料1 · 空间1/ })); await fireEvent.click(await screen.findByRole('button', { name: /资料2 · 空间2/ }));
  await fireEvent.click(screen.getByRole('checkbox', { name: /我已核对当前版本/ })); await fireEvent.click(screen.getByRole('button', { name: '开始检查' }));
  await fireEvent.click(await screen.findByRole('button', { name: '核对原请求' })); await screen.findByText(/原请求已由服务端确认/);
  expect(transport.mock.calls.filter(([, options]) => options.method === 'POST')).toHaveLength(1);
});
it('换号卸载私有页面并隔离迟到详情', async () => {
  const late = deferred<Response>(), { session } = await connect(() => late.promise);
  mountRouter(() => h(ConflictPage), { path: '/knowledge-conflicts/9007199254740993', routes: [{ path: '/knowledge-conflicts/:checkId', component: ConflictPage }] });
  session.clear(); late.resolve(response(detail())); await flushPromises(); expect(screen.queryByText('住宿标准 · AMOUNT')).toBeNull();
});
it('本人列表分页由服务端游标驱动，不加载文档管理目录', async () => {
  const { transport } = await connect(path => response(path.includes('cursor=next') ? page([{ ...summary(), checkId: '52' }]) : page([summary()], 'next')));
  mountRouter(() => h(ConflictList), { path: '/knowledge-conflicts' });
  await fireEvent.click(await screen.findByRole('button', { name: '读取下一页' })); await screen.findByRole('link', { name: /检查 52/ });
  expect(transport.mock.calls.every(([path]) => path.startsWith('/api/knowledge-conflict-checks'))).toBe(true);
});

it('取消未知只核对原请求，完成先胜出时显示原完成事实', async () => {
  let requestId = '', completed = false;
  const { transport } = await connect((path, options) => {
    if (options.method === 'POST') { requestId = JSON.parse(String(options.body)).requestId; return Promise.reject(new Error('lost')); }
    if (path.includes('/commands/')) { completed = true; return response({ requestId, operation: 'CANCEL', state: 'COMPLETED', resultCode: null, completedAt: time }); }
    return response(completed ? detail([pair({ findings: [] })]) : { summary: { ...summary(), state: 'RUNNING', finishedAt: null, contentExpiresAt: null },
      pairs: [pair({ state: 'RUNNING', findings: [], canReview: false })] });
  });
  showDetail(); await screen.findByText('执行中'); await fireEvent.click(screen.getByRole('button', { name: '取消本人检查' }));
  await fireEvent.click(await screen.findByRole('button', { name: '核对原请求' })); await screen.findByText(/本次未发现疑点；/);
  expect(screen.queryByText('已取消')).toBeNull(); expect(transport.mock.calls.filter(([, options]) => options.method === 'POST')).toHaveLength(1);
});

it('复核冲突不覆盖原意见，未知结果保留原修订和载荷且不入持久存储', async () => {
  const { transport, saved } = await connect((_path, options) => options.method === 'POST'
    ? response({ errorCode: 'REVIEW_VERSION_CONFLICT', reason: '远端敏感诊断' }, 409) : response(detail()));
  showDetail(); await fireEvent.update(await screen.findByRole('textbox', { name: /复核原因/ }), '本人新判断');
  await fireEvent.click(screen.getByRole('button', { name: '保存本人意见' })); await screen.findByText('复核已被其他页面修改，请重读后确认。');
  const writes = transport.mock.calls.filter(([, options]) => options.method === 'POST'); expect(writes).toHaveLength(1);
  expect(JSON.parse(String(writes[0][1].body))).toMatchObject({ expectedRevision: '0', reason: '本人新判断', decision: 'NEEDS_REVIEW' });
  expect(saved.setItem).not.toHaveBeenCalled(); expect(screen.queryByText('远端敏感诊断')).toBeNull();
});

it('提前删除要求明确确认，确认后移除证据且无恢复入口', async () => {
  const { transport } = await connect((_path, options) => options.method === 'POST'
    ? response({ requestId: JSON.parse(String(options.body)).requestId, operation: 'DELETE_CONTENT', state: 'CONTENT_ERASED', resultCode: null, completedAt: time }) : response(detail()));
  showDetail(); await screen.findByText('住宿标准 · AMOUNT'); await fireEvent.click(screen.getByRole('button', { name: '提前删除个人内容' }));
  expect(transport.mock.calls.filter(([, options]) => options.method === 'POST')).toHaveLength(0);
  await fireEvent.click(screen.getByRole('button', { name: '确认删除个人内容' })); await screen.findByText('个人检查内容已清理。');
  expect(screen.queryByText('住宿标准 · AMOUNT')).toBeNull();
  expect(transport.mock.calls.filter(([, options]) => options.method === 'POST')).toHaveLength(1);
});

it('长时间停留到期时清空原文和未提交复核原因', async () => {
  vi.useFakeTimers(); vi.setSystemTime(new Date(time));
  await connect(() => response({ ...detail(), summary: { ...summary(), contentExpiresAt: '2026-12-01T12:00:01Z' } }));
  showDetail(); await flushPromises();
  await fireEvent.update(screen.getByRole('textbox', { name: /复核原因/ }), '到期前草稿');
  await vi.advanceTimersByTimeAsync(1001); await flushPromises();
  expect(screen.queryByText('住宿标准 · AMOUNT')).toBeNull(); expect(screen.queryByDisplayValue('到期前草稿')).toBeNull();
  expect(screen.getByText('个人检查内容已到期，请重新读取当前记录。')).toBeTruthy();
});

it.each([['OUTPUT_TRUNCATED', '模型输出不完整'], ['OUTPUT_INVALID', '输出或证据校验失败'], ['SNAPSHOT_TRUNCATED', '解析不完整']])
  ('%s 明确为未完成检查，不显示成功空结果', async (failureCode, label) => {
    await connect(() => response(detail([pair({ state: 'FAILED', failureCode, findings: [], canReview: false })])));
    showDetail(); await screen.findByText(new RegExp(label)); expect(screen.queryByText(/本次未发现疑点；/)).toBeNull();
  });

it('参考撤权后的新投影移除旧标题、条件和意见，不补隐藏数量', async () => {
  let visible = true; await connect(() => response(detail(visible ? [pair()] : [])));
  showDetail(); await screen.findByText('住宿标准 · AMOUNT'); visible = false;
  await fireEvent.click(screen.getByRole('button', { name: '重新读取当前资格与结果' })); await flushPromises();
  expect(screen.queryByText('住宿标准 · AMOUNT')).toBeNull(); expect(screen.queryByText('相同地区')).toBeNull();
  expect(screen.queryByText(/资料2 · 空间2/)).toBeNull();
});

it('仅撤销编辑时保留只读旧意见，清除未提交草稿', async () => {
  let editable = true;
  await connect(() => response(detail([pair({ canReview: editable, findings: [{ ...finding(), reviews: [{ revision: '1', decision: 'NEEDS_REVIEW', reason: '已保存意见', createdAt: time }] }] })])));
  showDetail(); await fireEvent.update(await screen.findByRole('textbox', { name: /复核原因/ }), '不能提交的草稿'); editable = false;
  await fireEvent.click(screen.getByRole('button', { name: '重新读取当前资格与结果' })); await screen.findByText('当前只读，不能新增或修改复核意见。');
  expect(screen.getByText('已保存意见')).toBeTruthy(); expect(screen.queryByDisplayValue('不能提交的草稿')).toBeNull();
});

it('来源版本变化拒绝保留原ID以便核对，不切换版本重发', async () => {
  const { transport } = await connect((path, options) => options.method === 'POST'
    ? response({ errorCode: 'SOURCE_CHANGED' }, 409) : response(page([source(path.includes('role=MAIN') ? '1' : '2')])));
  mountRouter(() => h(ConflictCreate), { path: '/knowledge-conflicts/new' });
  await fireEvent.click(await screen.findByRole('button', { name: /资料1 · 空间1/ })); await fireEvent.click(await screen.findByRole('button', { name: /资料2 · 空间2/ }));
  await fireEvent.click(screen.getByRole('checkbox', { name: /我已核对当前版本/ })); await fireEvent.click(screen.getByRole('button', { name: '开始检查' }));
  await screen.findByRole('region', { name: '待重新核对的原选择' }); expect(screen.getByText(/主文档 1 · 原版本 11/)).toBeTruthy();
  expect(transport.mock.calls.filter(([, options]) => options.method === 'POST')).toHaveLength(1);
  expect((screen.getByRole('button', { name: '开始检查' }) as HTMLButtonElement).disabled).toBe(true);
});

it('雷达固定版本预填会逐侧重核权限，需显式确认；来源变更不自动切换新版', async () => {
  const { transport } = await connect((path, options) => {
    if (options.method === 'POST') return response({ errorCode: 'SOURCE_CHANGED' }, 409);
    if (path.includes('/candidates/1/versions/11?role=REFERENCE')) return response(source('1'));
    if (path.includes('/candidates/2/versions/12?role=REFERENCE')) return response(source('2'));
    if (path.includes('/candidates/1/versions/11?role=MAIN')) return response(source('1'));
    return response(page([source(path.includes('role=MAIN') ? '1' : '2')]));
  });
  mountRouter(() => h(ConflictCreate), { path: '/knowledge-conflicts/new', state: { healthScanCandidate: {
    leftDocumentId: '1', leftVersionId: '11', rightDocumentId: '2', rightVersionId: '12',
  } } });

  const rolePicker = await screen.findByRole('region', { name: '雷达候选角色选择' });
  await fireEvent.click(within(rolePicker).getByRole('radio', { name: /主文档：资料1/ }));
  await fireEvent.click(within(rolePicker).getByRole('button', { name: '按所选角色重新核对并填入' }));
  await screen.findByText(/角色已由你明确选择/);
  const selected = screen.getByRole('region', { name: '固定选择确认' });
  expect(within(selected).getByText(/主文档：资料1 · v1/)).toBeTruthy();
  expect(within(selected).getByText(/资料2 · 空间2 · v1/)).toBeTruthy();
  expect((screen.getByRole('checkbox', { name: /我已核对当前版本/ }) as HTMLInputElement).checked).toBe(false);
  expect(transport.mock.calls.some(([path]) => String(path).includes('/candidates/1/versions/11?role=REFERENCE'))).toBe(true);
  expect(transport.mock.calls.some(([path]) => String(path).includes('/candidates/1/versions/11?role=MAIN'))).toBe(true);
  expect(transport.mock.calls.some(([path]) => String(path).includes('/candidates/2/versions/12?role=REFERENCE'))).toBe(true);
  expect(transport.mock.calls.filter(([, options]) => options.method === 'POST')).toHaveLength(0);

  await fireEvent.click(screen.getByRole('checkbox', { name: /我已核对当前版本/ }));
  await fireEvent.click(screen.getByRole('button', { name: '开始检查' }));
  await screen.findByRole('region', { name: '待重新核对的原选择' });
  expect(screen.getByText(/主文档 1 · 原版本 11/)).toBeTruthy();
  expect(screen.getByText(/参考 2 · 原版本 12/)).toBeTruthy();
  const create = JSON.parse(String(transport.mock.calls.find(([, options]) => options.method === 'POST')?.[1].body));
  expect(create.main).toMatchObject({ documentId: '1', versionId: '11', applicabilityRevision: '1' });
  expect(create.references[0]).toMatchObject({ documentId: '2', versionId: '12', applicabilityRevision: '1' });
  expect(transport.mock.calls.filter(([, options]) => options.method === 'POST')).toHaveLength(1);
});

it('雷达候选角色重核发现权限或适用期变化时清除候选并要求重新读取', async () => {
  await connect(path => {
    if (path.includes('/candidates/1/versions/11?role=MAIN')) return response({ ...source('1'), applicabilityRevision: '2' });
    if (path.includes('/candidates/1/versions/11?role=REFERENCE')) return response(source('1'));
    if (path.includes('/candidates/2/versions/12?role=REFERENCE')) return response(source('2'));
    return response(page([]));
  });
  mountRouter(() => h(ConflictCreate), { path: '/knowledge-conflicts/new', state: { healthScanCandidate: {
    leftDocumentId: '1', leftVersionId: '11', rightDocumentId: '2', rightVersionId: '12',
  } } });

  const rolePicker = await screen.findByRole('region', { name: '雷达候选角色选择' });
  await fireEvent.click(within(rolePicker).getByRole('radio', { name: /主文档：资料1/ }));
  await fireEvent.click(within(rolePicker).getByRole('button', { name: '按所选角色重新核对并填入' }));

  await screen.findByText(/适用期修订已变化/);
  expect(screen.queryByRole('region', { name: '雷达候选角色选择' })).toBeNull();
  expect(screen.getByText('主文档：尚未选择')).toBeTruthy();
  expect((screen.getByRole('checkbox', { name: /我已核对当前版本/ }) as HTMLInputElement).checked).toBe(false);
  expect((screen.getByRole('button', { name: '开始检查' }) as HTMLButtonElement).disabled).toBe(true);
});

it('页面隐藏立即卸载证据和草稿，恢复只重新读取', async () => {
  const { transport } = await connect(() => response(detail()));
  mountRouter(() => h(ConflictPage), { path: '/knowledge-conflicts/9007199254740993', routes: [{ path: '/knowledge-conflicts/:checkId', component: ConflictPage }] });
  await fireEvent.update(await screen.findByRole('textbox', { name: /复核原因/ }), '隐藏前草稿');
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' });
  document.dispatchEvent(new Event('visibilitychange')); await flushPromises();
  expect(screen.queryByText('住宿标准 · AMOUNT')).toBeNull(); expect(screen.queryByDisplayValue('隐藏前草稿')).toBeNull();
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' });
  document.dispatchEvent(new Event('visibilitychange')); await screen.findByText('住宿标准 · AMOUNT');
  expect(screen.queryByDisplayValue('隐藏前草稿')).toBeNull(); expect(transport.mock.calls.every(([, options]) => options.method !== 'POST')).toBe(true);
});

it('候选刷新保留仍有资格的固定版本，搬迁撤权后清除旧选择标题', async () => {
  let moved = false, revoked = false;
  await connect(path => response(page(path.includes('role=MAIN') ? [source()] : revoked ? [] : [{ ...source('2'), spaceName: moved ? '新空间' : '空间2' }])));
  mountRouter(() => h(ConflictCreate), { path: '/knowledge-conflicts/new' });
  await fireEvent.click(await screen.findByRole('button', { name: /资料1 · 空间1/ })); await fireEvent.click(await screen.findByRole('button', { name: /资料2 · 空间2/ }));
  const refs = screen.getByRole('region', { name: '参考文档候选' }), selected = screen.getByRole('region', { name: '固定选择确认' });
  moved = true; await fireEvent.click(within(refs).getByRole('button', { name: '查询当前可选资料' }));
  await within(selected).findByText(/资料2 · 新空间 · v1/);
  revoked = true; await fireEvent.click(within(refs).getByRole('button', { name: '查询当前可选资料' })); await flushPromises();
  expect(selected.textContent).not.toContain('资料2'); expect((screen.getByRole('button', { name: '开始检查' }) as HTMLButtonElement).disabled).toBe(true);
});

it('撤销资料阅读后仍可明确申请本人删除，未知删除回执不会重发或恢复正文', async () => {
  let requestId = '';
  const { transport } = await connect((path, options) => {
    if (options.method === 'POST') { requestId = JSON.parse(String(options.body)).requestId; return Promise.reject(new Error('lost')); }
    if (path.includes('/commands/')) return response({ requestId, operation: 'DELETE_CONTENT', state: 'CONTENT_ERASED', resultCode: null, completedAt: time });
    return response({ errorCode: 'FORBIDDEN_OR_NOT_FOUND' }, 404);
  });
  showDetail(); await fireEvent.click(await screen.findByRole('button', { name: '申请删除本人内容' }));
  expect(transport.mock.calls.filter(([, options]) => options.method === 'POST')).toHaveLength(0);
  await fireEvent.click(screen.getByRole('button', { name: '确认删除个人内容' }));
  await fireEvent.click(await screen.findByRole('button', { name: '核对原请求' })); await screen.findByText('个人检查内容已清理。');
  expect(screen.queryByText('住宿标准 · AMOUNT')).toBeNull();
  expect(transport.mock.calls.filter(([, options]) => options.method === 'POST')).toHaveLength(1);
});

it('列表长时间停留只移除已到期的个人摘要，不恢复旧标题', async () => {
  vi.useFakeTimers(); vi.setSystemTime(new Date(time));
  await connect(() => response(page([{ ...summary(), contentExpiresAt: '2026-12-01T12:00:01Z' }, { ...summary(), checkId: '52' }])));
  mountRouter(() => h(ConflictList), { path: '/knowledge-conflicts' }); await flushPromises();
  expect(screen.getByRole('link', { name: /检查 9007199254740993/ })).toBeTruthy();
  await vi.advanceTimersByTimeAsync(1001); await flushPromises();
  expect(screen.queryByRole('link', { name: /检查 9007199254740993/ })).toBeNull();
  expect(screen.getByRole('link', { name: /检查 52/ })).toBeTruthy();
});

it('创建撤权拒绝后清除候选旧标题，迟到候选也不能恢复', async () => {
  let revoked = false, referenceReads = 0;
  const late = deferred<Response>();
  const { transport } = await connect((path, options) => {
    if (options.method === 'POST') { revoked = true; return response({ errorCode: 'FORBIDDEN_OR_NOT_FOUND' }, 404); }
    if (path.includes('role=REFERENCE') && ++referenceReads === 2) return late.promise;
    return response(page(revoked ? [] : [source(path.includes('role=MAIN') ? '1' : '2')], !revoked && path.includes('role=REFERENCE') ? 'next' : null));
  });
  mountRouter(() => h(ConflictCreate), { path: '/knowledge-conflicts/new' });
  await fireEvent.click(await screen.findByRole('button', { name: /资料1 · 空间1/ }));
  await fireEvent.click(await screen.findByRole('button', { name: /资料2 · 空间2/ }));
  await fireEvent.click(screen.getByRole('button', { name: '更多候选' }));
  await fireEvent.click(screen.getByRole('checkbox', { name: /我已核对当前版本/ }));
  await fireEvent.click(screen.getByRole('button', { name: '开始检查' })); await flushPromises();
  late.resolve(response(page([source('2')]))); await flushPromises();
  expect(screen.queryAllByRole('button', { name: /资料2 · 空间2/ })).toHaveLength(0);
  expect(screen.queryAllByRole('button', { name: /资料1 · 空间1/ })).toHaveLength(0);
  expect(transport.mock.calls.filter(([, options]) => options.method === 'POST')).toHaveLength(1);
});
