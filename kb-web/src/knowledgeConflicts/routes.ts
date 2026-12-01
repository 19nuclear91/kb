/** 返回路径只含不透明ID，不接受查询或片段携带资料内容。 */
export function conflictRoute(value: unknown): 'list' | 'new' | 'detail' | null {
  if (value === '/knowledge-conflicts') return 'list';
  if (value === '/knowledge-conflicts/new') return 'new';
  if (typeof value !== 'string') return null;
  const match = /^\/knowledge-conflicts\/(new\/)?([1-9]\d{0,18})$/.exec(value);
  if (!match || BigInt(match[2]) > 9223372036854775807n) return null;
  return match[1] ? 'new' : 'detail';
}
