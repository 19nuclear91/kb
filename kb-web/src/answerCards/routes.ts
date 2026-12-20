/** 同步路由识别不加载卡片正文协议或业务页面。 */
export function cardRouteKind(value: unknown): 'browse' | 'workspaces' | 'management' | 'impact-list' | 'impact-task' | 'impact-management' | 'workspace' | 'detail' | null {
  if (value === '/answer-cards') return 'browse';
  if (value === '/answer-cards/workspace') return 'workspaces';
  if (value === '/answer-cards/management') return 'management';
  if (value === '/answer-cards/impacts') return 'impact-list';
  if (typeof value !== 'string') return null;
  const impactManagement = /^\/answer-cards\/management\/([1-9]\d{0,18})$/.exec(value);
  const impactTask = /^\/answer-cards\/impacts\/([1-9]\d{0,18})$/.exec(value);
  if (impactManagement && BigInt(impactManagement[1]!) <= 9223372036854775807n) return 'impact-management';
  if (impactTask && BigInt(impactTask[1]!) <= 9223372036854775807n) return 'impact-task';
  const match = /^\/answer-cards\/([1-9]\d{0,18})\/(workspace|revisions\/([1-9]\d{0,18}))$/.exec(value);
  if (!match || BigInt(match[1]!) > 9223372036854775807n || match[3] && BigInt(match[3]) > 9223372036854775807n) return null;
  return match[2] === 'workspace' ? 'workspace' : 'detail';
}
