import { useEffect, useState, type FormEvent } from 'react'
import { reminders, type ReminderSettings } from './api'

async function currentSubscription() {
  const registration = await navigator.serviceWorker?.getRegistration('/')
  return registration?.pushManager?.getSubscription()
}

export async function removeReminderDevice() {
  const subscription = await currentSubscription()
  if (!subscription) return
  try {
    await reminders.remove(subscription.endpoint)
  } finally {
    await subscription.unsubscribe()
  }
}

function pushSupported() {
  return 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window
}

export function ReminderPreferences() {
  const [open, setOpen] = useState(false)
  const [settings, setSettings] = useState<ReminderSettings>()
  const [deviceEnabled, setDeviceEnabled] = useState(false)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const supported = pushSupported()

  useEffect(() => {
    if (!open) return
    let active = true
    reminders.settings().then((value) => {
      if (active) setSettings(value)
    }).catch(() => {
      if (active) setError('Die Einstellungen konnten nicht geladen werden.')
    })
    if (supported) {
      currentSubscription().then((subscription) => {
        if (active) setDeviceEnabled(Boolean(subscription) && Notification.permission === 'granted')
      }).catch(() => {
        if (active) setError('Die Benachrichtigungen konnten nicht geprüft werden.')
      })
    }
    return () => { active = false }
  }, [open, supported])

  async function perform(action: () => Promise<void>) {
    setBusy(true)
    setMessage('')
    setError('')
    try {
      await action()
    } catch {
      setError('Die Aktion ist fehlgeschlagen. Prüfe die Benachrichtigungseinstellungen deines Geräts.')
    } finally {
      setBusy(false)
    }
  }

  async function enableDevice() {
    if (!settings) return
    // Request permission directly from the button gesture, including on iOS.
    if (await Notification.requestPermission() !== 'granted') {
      setError('Erlaube Benachrichtigungen in den Geräteeinstellungen und versuche es erneut.')
      return
    }
    await navigator.serviceWorker.register('/reminders-sw.js')
    const ready = await navigator.serviceWorker.ready
    let subscription = await ready.pushManager.getSubscription()
    const key = atob(settings.publicKey.replace(/-/g, '+').replace(/_/g, '/'))
    const applicationServerKey = Uint8Array.from(key, (character) =>
      character.charCodeAt(0),
    )
    const previousKey = subscription?.options.applicationServerKey
    if (
      subscription &&
      previousKey &&
      (previousKey.byteLength !== applicationServerKey.byteLength ||
        new Uint8Array(previousKey).some(
          (byte, index) => byte !== applicationServerKey[index],
        ))
    ) {
      await subscription.unsubscribe()
      subscription = null
    }
    if (!subscription) {
      subscription = await ready.pushManager.subscribe({
        userVisibleOnly: true,
        applicationServerKey,
      })
    }
    try {
      await reminders.subscribe(subscription.toJSON())
    } catch (reason) {
      await subscription.unsubscribe()
      setDeviceEnabled(false)
      throw reason
    }
    setDeviceEnabled(true)
    setMessage('Benachrichtigungen sind auf diesem Gerät aktiviert.')
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!settings) return
    const { enabled, daysBefore, time } = settings
    await perform(async () => {
      await reminders.save({ enabled, daysBefore, time })
      setMessage('Erinnerungseinstellungen gespeichert.')
    })
  }

  return (
    <section className="shell notice" aria-label="Betreuungserinnerungen">
      <button type="button" className="quiet" aria-expanded={open} onClick={() => setOpen(!open)}>
        Betreuungserinnerungen
      </button>
      {open && (
        <div className="signin-card">
          <p>Speichere deine Erinnerungszeit und aktiviere Benachrichtigungen auf jedem gewünschten Gerät.</p>
          {settings && (
            <form className="editor" onSubmit={save}>
              <label>
                <input type="checkbox" checked={settings.enabled}
                  onChange={(event) => setSettings({ ...settings, enabled: event.target.checked })} />
                Erinnerungen für meine Termine
              </label>
              <label>Tage vor dem Termin
                <select value={settings.daysBefore}
                  onChange={(event) => setSettings({ ...settings, daysBefore: Number(event.target.value) })}>
                  {Array.from({ length: 8 }, (_, day) => (
                    <option key={day} value={day}>{day === 0 ? 'Am selben Tag' : day}</option>
                  ))}
                </select>
              </label>
              <label>Uhrzeit (Schweiz)
                <input type="time" required value={settings.time}
                  onChange={(event) => setSettings({ ...settings, time: event.target.value })} />
              </label>
              <button type="submit" className="primary" disabled={busy}>Speichern</button>
            </form>
          )}
          {supported && settings ? (
            <div>
              <button type="button" className="quiet" disabled={busy} onClick={() => void perform(enableDevice)}>
                Benachrichtigungen aktivieren
              </button>
              {deviceEnabled && (
                <>
                  <button type="button" className="quiet" disabled={busy} onClick={() => void perform(async () => {
                    const subscription = await currentSubscription()
                    if (!subscription) throw new Error()
                    await reminders.test(subscription.endpoint)
                    setMessage('Testbenachrichtigung gesendet.')
                  })}>Testbenachrichtigung</button>
                  <button type="button" className="quiet" disabled={busy} onClick={() => void perform(async () => {
                    await removeReminderDevice()
                    setDeviceEnabled(false)
                  })}>Auf diesem Gerät deaktivieren</button>
                </>
              )}
            </div>
          ) : !supported && (
            <p>Auf iPhone und iPad: Füge Mia Kalender zum Home-Bildschirm hinzu und öffne es über das Symbol. Auf Android brauchst du einen Browser mit Benachrichtigungen.</p>
          )}
          {message && <p role="status">{message}</p>}
          {error && <p role="alert">{error}</p>}
        </div>
      )}
    </section>
  )
}
