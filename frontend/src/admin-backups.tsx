import { useEffect, useState, type FormEvent } from 'react'
import { admin, ApiError } from './api'

function importError(error: unknown) {
  if (error instanceof ApiError) {
    if (error.status === 409)
      return 'Die Datenbank ist nicht leer oder eine Wiederherstellung läuft bereits.'
    if (error.status === 403) return 'Prüfe dein Administratorpasswort.'
    if (error.status === 429) return 'Zu viele Versuche. Warte 15 Minuten.'
    if (error.status === 413) return 'Die Sicherungsdatei ist zu gross.'
    if (error.status === 422)
      return 'Die Sicherungsdatei konnte nicht geprüft oder wiederhergestellt werden.'
  }
  return 'Die Wiederherstellung ist fehlgeschlagen. Versuche es erneut.'
}

export function AdminBackups({ onExpired }: { onExpired: () => void }) {
  const [backups, setBackups] =
    useState<Awaited<ReturnType<typeof admin.backups>>>()
  const [expanded, setExpanded] = useState(false)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')

  useEffect(() => {
    let active = true
    admin.backups().then(
      (result) => {
        if (active) setBackups(result)
      },
      () => {
        if (active) setError('Sicherungen konnten nicht geladen werden.')
      },
    )
    return () => {
      active = false
    }
  }, [])

  async function restore(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    const fields = new FormData(form)
    fields.set('confirmed', 'true')
    setBusy(true)
    setMessage('')
    setError('')
    try {
      await admin.importBackup(fields)
      form.reset()
      setExpanded(false)
      setMessage('Die Daten wurden wiederhergestellt. Lade die Konten neu.')
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) onExpired()
      else setError(importError(error))
    } finally {
      setBusy(false)
    }
  }

  if (!error && !backups?.dates.length && !backups?.restoreEnabled) return null

  return (
    <section className="shell admin-page" aria-labelledby="backup-heading">
      <div className="admin-card editor">
        <h2 id="backup-heading">Datenbanksicherungen</h2>
        {!!backups?.dates.length && (
          <ul>
            {backups.dates.map((date) => (
              <li key={date}>
                <a href={'/api/admin/backups/' + date} download>
                  Sicherung vom {date} herunterladen
                </a>
              </li>
            ))}
          </ul>
        )}
        {backups?.restoreEnabled && !expanded && !message && (
          <button
            className="primary"
            type="button"
            onClick={() => setExpanded(true)}
          >
            Sicherung importieren
          </button>
        )}
        {expanded && (
          <form className="editor" onSubmit={restore}>
            <label>
              Sicherungsdatei
              <input name="file" type="file" accept=".miab" required />
            </label>
            <label>
              Administratorpasswort
              <input
                name="password"
                type="password"
                autoComplete="current-password"
                maxLength={128}
                required
              />
            </label>
            <label className="inline">
              <input type="checkbox" required />
              Ich möchte die Familiendaten in diese leere Installation
              importieren.
            </label>
            <button className="primary" type="submit" disabled={busy}>
              {busy ? 'Wird wiederhergestellt …' : 'Wiederherstellen'}
            </button>
          </form>
        )}
        {message && <p role="status">{message}</p>}
        {error && <p role="alert">{error}</p>}
      </div>
    </section>
  )
}
