import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue';
import { ApiError, isAbort, messageOf, positiveId } from '../api';
import { useSession } from '../SessionProvider';
import { liveView } from '../liveView';
import { perm, useAdminAccess } from './access';
import { HealthError, healthInsights, type HealthInsights } from './healthApi';

interface View { loading: boolean; data?: HealthInsights; error?: string; status?: number; reason?: string }
const denials = new WeakMap<object, { epoch: number; spaces: Set<string> }>();

/** 洞察使用独立读取生命周期；不会让评分故障覆盖六类雷达结果。 */
export function useHealthInsightsQuery(spaceId: () => string) {
  const auth = useSession(), access = useAdminAccess();
  const hidden = ref(document.visibilityState === 'hidden'), resuming = ref(false);
  const view = shallowRef<View>({ loading: false });
  const key = computed(() => `${auth.state.epoch}|${spaceId()}`);
  const facts = computed(() => `${access.permissionFactsKey ?? access.has(perm.healthRead)}|${access.factsKey ?? ''}`);
  const enabled = computed(() => !hidden.value && !resuming.value && auth.state.phase === 'ready'
    && access.status === 'ready' && access.has(perm.healthRead));
  let generation = 0, controller: AbortController | null = null, blocked = false, mounted = true, sawCheck = false;

  function deniedSpaces() {
    let record = denials.get(auth.session);
    if (!record || record.epoch !== auth.state.epoch) {
      record = { epoch: auth.state.epoch, spaces: new Set() };
      denials.set(auth.session, record);
    }
    return record.spaces;
  }

  function clear() {
    generation++;
    controller?.abort();
    controller = null;
    view.value = { loading: false };
  }

  function start() {
    if (!enabled.value || !mounted) return;
    clear();
    const target = spaceId();
    try {
      positiveId(target);
    } catch {
      view.value = { loading: false, status: 404, error: '目标不可访问。' };
      return;
    }
    if (blocked || deniedSpaces().has(target)) {
      view.value = { loading: false, status: 403, error: '当前资格需重新核对，请主动重试。' };
      return;
    }

    const session = auth.session, epoch = auth.state.epoch, at = generation, atFacts = facts.value;
    const abort = new AbortController();
    controller = abort;
    view.value = { loading: true };
    const live = () => mounted && at === generation && key.value === `${epoch}|${target}`
      && facts.value === atFacts && enabled.value && auth.session === session
      && session.getSnapshot().epoch === epoch && !abort.signal.aborted;

    void healthInsights(session, target, abort.signal).then(data => {
      if (live()) view.value = { loading: false, data };
    }, error => {
      if (!live() || isAbort(error)) return;
      const status = error instanceof ApiError ? error.status : 503;
      const reason = error instanceof HealthError ? error.reason : undefined;
      view.value = { loading: false, error: messageOf(error), status, reason };
      if (status === 403 || status === 404) {
        blocked = true;
        deniedSpaces().add(target);
        access.check(true);
      }
    }).finally(() => {
      if (controller === abort) controller = null;
    });
  }

  watch(key, () => { blocked = false; clear(); }, { flush: 'sync' });
  watch([enabled, key, facts], () => {
    clear();
    if (enabled.value) start();
  }, { immediate: true, flush: 'sync' });

  function visibility() {
    clear();
    if (document.visibilityState === 'hidden') {
      hidden.value = true;
      return;
    }
    resuming.value = true;
    sawCheck = false;
    hidden.value = false;
    access.check(true);
  }

  watch(() => access.status, status => {
    if (!resuming.value) return;
    if (status !== 'ready') sawCheck = true;
    if (status === 'ready' && sawCheck) resuming.value = false;
  }, { flush: 'sync' });

  document.addEventListener('visibilitychange', visibility);
  onScopeDispose(() => {
    mounted = false;
    clear();
    document.removeEventListener('visibilitychange', visibility);
  });

  function retry() {
    if (view.value.loading) return;
    if (blocked || deniedSpaces().has(spaceId())) {
      blocked = false;
      deniedSpaces().delete(spaceId());
      access.check(true);
      return;
    }
    start();
  }

  return liveView(() => ({ ...(enabled.value ? view.value : { loading: false }), enabled: enabled.value, retry,
    refresh: () => { if (!view.value.loading) start(); } }));
}
