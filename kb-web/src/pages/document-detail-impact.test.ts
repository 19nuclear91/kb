import { beforeEach, expect, it, vi } from 'vitest';
import { defineComponent, h, reactive } from 'vue';
import { waitFor } from '@testing-library/vue';
import { mount } from '@vue/test-utils';
import type { Session } from '../session';
import type { DocumentSummary } from '../types';
import { impactApi } from '../answerCards/impactApi';

const mocks = vi.hoisted(() => ({
  resources: [] as Array<Record<string, unknown>>,
  permissionCodes: [] as string[],
  reviewEvidence: 'PUBLISHED' as 'NONE' | 'PUBLISHED',
  sessionState: { phase: 'ready', epoch: 1 },
  json: vi.fn(),
}));

vi.mock('../SessionProvider', () => ({ useSession: () => ({
  get state() { return mocks.sessionState; },
  session: { getSnapshot: () => mocks.sessionState, json: mocks.json },
}) }));
vi.mock('../documents/OperationContext', () => ({ useDocumentOperations: () => ({ state: { exclusive: false, uncertain: false }, operations: undefined }) }));
vi.mock('../admin/access', () => ({
  perm: { answerCardWrite: 'answer:card:write', answerCardReview: 'answer:card:review', securityLevelWrite: 'document:security-level:write' },
  useAdminAccess: () => ({ has: (code: string) => mocks.permissionCodes.includes(code), canManageSpace: () => false }),
}));
vi.mock('../useResource', () => ({ useResource: () => mocks.resources.shift() }));
vi.mock('../favorites/useFavorites', () => ({ useFavorites: () => ({ unavailable: () => false }) }));
vi.mock('../validity/useValidityBatch', () => ({ useValidityBatch: () => ({ badges: { value: new Map() }, unavailable: { value: false } }) }));
vi.mock('../changeNotes/useChangeNoteDraft', () => ({ useChangeNoteDraft: () => ({ clear: vi.fn() }) }));
vi.mock('../documents/capabilities', () => ({ canDelete: () => false }));

import DocumentDetail from './DocumentDetail.vue';

const version = { id: '5', versionId: '5', versionNo: 2, current: false, fileName: '历史制度.pdf', fileSize: 10, mimeType: 'application/pdf',
  createdAt: '2026-11-01T00:00:00Z', indexStatus: 'READY', publicationEvidence: 'PUBLISHED' as const };
const document: DocumentSummary = { id: '3', spaceId: '9', title: '制度', securityLevel: 1, currentVersionId: '5',
  currentVersionNo: 2, currentFileName: version.fileName, currentMimeType: version.mimeType,
  currentIndexStatus: 'READY', updatedAt: '2026-11-01T00:00:00Z', versions: [version] };
const status = {
  state: { documentId: '3', versionId: '5', versionNo: 2, stateVersion: '1', indexStatus: 'READY', policy: 'AUTO',
    publicationEvidence: 'PUBLISHED', reviewState: 'NONE', currentVersionId: '5' },
  capabilities: { canRead: true, canDownload: false, canSubmit: false, canApprove: false, canReject: false,
    canWithdraw: false, canRefresh: false, canReadOpinions: false },
  rounds: [], hasMore: false, nextCursor: null,
};

function resource(data: unknown) {
  return { key: '3/0', revision: 0, data, loading: false, status: 200, error: undefined, reload: vi.fn() };
}

beforeEach(() => {
  vi.restoreAllMocks();
  mocks.sessionState = reactive({ phase: 'ready', epoch: 1 });
  mocks.json.mockReset().mockResolvedValue({});
  mocks.resources = [resource(structuredClone(document)), resource({ documentId: '3', canDownload: false,
    canUploadVersion: false, canRetry: false, canDelete: false, canEditMetadata: false })];
  mocks.permissionCodes = ['answer:card:write'];
  mocks.reviewEvidence = 'PUBLISHED';
  vi.spyOn(impactApi, 'documents').mockResolvedValue({ documentId: '3', versionId: '5', coverage: 'PENDING',
    statusCounts: { PENDING: '0', EDITING: '0', IN_REVIEW: '0', BLOCKED: '0', COMPLETED: '0' },
    items: [], hasMore: false, nextCursor: null, asOfDate: '2026-11-04' });
});

const ReviewStub = defineComponent({
  emits: ['status', 'changed', 'denied'],
  setup(_, { emit }) {
    emit('status', { ...status, state: { ...status.state, publicationEvidence: mocks.reviewEvidence } });
    return () => h('div', '模拟固定版本读取资格');
  },
});
const ButtonStub = defineComponent({
  props: { disabled: Boolean, loading: Boolean, type: String, plain: Boolean, link: Boolean },
  setup(props, { slots, attrs }) {
    return () => h('button', { ...attrs, disabled: props.disabled || props.loading }, slots.default?.());
  },
});
const SlotStub = defineComponent({ setup(_, { slots }) { return () => h('div', slots.default?.()); } });

const stubs = {
  VersionReviewPanel: ReviewStub,
  VersionPreview: true, MetadataPanel: true, FavoriteButton: true, ApplicabilityPanel: true, ChangeNotePanel: true,
  CompareSelector: true, ApplicabilityBadge: true, UploadDialog: true, ProgressCard: true, VersionComments: true,
  DownloadButton: true, Feedback: true, PageHeader: true, KbAlert: true, ElButton: ButtonStub, ElSpace: SlotStub, ElTable: SlotStub,
  ElTableColumn: true, RouterLink: true,
};

it('已发布历史版本按需展开影响查询并将固定版本传给结果区', async () => {
  const component = mount(DocumentDetail, {
    props: { documentId: '3', onDelete: vi.fn(), onInvalidate: vi.fn() },
    global: { stubs },
  });
  await waitFor(() => expect(component.text()).toContain('当前发布：v2'));
  component.findComponent(ReviewStub).vm.$emit('status', status);
  await component.vm.$nextTick();
  await waitFor(() => expect(component.text()).toContain('查看变更影响'));
  expect(impactApi.documents).not.toHaveBeenCalled();
  const action = component.findAll('button').find(button => button.text().includes('查看变更影响'));
  expect(action).toBeDefined();
  await action!.trigger('click');
  await waitFor(() => expect(impactApi.documents).toHaveBeenCalledWith(expect.anything(), '3', '5', null, null, expect.any(AbortSignal)));
  expect(component.text()).toContain('分析尚未齐备');
  component.unmount();
});

it.each([
  ['未发布候选版本', 'NONE', ['answer:card:write']],
  ['只有空间管理资格', 'PUBLISHED', ['space:manage-all']],
])('%s不展示影响入口也不预取受影响卡片', async (_label, evidence, permissions) => {
  mocks.permissionCodes = permissions;
  mocks.reviewEvidence = evidence as 'NONE' | 'PUBLISHED';
  const candidate = structuredClone(document);
  candidate.versions = [{ ...version, current: true, publicationEvidence: evidence as 'NONE' | 'PUBLISHED' }];
  mocks.resources = [resource(candidate), resource({ documentId: '3', canDownload: false,
    canUploadVersion: false, canRetry: false, canDelete: false, canEditMetadata: false })];
  const component = mount(DocumentDetail, {
    props: { documentId: '3', onDelete: vi.fn(), onInvalidate: vi.fn() },
    global: { stubs },
  });

  await waitFor(() => expect(component.text()).toContain('当前发布：v2'));
  component.findComponent(ReviewStub).vm.$emit('status', { ...status,
    state: { ...status.state, publicationEvidence: mocks.reviewEvidence } });
  await component.vm.$nextTick();
  expect(component.text()).not.toContain('查看变更影响');
  expect(impactApi.documents).not.toHaveBeenCalled();
  component.unmount();
});
