import { useEffect, useRef, useState, type FormEvent } from 'react'
import { ApiError, changeVacation, type Vacation, type VacationChange, type VacationOverlap } from './api'
import { asDate } from './calendar'

const dateFormat = new Intl.DateTimeFormat('de-CH', { dateStyle: 'long', timeZone: 'UTC' })

interface VacationDialogProps {
  vacation?: Vacation
  day: string
  caregiver: string
  editable: boolean
  revision: number
  close: () => void
  saved: (message: string) => void
  refresh: () => void
  expired: () => void
}

export function VacationDialog({
  vacation, day, caregiver, editable, revision, close, saved, refresh, expired,
}: VacationDialogProps) {
  const [editing, setEditing] = useState(!vacation)
  const [title, setTitle] = useState(vacation?.title ?? '')
  const [fromDate, setFromDate] = useState(vacation?.fromDate ?? day)
  const [toDate, setToDate] = useState(vacation?.toDate ?? day)
  const [checkedRevision, setCheckedRevision] = useState(revision)
  const [warning, setWarning] = useState<VacationOverlap>()
  const [confirmDelete, setConfirmDelete] = useState(false)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const modal = useRef<HTMLDialogElement>(null)
  const warningMessage = useRef<HTMLDivElement>(null)

  useEffect(() => modal.current?.showModal(), [])
  useEffect(() => {
    if (warning) warningMessage.current?.focus()
  }, [warning])

  async function submit(change: VacationChange) {
    setBusy(true)
    setError('')
    try {
      await changeVacation(change)
      saved(change.vacation ? 'Ferien gespeichert.' : 'Ferien gelöscht.')
    } catch (reason) {
      if (reason instanceof ApiError && reason.vacationOverlap) {
        setWarning(reason.vacationOverlap)
      } else if (reason instanceof ApiError && reason.currentRevision !== undefined) {
        if (vacation) {
          saved('Der Kalender wurde geändert. Bitte öffne die Ferien erneut.')
        } else {
          setCheckedRevision(reason.currentRevision)
          setWarning(undefined)
          setError('Der Kalender wurde geändert. Prüfe die Angaben und versuche es erneut.')
          refresh()
        }
      } else if (reason instanceof ApiError && reason.status === 401) {
        expired()
      } else if (reason instanceof ApiError && reason.status === 404) {
        saved('Dieser Eintrag ist nicht mehr vorhanden.')
      } else {
        setError('Die Ferien konnten nicht gespeichert werden. Prüfe die Angaben und versuche es erneut.')
      }
    } finally {
      setBusy(false)
    }
  }

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!title.trim() || fromDate > toDate) {
      setError('Gib einen Titel ein und prüfe das Start- und Enddatum.')
      return
    }
    void submit({
      revision: checkedRevision,
      id: vacation?.id,
      vacation: { title: title.trim(), fromDate, toDate },
      confirmation: warning?.confirmation,
    })
  }

  return (
    <dialog ref={modal} className="vacation-dialog" aria-labelledby="vacation-heading"
      onCancel={(event) => { event.preventDefault(); if (!busy) close() }}>
      <div className="editor">
        <div className="dialog-heading">
          <div>
            <span className="vacation-label">Ferien</span>
            <h2 id="vacation-heading">{editing ? (vacation ? 'Ferien bearbeiten' : 'Ferien eintragen') : vacation?.title}</h2>
          </div>
          <button type="button" className="icon-button" aria-label="Schliessen"
            onClick={close} disabled={busy}>×</button>
        </div>
        <p>{caregiver}</p>
        {editing ? (
          <form className="vacation-form" onSubmit={save}>
            <fieldset disabled={busy || Boolean(warning)}>
              <label>Titel<input required maxLength={120} value={title}
                onChange={(event) => setTitle(event.target.value)} /></label>
              <div className="vacation-dates">
                <label>Von<input type="date" required value={fromDate} onChange={(event) => {
                  setFromDate(event.target.value)
                  if (event.target.value > toDate) setToDate(event.target.value)
                }} /></label>
                <label>Bis<input type="date" required min={fromDate} value={toDate}
                  onChange={(event) => setToDate(event.target.value)} /></label>
              </div>
            </fieldset>
            {warning && (
              <div className="vacation-warning" role="alert" ref={warningMessage} tabIndex={-1}>
                <strong>Betreuung während der Ferien</strong>
                <p>Diese Betreuungen sind dir während der Ferien zugeteilt.</p>
                <ul>
                  {warning.conflicts.map(({ startsAt, endsAt }, index) => (
                    <li key={index}>
                      {dateFormat.format(asDate(startsAt.slice(0, 10)))}{' '}{startsAt.slice(11, 16)} –{' '}
                      {endsAt.slice(0, 10) !== startsAt.slice(0, 10) &&
                        dateFormat.format(asDate(endsAt.slice(0, 10))) + ' '}
                      {endsAt.slice(11, 16)}
                    </li>
                  ))}
                </ul>
                {warning.hasMore && <p>Weitere Betreuungen überschneiden sich mit diesen Ferien.</p>}
              </div>
            )}
            <div className="actions">
              <button type="button" className="quiet" disabled={busy}
                onClick={() => { if (warning) setWarning(undefined); else close() }}>
                {warning ? 'Zurück' : 'Abbrechen'}
              </button>
              <button type="submit" className="primary" disabled={busy}>
                {warning ? 'Trotzdem speichern' : 'Ferien speichern'}
              </button>
            </div>
          </form>
        ) : vacation && (
          <>
            <p>{dateFormat.format(asDate(vacation.fromDate))}
              {vacation.fromDate !== vacation.toDate && ' – ' + dateFormat.format(asDate(vacation.toDate))}
            </p>
            {editable && (
              <div className="actions">
                {confirmDelete ? (
                  <>
                    <button className="quiet" disabled={busy} onClick={() => setConfirmDelete(false)}>Abbrechen</button>
                    <button className="primary" disabled={busy}
                      onClick={() => void submit({ id: vacation.id, revision: checkedRevision })}>Ferien endgültig löschen</button>
                  </>
                ) : (
                  <>
                    <button className="quiet" onClick={() => setConfirmDelete(true)}>Ferien löschen</button>
                    <button className="primary" onClick={() => setEditing(true)}>Bearbeiten</button>
                  </>
                )}
              </div>
            )}
          </>
        )}
        {error && <p role="alert" className="form-error">{error}</p>}
      </div>
    </dialog>
  )
}
