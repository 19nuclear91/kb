import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue';
import { ApiError, isAbort, messageOf, positiveId } from '../api';
import { useSession } from '../SessionProvider';
import { liveView } from '../liveView';
import { perm, useAdminAccess } from './access';
import { healthScanCandidates, healthScanOverview, startHealthScan, type HealthScanCandidates, type HealthScanOverview } from './healthScanApi';

interface View {
  loading: boolean;
  starting: boolean;
  overview?: HealthScanOverview;
  candidates?: HealthScanCandidates;
  error?: string;
  candidatesError?: string;
  startError?: string;
}

/** 扫描读取和显式启动拥有独立生命周期；只轮询任务状态，不会自动发起扫描。 */
export function useHealthScanQuery(spaceId: () => string) {
  const auth = useSession(), access = useAdminAccess();
  const hidden = ref(document.visibilityState === 'hidden'), resuming = ref(false);
  const view = shallowRef<View>({ loading: false, starting: false });
  const key = computed(() => `${auth.state.epoch}|${spaceId()}`);
  const facts = computed(() => `${access.permissionFactsKey ?? access.has(perm.healthRead)}|${access.factsKey ?? ''}|${access.has(perm.healthScan)}`);
  const enabled = computed(() => !hidden.value && !resuming.value && auth.state.phase === 'ready'
    && access.status === 'ready' && access.has(perm.healthRead));
  const canStart = computed(() => enabled.value && access.has(perm.healthScan));
  let generation = 0, controller: AbortController | null = null, timer: number | null = null;
  let blocked = false, mounted = true, sawCheck = false;

  function cancel() {
    generation++;
    controller?.abort();
    controller = null;
    if (timer !== null) {
      window.clearTimeout(timer);
      timer = null;
    }
  }

  function hideForDenied(error: unknown) {
    const status = error instanceof ApiError ? error.status : 503;
    if (status !== 403 && status !== 404) return false;
    blocked = true;
    view.value = { loading: false, starting: false, error: messageOf(error) };
    access.check(true);
    return true;
  }

  function schedule(overview: HealthScanOverview, target: string) {
    const status = overview.latestAttempt?.status;
    if (status !== 'QUEUED' && status !== 'RUNNING') return;
    timer = window.setTimeout(() => {
      timer = null;
      if (enabled.value && spaceId() === target) load(true);
    }, 3000);
  }

  function load(preserve = false) {
    if (!enabled.value || !mounted) return;
    cancel();
    const target = spaceId();
    try {
      positiveId(target);
    } catch {
      view.value = { loading: false, starting: false, error: '目标不可访问。' };
      return;
    }
    if (blocked) {
      view.value = { loading: false, starting: false, error: '当前资格需重新核对，请主动重试。' };
      return;
    }

    const session = auth.session, epoch = auth.state.epoch, at = generation, atFacts = facts.value;
    const abort = new AbortController();
    controller = abort;
    const previous = preserve ? view.value : undefined;
    view.value = { ...(previous ?? {}), loading: true, starting: false, error: undefined,
      candidatesError: undefined, startError: undefined };
    const live = () => mounted && at === generation && key.value === `${epoch}|${target}` && facts.value === atFacts
      && enabled.value && auth.session === session && session.getSnapshot().epoch === epoch && !abort.signal.aborted;

    void (async () => {
      try {
        const overview = await healthScanOverview(session, target, abort.signal);
        if (!live()) return;
        const matchingCandidates = previous && previous.candidates?.scanId === overview.latestSuccessfulScan?.scanId
          ? previous.candidates : undefined;
        view.value = { ...view.value, overview, candidates: matchingCandidates };
        try {
          const candidates = await healthScanCandidates(session, target, abort.signal);
          if (!live()) return;
          if (candidates.available !== (overview.latestSuccessfulScan !== null)
              || candidates.scanId !== (overview.latestSuccessfulScan?.scanId ?? null)
              || candidates.completedAt !== (overview.latestSuccessfulScan?.completedAt ?? null)) {
            throw new ApiError(503);
          }
          view.value = { ...view.value, loading: false, candidates, candidatesError: undefined };
        } catch (error) {
          if (!live() || isAbort(error)) return;
          if (hideForDenied(error)) return;
          const retained = view.value.candidates?.scanId === overview.latestSuccessfulScan?.scanId
            ? view.value.candidates : undefined;
          view.value = { ...view.value, loading: false, candidates: retained, candidatesError: messageOf(error) };
        }
        if (live()) schedule(overview, target);
      } catch (error) {
        if (!live() || isAbort(error)) return;
        if (hideForDenied(error)) return;
        view.value = { loading: false, starting: false, error: messageOf(error) };
      } finally {
        if (controller === abort) controller = null;
      }
    })();
  }

  function launch() {
    if (!canStart.value || view.value.loading || view.value.starting || blocked) return;
    cancel();
    const target = spaceId();
    try {
      positiveId(target);
    } catch {
      view.value = { loading: false, starting: false, error: '目标不可访问。' };
      return;
    }
    const session = auth.session, epoch = auth.state.epoch, at = generation, atFacts = facts.value;
    const abort = new AbortController();
    controller = abort;
    view.value = { ...view.value, starting: true, startError: undefined };
    const live = () => mounted && at === generation && key.value === `${epoch}|${target}` && facts.value === atFacts
      && canStart.value && auth.session === session && session.getSnapshot().epoch === epoch && !abort.signal.aborted;
    void startHealthScan(session, target, abort.signal).then(() => {
      if (live()) load(true);
    }, error => {
      if (!live() || isAbort(error)) return;
      if (hideForDenied(error)) return;
      view.value = { ...view.value, starting: false, startError: messageOf(error) };
    }).finally(() => {
      if (controller === abort) controller = null;
    });
  }

  watch(key, () => { blocked = false; cancel(); view.value = { loading: false, starting: false }; }, { flush: 'sync' });
  watch([enabled, key, facts], () => {
    cancel();
    view.value = { loading: false, starting: false };
    if (enabled.value) load();
  }, { immediate: true, flush: 'sync' });

  function visibility() {
    cancel();
    view.value = { loading: false, starting: false };
    if (document.visibilityState === 'hidden') {
      hidden.value = true;
    } else {
      resuming.value = true;
      sawCheck = false;
      hidden.value = false;
      access.check(true);
    }
  }

  watch(() => access.status, value => {
    if (!resuming.value) return;
    if (value !== 'ready') sawCheck = true;
    if (value === 'ready' && sawCheck) resuming.value = false;
  }, { flush: 'sync' });

  document.addEventListener('visibilitychange', visibility);
  onScopeDispose(() => {
    mounted = false;
    cancel();
    document.removeEventListener('visibilitychange', visibility);
  });

  function retry() {
    if (view.value.loading || view.value.starting) return;
    if (blocked) {
      blocked = false;
      access.check(true);
      return;
    }
    load(true);
  }

  return liveView(() => ({ ...(enabled.value ? view.value : { loading: false, starting: false }),
    enabled: enabled.value, canStart: canStart.value, retry, refresh: () => { if (!view.value.loading) load(true); },
    launch }));
}
