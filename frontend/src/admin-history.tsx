import { useEffect, useState } from 'react'
import { admin, ApiError, type HistoryDelta, type HistoryEntry, type HistoryValue } from './api'

const clock = new Intl.DateTimeFormat('de-CH', {
  dateStyle: 'medium', timeStyle: 'short', timeZone: 'Europe/Zurich',
})
const localClock = new Intl.DateTimeFormat('de-CH', {
  dateStyle: 'medium', timeStyle: 'short', timeZone: 'UTC',
})
const localDate = new Intl.DateTimeFormat('de-CH', {
  dateStyle: 'medium', timeZone: 'UTC',
})
const fields: Record<string, string> = {
  start: 'Beginn', end: 'Ende', caregivers: 'Betreuungspersonen', note: 'Notiz',
  interval: 'Wiederholung', lastDate: 'Letzter Termin', title: 'Titel',
  caregiver: 'Betreuungsperson', fromDate: 'Von', toDate: 'Bis', form: 'Terminart',
}
const repeat: Record<string, string> = { '0': 'Einmalig', '1': 'Wöchentlich', '2': 'Alle zwei Wochen' }
const form: Record<string, string> = { override: 'Abweichender Termin', standalone: 'Einzeltermin', series: 'Serientermin' }
const actions = { added: 'Hinzugefügt', edited: 'Geändert', deleted: 'Gelöscht' }
const scopes = { event: '', occurrence: 'Einzelner Termin', future: 'Dieser und folgende Termine' }

function dateLabel(value: string) {
  return localDate.format(new Date(value + 'T00:00:00Z'))
}

function valueLabel(field: string, value: HistoryValue | undefined) {
  if (Array.isArray(value)) return value.join(', ')
  if (!value) return '–'
  if (field === 'interval') return repeat[value] ?? value
  if (field === 'form') return form[value] ?? value
  if (['lastDate', 'fromDate', 'toDate'].includes(field)) return dateLabel(value)
  if (field === 'start' || field === 'end') return localClock.format(new Date(value + 'Z'))
  return value
}

function sameValue(left: HistoryValue | undefined, right: HistoryValue | undefined) {
  if (Array.isArray(left) && Array.isArray(right)) {
    return left.length === right.length && left.every((value, index) => value === right[index])
  }
  return left === right
}

function Changes({ delta }: { delta: HistoryDelta }) {
  const entries = Object.keys(fields).filter(
    (field) => !sameValue(delta.before?.[field], delta.after?.[field]),
  )
  if (entries.length === 0) return null
  if (delta.before === null || delta.after === null) {
    return (
      <dl className="history-values">
        {entries.map((field) => (
          <div key={field}>
            <dt>{fields[field]}</dt>
            <dd>{valueLabel(field, (delta.before ?? delta.after)?.[field])}</dd>
          </div>
        ))}
      </dl>
    )
  }
  return (
    <table className="history-diff">
      <thead><tr><th scope="col">Feld</th><th scope="col">Vorher</th><th scope="col">Nachher</th></tr></thead>
      <tbody>
        {entries.map((field) => (
          <tr key={field}>
            <th scope="row">{fields[field]}</th>
            <td>{valueLabel(field, delta.before?.[field])}</td>
            <td>{valueLabel(field, delta.after?.[field])}</td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}

function HistoryDetails({ id, onExpired }: { id: string; onExpired: () => void }) {
  const [detail, setDetail] = useState<Awaited<ReturnType<typeof admin.historyDetails>>>()
  const [error, setError] = useState(false)
  useEffect(() => {
    const lifetime = new AbortController()
    admin.historyDetails(id, lifetime.signal).then(setDetail).catch((reason) => {
      if (lifetime.signal.aborted) return
      if (reason instanceof ApiError && reason.status === 401) onExpired()
      else setError(true)
    })
    return () => lifetime.abort()
  }, [id, onExpired])
  if (error) return <p role="alert">Die Änderung konnte nicht geladen werden.</p>
  if (!detail) return <p role="status">Änderung wird geladen …</p>
  const current = detail.event.after
  const identification = current?.title ? ['title', 'caregiver', 'fromDate', 'toDate'] : ['start', 'end', 'caregivers']
  return (
    <>
      {detail.event.before && current && (
        <p>{identification.map((field) => valueLabel(field, current[field])).join(' · ')}</p>
      )}
      <Changes delta={detail.event} />
      {detail.related.length > 0 && (
        <>
          <h3>Betroffene Termine</h3>
          {detail.related.map((delta) => (
            <section key={delta.slot}>
              {delta.slot && <h4>{dateLabel(delta.slot)}</h4>}
              <Changes delta={delta} />
            </section>
          ))}
        </>
      )}
    </>
  )
}

export function AdminHistory({ onExpired }: { onExpired: () => void }) {
  const [entries, setEntries] = useState<HistoryEntry[]>([])
  const [next, setNext] = useState<string | null>(null)
  const [expanded, setExpanded] = useState<string>()
  const [request, setRequest] = useState<{ before?: string }>({})
  const [busy, setBusy] = useState(true)
  const [error, setError] = useState(false)
  useEffect(() => {
    const lifetime = new AbortController()
    const { before } = request
    admin.history(before, lifetime.signal).then((page) => {
      if (lifetime.signal.aborted) return
      setEntries((current) => before ? [...current, ...page.entries] : page.entries)
      setNext(page.next)
      setBusy(false)
    }).catch((reason) => {
      if (lifetime.signal.aborted) return
      if (reason instanceof ApiError && reason.status === 401) onExpired()
      else setError(true)
      setBusy(false)
    })
    return () => lifetime.abort()
  }, [request, onExpired])

  function load(before?: string) {
    setBusy(true)
    setError(false)
    setRequest({ before })
  }

  return (
    <main className="shell calendar admin-page">
      <div className="headline">
        <h1>Kalenderverlauf</h1>
        <button className="quiet" type="button" disabled={busy} onClick={() => load()}>
          Aktualisieren
        </button>
      </div>
      {busy && entries.length === 0 && <p role="status">Verlauf wird geladen …</p>}
      {error && <p role="alert">Der Kalenderverlauf konnte nicht geladen werden.</p>}
      {!busy && !error && entries.length === 0 && <p>Es gibt noch keine aufgezeichneten Änderungen.</p>}
      {entries.map((entry) => (
        <article className="admin-card history-entry" key={entry.id}>
          <h2>{entry.eventType === 'shift' ? 'Betreuung' : 'Ferien'} vom {dateLabel(entry.eventDate)}</h2>
          <p>
            <strong>{actions[entry.action]}</strong> · {entry.actorName} ({entry.actorId}) ·{' '}
            <time dateTime={entry.changedAt}>{clock.format(new Date(entry.changedAt))}</time>
          </p>
          {scopes[entry.scope] && <p>{scopes[entry.scope]}</p>}
          <button type="button" className="quiet" aria-expanded={expanded === entry.id}
            onClick={() => setExpanded(expanded === entry.id ? undefined : entry.id)}>
            {expanded === entry.id ? 'Details ausblenden' : 'Details anzeigen'}
          </button>
          {expanded === entry.id && <HistoryDetails id={entry.id} onExpired={onExpired} />}
        </article>
      ))}
      {next && <button className="quiet" type="button" disabled={busy} onClick={() => load(next)}>
        Ältere Änderungen laden
      </button>}
    </main>
  )
}
