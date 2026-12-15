import { useEffect } from 'react'
import { reportActivity } from './api'
import { deviceLabel } from './device-label'

type NavigatorWithModel = Navigator & {
  userAgentData?: {
    getHighEntropyValues: (hints: string[]) => Promise<{ model?: string }>
  }
}

async function reportedDevice() {
  const navigatorWithModel = navigator as NavigatorWithModel
  const hints = navigatorWithModel.userAgentData
  if (!hints) return deviceLabel(undefined, navigator.userAgent)
  const model = await Promise.race([
    hints.getHighEntropyValues(['model']).then((data) => data.model).catch(() => undefined),
    new Promise<undefined>((resolve) => window.setTimeout(resolve, 350)),
  ])
  return deviceLabel(model, navigator.userAgent)
}

export function useCalendarActivity(accountId?: string, expiresAt?: string) {
  useEffect(() => {
    if (!accountId || !expiresAt) return
    const lifetime = new AbortController()
    let lastReport: number | undefined
    let pending = false
    let label: Promise<string | undefined> | undefined
    const report = () => {
      if (pending || document.visibilityState !== 'visible') return
      const now = performance.now()
      if (lastReport !== undefined && now - lastReport < 60_000) return
      pending = true
      label ??= reportedDevice()
      void label
        .catch(() => deviceLabel(undefined, navigator.userAgent))
        .then((device) => {
          if (!lifetime.signal.aborted && document.visibilityState === 'visible') {
            lastReport = performance.now()
            return reportActivity(device, lifetime.signal)
          }
        })
        .catch(() => undefined)
        .finally(() => { pending = false })
    }
    const firstVisible = () => {
      if (lastReport === undefined) report()
    }
    report()
    document.addEventListener('visibilitychange', firstVisible, { signal: lifetime.signal })
    for (const event of ['pointerdown', 'keydown', 'wheel', 'touchmove']) {
      window.addEventListener(event, report, { passive: true, capture: true, signal: lifetime.signal })
    }
    return () => lifetime.abort()
  }, [accountId, expiresAt])
}
