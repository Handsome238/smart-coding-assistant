import { ApiError } from '../api/client'
import { check, type Api, type Task } from '../api/activities'
export const active = (t: Task) => t.state === 'QUEUED' || t.state === 'RUNNING'
export function watchTask(
  api: Api,
  initial: Task,
  accept: (task: Task) => void,
  fail: (message: string) => void,
) {
  let timer: ReturnType<typeof setTimeout> | undefined,
    stopped = false,
    busy = false,
    delay = 2000
  function schedule(ms: number) {
    clearTimeout(timer)
    if (!stopped && !document.hidden) timer = setTimeout(refresh, ms)
  }
  async function refresh() {
    clearTimeout(timer)
    if (stopped || busy || document.hidden) return
    busy = true
    try {
      const t = await api.task(initial.taskId)
      if (stopped) return
      check(t.taskId === initial.taskId && t.type === initial.type)
      accept(t)
      delay = 2000
      if (active(t)) schedule(delay)
      else stop()
    } catch (e) {
      if (stopped) return
      const retry = e instanceof ApiError && (e.status === 0 || e.status === 429 || e.status >= 500)
      fail((e as Error).message + (retry ? ' 正在重试查询。' : ''))
      if (retry) {
        schedule(delay)
        delay = Math.min(8000, delay * 2)
      }
    } finally {
      busy = false
    }
  }
  function visible() {
    clearTimeout(timer)
    if (!document.hidden) void refresh()
  }
  function stop() {
    stopped = true
    clearTimeout(timer)
    document.removeEventListener('visibilitychange', visible)
  }
  document.addEventListener('visibilitychange', visible)
  schedule(active(initial) ? 2000 : 0)
  return { stop, refresh }
}
