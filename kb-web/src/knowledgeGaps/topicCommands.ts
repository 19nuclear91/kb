import { ApiError, isAbort } from '../api';
import type { Session } from '../session';
import { gapTopicClassify, requireGapSession } from './api';
import { gapId, gapRequestId, gapVersion } from './input';
import { type ExactInteger, type GapTopicClassificationReceipt, gapTopicUnknownNotice } from './types';

export interface GapTopicCommandState {
  readonly phase: 'idle' | 'submitting' | 'confirmed' | 'uncertain' | 'rejected';
  readonly message?: string;
  readonly status?: number;
}
export type GapTopicCommandOutcome = { status: 'confirmed'; value: GapTopicClassificationReceipt } | { status: 'uncertain' }
  | { status: 'rejected'; error: ApiError } | { status: 'ignored' };
interface TopicBinding {
  readonly key: string;
  readonly requestId: string;
  readonly gapId: string;
  readonly topicId: string | null;
  readonly expectedTopicRevision: bigint;
}
type ExecuteTopicCommand = typeof gapTopicClassify;

/** 分类命令使用独立 topic revision 和回执，不借用工作流版本或工作流命令。 */
export class GapTopicCommands {
  private state: GapTopicCommandState = { phase: 'idle' };
  private binding: TopicBinding | null = null;
  private controller: AbortController | null = null;
  private generation = 0;
  private lock = false;
  private closed = false;
  private scope: string;
  private epoch: number;
  private actor: string | null;
  private listeners = new Set<() => void>();
  private unsubscribe: () => void;

  constructor(private readonly session: Session, scope: string, private readonly execute: ExecuteTopicCommand = gapTopicClassify,
    private readonly newRequestId: () => string = () => crypto.randomUUID()) {
    this.scope = scope;
    this.epoch = session.getSnapshot().epoch;
    this.actor = session.getSnapshot().me?.user.userId ?? null;
    this.unsubscribe = session.subscribe(() => {
      const current = session.getSnapshot();
      if (current.epoch !== this.epoch || current.me?.user.userId !== this.actor || current.phase !== 'ready') {
        this.clear();
        this.epoch = current.epoch;
        this.actor = current.me?.user.userId ?? null;
      }
    });
  }

  getSnapshot = (): GapTopicCommandState => this.state;
  subscribe = (listener: () => void) => { this.listeners.add(listener); return () => { this.listeners.delete(listener); }; };

  private patch(state: GapTopicCommandState) {
    this.state = Object.freeze(state);
    this.listeners.forEach(listener => listener());
  }

  setScope(scope: string): void {
    if (scope !== this.scope) {
      this.clear();
      this.scope = scope;
    }
  }

  clear(): void {
    this.generation++;
    this.controller?.abort();
    this.controller = null;
    this.binding = null;
    this.lock = false;
    this.patch({ phase: 'idle' });
  }

  dispose(): void {
    this.closed = true;
    this.clear();
    this.unsubscribe();
    this.listeners.clear();
  }

  submit(input: { gapId: string; topicId: string | null; expectedTopicRevision: ExactInteger }): Promise<GapTopicCommandOutcome> {
    if (this.closed || this.lock) return Promise.resolve({ status: 'ignored' });
    let binding: TopicBinding;
    try {
      requireGapSession(this.session);
      const gap = gapId(input.gapId), topic = input.topicId === null ? null : gapId(input.topicId);
      const revision = gapVersion(input.expectedTopicRevision);
      const key = JSON.stringify([gap, topic, revision.toString()]);
      binding = this.binding?.key === key ? this.binding : Object.freeze({ key, gapId: gap, topicId: topic,
        expectedTopicRevision: revision, requestId: gapRequestId(this.newRequestId()) });
    } catch (error) {
      const failure = error instanceof ApiError ? error : new ApiError(400);
      if (!this.binding) this.patch({ phase: 'rejected', message: failure.message, status: failure.status });
      return Promise.resolve({ status: 'rejected', error: failure });
    }
    this.binding = binding;
    return this.run(binding);
  }

  retry(): Promise<GapTopicCommandOutcome> {
    if (this.closed || this.lock || !this.binding || this.state.phase !== 'uncertain') return Promise.resolve({ status: 'ignored' });
    return this.run(this.binding);
  }

  matches(input: { gapId: string; topicId: string | null; expectedTopicRevision: ExactInteger }): boolean {
    try {
      if (!this.binding) return false;
      const gap = gapId(input.gapId), topic = input.topicId === null ? null : gapId(input.topicId);
      const revision = gapVersion(input.expectedTopicRevision);
      return this.binding.key === JSON.stringify([gap, topic, revision.toString()]);
    } catch {
      return false;
    }
  }

  private async run(binding: TopicBinding): Promise<GapTopicCommandOutcome> {
    const id = ++this.generation, epoch = this.session.getSnapshot().epoch, scope = this.scope;
    const controller = new AbortController();
    this.lock = true;
    this.controller = controller;
    this.patch({ phase: 'submitting' });
    const live = () => !this.closed && id === this.generation && epoch === this.session.getSnapshot().epoch
      && scope === this.scope;
    try {
      requireGapSession(this.session);
      const value = await this.execute(this.session, binding.gapId, binding.topicId, binding.expectedTopicRevision,
        binding.requestId, controller.signal);
      if (!live()) return { status: 'ignored' };
      this.binding = null;
      this.patch({ phase: 'confirmed' });
      return { status: 'confirmed', value };
    } catch (error) {
      if (!live()) return { status: 'ignored' };
      const status = error instanceof ApiError ? error.status : 0;
      if (isAbort(error) || !(error instanceof ApiError) || status === 0 || status >= 500) {
        this.patch({ phase: 'uncertain', message: gapTopicUnknownNotice });
        return { status: 'uncertain' };
      }
      this.binding = null;
      this.patch({ phase: 'rejected', message: error.message, status });
      return { status: 'rejected', error };
    } finally {
      if (id === this.generation) {
        this.lock = false;
        this.controller = null;
      }
    }
  }
}
