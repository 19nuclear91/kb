import { expect, it } from 'vitest';
import { h } from 'vue';
import { flushPromises } from '@vue/test-utils';
import { screen } from '@testing-library/vue';
import { mountRouter } from '../test/app';
import NotificationTargetPanel from './NotificationTargetPanel.vue';
import type { NotificationItem, NotificationTarget, NotificationType } from './api';

function notification(type: NotificationType, target: NotificationTarget): NotificationItem {
  return { notificationId: 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee', type, target, createdAt: '2026-11-01T00:00:00Z', readAt: null };
}

it.each([
  ['ANSWER_CARD_IMPACT_REVIEW', { kind: 'ANSWER_CARD_IMPACT', taskId: '9007199254740993' }, '/answer-cards/impacts/9007199254740993'],
  ['ANSWER_CARD_IMPACT_REASSIGN', { kind: 'ANSWER_CARD_MANAGEMENT', spaceId: '7' }, '/answer-cards/management/7'],
  ['ANSWER_CARD_IMPACT_SUMMARY', { kind: 'ANSWER_CARD_IMPACT_LIST' }, '/answer-cards/impacts'],
] as const)('通知目标 %s 在打开时只跳转固定受保护路由，不调用已读或正文接口', async (type, target, expectedPath) => {
  const view = mountRouter(() => h(NotificationTargetPanel, { item: notification(type, target) }), { path: '/notifications' });
  await flushPromises();
  expect(view.router.currentRoute.value.path).toBe(expectedPath);
  expect(screen.getByText(/不标记已读|不会加载答案内容|通知不提供数量/)).toBeTruthy();
  expect(screen.queryByRole('button', { name: /标记已读/ })).toBeNull();
  view.unmount();
});
