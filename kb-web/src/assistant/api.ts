import { ApiError, positiveId } from '../api';
import type { Conversation, QueryPage } from '../types';

export function conversation(value: unknown): Conversation {
  const item = value as Conversation;
  if (!item || typeof item !== 'object' || !['CHAT', 'TOPIC'].includes(item.kind)
    || typeof item.id !== 'string' || typeof item.title !== 'string' || typeof item.createdAt !== 'string'
    || !Number.isFinite(Date.parse(item.createdAt)) || typeof item.lastTurnSeq !== 'bigint' || item.lastTurnSeq < 0n
    || (item.activeTurnId !== null && (typeof item.activeTurnId !== 'string' || !/^[0-9a-f-]{36}$/i.test(item.activeTurnId)))) {
    throw new ApiError(503);
  }
  try { positiveId(item.id); } catch { throw new ApiError(503); }
  return item;
}

export function conversationPage(value: unknown): QueryPage<Conversation> {
  const page = value as QueryPage<unknown>;
  if (!page || !Array.isArray(page.items) || page.items.length > 100
    || (page.nextCursor !== null && (typeof page.nextCursor !== 'string' || !page.nextCursor))) throw new ApiError(503);
  return { items: page.items.map(conversation), nextCursor: page.nextCursor };
}
