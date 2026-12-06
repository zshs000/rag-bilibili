export function createSingleVideoImportTask({
  api,
  onChange = () => {},
  onError = () => {},
  interval = 2000,
  schedule = setTimeout,
  unschedule = clearTimeout,
}) {
  let state = { batch: null, submitting: false, polling: false, refreshing: false };
  let disposed = false;
  let generation = 0;
  let createGeneration = 0;
  let timer = null;

  function update(changes) {
    state = { ...state, ...changes };
    onChange({ ...state });
  }

  function invalidatePolling() {
    generation += 1;
    if (timer !== null) unschedule(timer);
    timer = null;
    return generation;
  }

  function isCurrent(requestGeneration, batchId) {
    return !disposed && generation === requestGeneration && state.batch?.id === batchId;
  }

  function scheduleNext(requestGeneration, batchId) {
    if (!isCurrent(requestGeneration, batchId) || state.batch.status !== "RUNNING") return;
    timer = schedule(async () => {
      if (!isCurrent(requestGeneration, batchId)) return;
      timer = null;
      await queryDetail(requestGeneration, batchId);
    }, interval);
  }

  async function queryDetail(requestGeneration, batchId) {
    try {
      const batch = await api.detail(batchId);
      if (!isCurrent(requestGeneration, batchId)) return null;
      update({ batch, polling: batch.status === "RUNNING", refreshing: false });
      if (state.polling) scheduleNext(requestGeneration, batchId);
      return batch;
    } catch (error) {
      if (!isCurrent(requestGeneration, batchId)) return null;
      invalidatePolling();
      update({ polling: false, refreshing: false });
      onError(error);
      return null;
    }
  }

  async function submit(form) {
    if (disposed || state.submitting || state.batch?.status === "RUNNING") return null;

    const pollingGeneration = invalidatePolling();
    const requestGeneration = ++createGeneration;
    update({ batch: null, submitting: true, polling: false, refreshing: false });
    try {
      const batch = await api.create({
        inputs: [form.bvidOrUrl],
        sessdata: form.sessdata,
        biliJct: form.biliJct,
        buvid3: form.buvid3,
      });
      if (disposed || requestGeneration !== createGeneration) return null;
      const polling = generation === pollingGeneration && batch.status === "RUNNING";
      update({ batch, submitting: false, polling });
      if (polling) scheduleNext(pollingGeneration, batch.id);
      return batch;
    } catch (error) {
      if (disposed || requestGeneration !== createGeneration) return null;
      update({ submitting: false, polling: false });
      onError(error);
      return null;
    }
  }

  async function refresh() {
    if (disposed || state.submitting || state.refreshing || !state.batch?.id) return null;
    const requestGeneration = invalidatePolling();
    const batchId = state.batch.id;
    update({ polling: false, refreshing: true });
    return queryDetail(requestGeneration, batchId);
  }

  function stop() {
    if (disposed) return;
    invalidatePolling();
    update({ polling: false, refreshing: false });
  }

  function dispose() {
    if (disposed) return;
    disposed = true;
    createGeneration += 1;
    invalidatePolling();
    update({ submitting: false, polling: false, refreshing: false });
  }

  onChange({ ...state });
  return { submit, refresh, stop, dispose };
}
