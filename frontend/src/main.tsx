import { useEffect, useRef, useState, type FormEvent } from 'react'
import { createRoot } from 'react-dom/client'
import { AdminApp } from './admin'
import { InvitationScanner } from './invitation-scanner'
import { ReminderPreferences, removeReminderDevice } from './reminder-preferences'
import { VacationDialog } from './vacation-dialog'
import { useCalendarActivity } from './calendar-activity'
import * as api from './api'
import type {
  Member,
  Occurrence,
  Overlap,
  Schedule,
  Session,
  ShiftChange,
  ShiftInput,
  Vacation,
} from './api'
import {
  asDate,
  covers,
  labelDate,
  labelMonth,
  labelShort,
  monthGrid,
  moveDay,
  moveMonth,
  timeLabel,
  today,
} from './calendar'
import './styles.css'

function readInvitation() {
  const invitation = new URLSearchParams(location.hash.slice(1)).get('invite')
  if (invitation !== null)
    history.replaceState(null, '', location.pathname + location.search)
  return invitation
}

function names(ids: string[], caregivers: Member[]): string {
  return ids
    .map(
      (id) => caregivers.find((member) => member.id === id)?.displayName ?? id,
    )
    .join(', ')
}

function Brand() {
  return (
    <div className="brand">
      <span className="brand-icon" aria-hidden="true">
        ✳
      </span>
      <span>Mia Kalender</span>
    </div>
  )
}

function App() {
  const [account, setAccount] = useState<Session | null | undefined>()
  const [invitation, setInvitation] = useState(readInvitation)
  const [renewal, setRenewal] = useState<string | null>(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [attempt, setAttempt] = useState(0)
  const [now, setNow] = useState(Date.now)
  useCalendarActivity(account?.member.id, account?.expiresAt)

  useEffect(() => {
    const refresh = () => setNow(Date.now())
    const timer = window.setInterval(refresh, 60_000)
    window.addEventListener('focus', refresh)
    return () => {
      window.clearInterval(timer)
      window.removeEventListener('focus', refresh)
    }
  }, [])

  useEffect(() => {
    const receiveInvitation = () => {
      const next = readInvitation()
      if (next) {
        setError('')
        setInvitation(next)
      }
    }
    window.addEventListener('hashchange', receiveInvitation)
    return () => window.removeEventListener('hashchange', receiveInvitation)
  }, [])

  useEffect(() => {
    let active = true
    api
      .session()
      .then((value) => {
        if (active) setAccount(value)
      })
      .catch((reason) => {
        if (!active) return
        if (reason instanceof api.ApiError && reason.status === 401)
          setAccount(null)
        else setError('Der Kalender ist gerade nicht erreichbar.')
      })
    return () => {
      active = false
    }
  }, [attempt])

  async function authenticate() {
    if (!invitation) return
    setBusy(true)
    setError('')
    try {
      setAccount(await api.signIn(invitation))
      setInvitation(null)
    } catch (reason) {
      setError(
        reason instanceof api.ApiError && reason.status === 401
          ? 'Diese Einladung ist abgelaufen oder wurde bereits verwendet. Bitte frage nach einem neuen Link.'
          : 'Die Anmeldung war nicht möglich. Bitte versuche es erneut.',
      )
    } finally {
      setBusy(false)
    }
  }

  async function logout() {
    setBusy(true)
    setError('')
    try {
      if (account?.member.caregiver) await removeReminderDevice().catch(() => undefined)
      await api.signOut()
      setAccount(null)
      setRenewal(null)
    } catch {
      setError('Abmelden war gerade nicht möglich. Bitte versuche es erneut.')
    } finally {
      setBusy(false)
    }
  }

  async function confirmRenewal() {
    if (!renewal) return
    setBusy(true)
    setError('')
    try {
      setAccount(await api.renewSession(renewal))
      setRenewal(null)
    } catch (reason) {
      setError(
        reason instanceof api.ApiError && reason.status === 401
          ? 'Die Einladung ist nicht gültig oder gehört zu einem anderen Konto.'
          : 'Die Anmeldung konnte nicht erneuert werden. Bitte versuche es erneut.',
      )
    } finally {
      setBusy(false)
    }
  }

  return (
    <>
      <header className="top">
        <div className="shell navbar">
          <Brand />
          {account && (
            <div className="account">
              <span>{account.member.displayName}</span>
              <button className="quiet" onClick={logout} disabled={busy}>
                Abmelden
              </button>
            </div>
          )}
        </div>
      </header>
      {error && (
        <p className="shell global-error" role="alert">
          {error}
        </p>
      )}
      {account && !invitation ? (
        <>
          {(account.renewalWarning || now >= Date.parse(account.expiresAt) - 21 * 86_400_000) && (
            <section className="shell notice" aria-labelledby="renewal-heading">
              <h2 id="renewal-heading">Deine Anmeldung läuft bald ab</h2>
              <p>
                Gültig bis {new Intl.DateTimeFormat('de-CH', {
                  dateStyle: 'long', timeStyle: 'short', timeZone: 'Europe/Zurich',
                }).format(new Date(account.expiresAt))}. Bitte frage nach einem neuen Einladungs-QR-Code.
              </p>
              {renewal ? (
                <>
                  <button className="primary" disabled={busy} onClick={confirmRenewal}>
                    Anmeldung erneuern
                  </button>
                  <button className="quiet" disabled={busy} onClick={() => {
                    setError('')
                    setRenewal(null)
                  }}>Abbrechen</button>
                </>
              ) : (
                <InvitationScanner onInvitation={(token) => {
                  setError('')
                  setRenewal(token)
                }} />
              )}
            </section>
          )}
          {account.member.caregiver && <ReminderPreferences key={account.member.id} />}
          <Calendar account={account} expired={() => {
            setRenewal(null)
            setAccount(null)
          }} />
        </>
      ) : (
        <main className="shell sign-in">
          <div className="signin-card">
            <h1>
              {invitation
                ? 'Einladung zum Familienkalender'
                : 'Familienkalender'}
            </h1>
            {account === undefined ? (
              <>
                {error ? (
                  <button
                    className="primary"
                    onClick={() => {
                      setError('')
                      setAttempt(attempt + 1)
                    }}
                  >
                    Erneut versuchen
                  </button>
                ) : (
                  <p role="status">Kalender wird geladen …</p>
                )}
              </>
            ) : invitation ? (
              <>
                <p>
                  {account
                    ? 'Melde dich zuerst ab, um diese Einladung zu verwenden.'
                    : 'Öffne den Kalender auf diesem Gerät. Die Einladung kann einmal verwendet werden.'}
                </p>
                <button
                  className="primary"
                  disabled={busy}
                  onClick={account ? logout : authenticate}
                >
                  {account ? 'Abmelden' : 'Einladung annehmen'}
                </button>
                {account && (
                  <button className="quiet" onClick={() => setInvitation(null)}>
                    Zum Kalender
                  </button>
                )}
                {!account && (
                  <button
                    className="quiet"
                    disabled={busy}
                    onClick={() => {
                      setError('')
                      setInvitation(null)
                    }}
                  >
                    Andere Einladung verwenden
                  </button>
                )}
              </>
            ) : (
              <>
                <p>
                  Zum Anmelden öffne deinen persönlichen Einladungslink oder
                  scanne deinen QR-Code.
                </p>
                <InvitationScanner
                  onInvitation={(token) => {
                    setError('')
                    setInvitation(token)
                  }}
                />
              </>
            )}
          </div>
        </main>
      )}
    </>
  )
}

type EditorState = { day: string; shift?: Occurrence }

function Calendar({
  account,
  expired,
}: {
  account: Session
  expired: () => void
}) {
  const [mode, setMode] = useState<'agenda' | 'month'>('agenda')
  const [day, setDay] = useState(today)
  const [data, setData] = useState<Schedule>()
  const [problem, setProblem] = useState('')
  const [editor, setEditor] = useState<EditorState>()
  const [vacationEditor, setVacationEditor] = useState<{ day: string; vacation?: Vacation }>()
  const [version, setVersion] = useState(0)
  const [message, setMessage] = useState('')
  const days =
    mode === 'month'
      ? monthGrid(day)
      : Array.from({ length: 28 }, (_, i) => moveDay(day, i))
  const from = days[0] ?? day
  const until = moveDay(days.at(-1) ?? day, 1)
  const wanted = from + '/' + until + '/' + version
  const [loaded, setLoaded] = useState('')
  const ready = loaded === wanted && data
  const refresh = () => setVersion((current) => current + 1)

  useEffect(() => {
    const controller = new AbortController()
    setProblem('')
    api
      .schedule(from, until, controller.signal)
      .then((result) => {
        if (!controller.signal.aborted) {
          setData(result)
          setLoaded(wanted)
        }
      })
      .catch((reason) => {
        if (controller.signal.aborted) return
        if (reason instanceof api.ApiError && reason.status === 401) expired()
        else setProblem('Der Kalender konnte nicht geladen werden.')
      })
    return () => controller.abort()
  }, [from, until, wanted, expired])

  function navigate(by: number) {
    setDay(mode === 'agenda' ? moveDay(day, by * 28) : moveMonth(day, by))
  }

  function vacationsOn(date: string) {
    return (data?.vacations ?? []).filter((vacation) => vacation.fromDate <= date && vacation.toDate >= date)
  }

  function cards(date: string, slots: Occurrence[], vacations: Vacation[]) {
    return (
      <section className="day-group" key={date}>
        <h2>
          {labelDate.format(asDate(date))}
          {date === today() && <span className="today-label">Heute</span>}
        </h2>
        {slots.length === 0 && vacations.length === 0 ? (
          <p className="empty-day">Keine Betreuung eingetragen.</p>
        ) : (
          slots.map((shift) => (
            <button
              className="shift-card"
              key={shift.shiftId + shift.slot}
              onClick={() => setEditor({ day: date, shift })}
            >
              <span className="shift-time">{timeLabel(shift.details)}</span>
              <span className="shift-content">
                <strong>
                  {names(shift.details.caregiverIds, account.caregivers)}
                </strong>
                {shift.details.note && (
                  <span className="note">{shift.details.note}</span>
                )}
                {shift.intervalWeeks === 2 && (
                  <span className="note">Alle zwei Wochen</span>
                )}
              </span>
              {shift.weekly && (
                <span
                  className="repeat-icon"
                  aria-hidden={shift.intervalWeeks === 2}
                  aria-label={
                    shift.intervalWeeks === 2 ? undefined : 'Wöchentlich'
                  }
                  title={
                    shift.intervalWeeks === 2 ? 'Alle zwei Wochen' : 'Wöchentlich'
                  }
                >
                  ↻
                </span>
              )}
            </button>
          ))
        )}
        {vacations.map((vacation) => (
          <button
            className="shift-card vacation-card"
            key={vacation.id}
            onClick={() => setVacationEditor({ day: date, vacation })}
          >
            <span className="vacation-label">Ferien</span>
            <span className="shift-content">
              <strong>{vacation.title}</strong>
              <span>{names([vacation.caregiverId], account.caregivers)}</span>
            </span>
          </button>
        ))}
      </section>
    )
  }

  const agenda = days
    .map((date) => ({
      date,
      shifts: ready
        ? ready.occurrences.filter((shift) => covers(shift.details, date))
        : [],
      vacations: ready ? vacationsOn(date) : [],
    }))
    .filter((group) => group.shifts.length > 0 || group.vacations.length > 0)

  return (
    <main className="shell calendar">
      <div className="headline">
        <div>
          <h1>Betreuung</h1>
          <p>Euer gemeinsamer Familienkalender</p>
        </div>
        <div className="calendar-actions">
          <button className="primary" onClick={() => setEditor({ day })} disabled={!ready}>
            + Betreuung eintragen
          </button>
          {account.member.caregiver && (
            <button className="quiet vacation-label" onClick={() => setVacationEditor({ day })} disabled={!ready}>
              + Ferien eintragen
            </button>
          )}
        </div>
      </div>
      <div className="toolbar">
        <div className="segmented" role="group" aria-label="Ansicht">
          <button
            aria-pressed={mode === 'agenda'}
            onClick={() => setMode('agenda')}
          >
            Agenda
          </button>
          <button
            aria-pressed={mode === 'month'}
            onClick={() => setMode('month')}
          >
            Monat
          </button>
        </div>
        <div className="navigation">
          <button
            className="icon-button"
            aria-label="Vorheriger Zeitraum"
            onClick={() => navigate(-1)}
          >
            ‹
          </button>
          <span>
            {mode === 'month'
              ? labelMonth.format(asDate(day))
              : labelShort.format(asDate(from)) +
                ' – ' +
                labelShort.format(asDate(moveDay(until, -1)))}
          </span>
          <button
            className="icon-button"
            aria-label="Nächster Zeitraum"
            onClick={() => navigate(1)}
          >
            ›
          </button>
          <button className="quiet" onClick={() => setDay(today())}>
            Heute
          </button>
        </div>
      </div>
      {message && (
        <p className="notice" role="status">
          {message}
        </p>
      )}
      {problem ? (
        <p role="alert">
          {problem}{' '}
          <button className="quiet" onClick={refresh}>
            Erneut versuchen
          </button>
        </p>
      ) : !ready ? (
        <p className="muted" role="status">
          Kalender wird geladen …
        </p>
      ) : mode === 'month' ? (
        <>
          <div className="month-grid" aria-label="Monatskalender">
            {['Mo', 'Di', 'Mi', 'Do', 'Fr', 'Sa', 'So'].map((name) => (
              <span className="weekday" key={name}>
                {name}
              </span>
            ))}
            {days.map((date) => {
              const count = ready.occurrences.filter((shift) =>
                covers(shift.details, date),
              ).length
              const vacationCount = vacationsOn(date).length
              return (
                <button
                  key={date}
                  className={[
                    date.slice(0, 7) === day.slice(0, 7) ? '' : 'other-month',
                    vacationCount ? 'vacation-day' : '',
                  ].join(' ')}
                  aria-pressed={date === day}
                  onClick={() => setDay(date)}
                  aria-label={
                    labelDate.format(asDate(date)) +
                    (count ? ', Einträge: ' + count : '') +
                    (vacationCount ? ', Ferien: ' + vacationCount : '')
                  }
                >
                  {Number(date.slice(8, 10))}
                  {vacationCount > 0 && <span className="month-vacation-label">Ferien</span>}
                  {count > 0 && <span className="dot" aria-hidden="true" />}
                </button>
              )
            })}
          </div>
          {cards(
            day,
            ready.occurrences.filter((shift) => covers(shift.details, day)),
            vacationsOn(day),
          )}
        </>
      ) : agenda.length ? (
        agenda.map((group) => cards(group.date, group.shifts, group.vacations))
      ) : (
        <div className="empty">
          <h2>Keine Betreuung geplant</h2>
          <p>Für diesen Zeitraum gibt es noch keine Einträge.</p>
        </div>
      )}
      {editor && data && (
        <Editor
          state={editor}
          caregivers={account.caregivers}
          revision={data.revision}
          close={() => setEditor(undefined)}
          saved={(text) => {
            setEditor(undefined)
            setMessage(text)
            refresh()
          }}
          stale={() => {
            setEditor(undefined)
            setMessage(
              'Der Kalender wurde geändert. Bitte öffne den Eintrag erneut.',
            )
            refresh()
          }}
          expired={expired}
        />
      )}
      {vacationEditor && data && (
        <VacationDialog
          day={vacationEditor.day}
          vacation={vacationEditor.vacation}
          caregiver={vacationEditor.vacation
            ? names([vacationEditor.vacation.caregiverId], account.caregivers)
            : account.member.displayName}
          editable={account.member.caregiver && vacationEditor.vacation?.caregiverId === account.member.id}
          revision={data.revision}
          close={() => setVacationEditor(undefined)}
          saved={(text) => {
            setVacationEditor(undefined)
            setMessage(text)
            refresh()
          }}
          refresh={refresh}
          expired={expired}
        />
      )}
    </main>
  )
}

function Editor({
  state,
  caregivers,
  revision,
  close,
  saved,
  stale,
  expired,
}: {
  state: EditorState
  caregivers: Member[]
  revision: number
  close: () => void
  saved: (text: string) => void
  stale: () => void
  expired: () => void
}) {
  const previous = state.shift
  const [details, setDetails] = useState(
    previous
      ? {
          ...previous.details,
          start: previous.details.start.slice(0, 16),
          end: previous.details.end.slice(0, 16),
        }
      : {
          start: state.day + 'T09:00',
          end: state.day + 'T12:00',
          caregiverIds: [],
          note: '',
        },
  )
  const [intervalWeeks, setIntervalWeeks] = useState<0 | 1 | 2>(0)
  const recurring = previous?.weekly ?? (intervalWeeks !== 0)
  const [lastDate, setLastDate] = useState(previous?.lastDate ?? '')
  const [scope, setScope] = useState<'OCCURRENCE' | 'FUTURE'>('OCCURRENCE')
  const [conflict, setConflict] = useState<{
    payload: ShiftChange
    overlaps: Overlap[]
  }>()
  const [error, setError] = useState('')
  const [cancel, setCancel] = useState(false)
  const [busy, setBusy] = useState(false)
  const dialog = useRef<HTMLDialogElement>(null)

  useEffect(() => {
    dialog.current?.showModal()
  }, [])

  function payload(shift?: ShiftInput): ShiftChange {
    return {
      revision,
      shift,
      shiftId: previous?.shiftId,
      slot: previous?.slot,
      scope,
    }
  }

  async function submit(change: ShiftChange) {
    setBusy(true)
    setError('')
    try {
      await api.changeShift(change)
      saved(change.shift ? 'Betreuung gespeichert.' : 'Betreuung abgesagt.')
    } catch (reason) {
      if (reason instanceof api.ApiError && reason.overlaps.length) {
        setConflict({ payload: change, overlaps: reason.overlaps })
      } else if (
        reason instanceof api.ApiError &&
        (reason.status === 409 || reason.status === 404)
      ) {
        stale()
      } else if (reason instanceof api.ApiError && reason.status === 401) {
        expired()
      } else {
        setError(
          'Der Eintrag konnte nicht gespeichert werden. Prüfe die Angaben und versuche es erneut.',
        )
      }
    } finally {
      setBusy(false)
    }
  }

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!details.caregiverIds.length) {
      setError('Wähle mindestens eine Betreuungsperson.')
      return
    }
    if (details.end <= details.start) {
      setError('Das Ende muss nach dem Beginn liegen.')
      return
    }
    void submit(
      payload({
        details,
        weekly: recurring,
        intervalWeeks:
          !previous && intervalWeeks !== 0 ? intervalWeeks : undefined,
        lastDate: recurring && lastDate ? lastDate : null,
      }),
    )
  }

  const update = (key: 'start' | 'end' | 'note', value: string) =>
    setDetails({ ...details, [key]: value })

  return (
    <dialog
      ref={dialog}
      onCancel={(event) => {
        event.preventDefault()
        if (!busy) close()
      }}
      aria-labelledby="editor-heading"
    >
      <form onSubmit={save} className="editor">
        <div className="dialog-heading">
          <h2 id="editor-heading">
            {previous ? 'Betreuung bearbeiten' : 'Betreuung eintragen'}
          </h2>
          <button
            type="button"
            className="icon-button"
            aria-label="Schliessen"
            onClick={close}
            disabled={busy}
          >
            ×
          </button>
        </div>
        {previous?.weekly && (
          <label>
            Änderung gilt für
            <select
              value={scope}
              disabled={busy || !!conflict}
              onChange={(event) =>
                setScope(
                  event.target.value === 'FUTURE' ? 'FUTURE' : 'OCCURRENCE',
                )
              }
            >
              <option value="OCCURRENCE">Nur diesen Termin</option>
              <option value="FUTURE">Diesen und folgende Termine</option>
            </select>
          </label>
        )}
        {conflict ? (
          <section className="warning" aria-labelledby="conflict-heading">
            <h3 id="conflict-heading">Betreuung überschneidet sich</h3>
            <p>
              {recurring && (!previous || scope === 'FUTURE')
                ? 'Geprüft wurden die ersten 12 Wochen.'
                : 'Geprüft wurde der gewählte Zeitraum.'}
            </p>
            <ul>
              {conflict.overlaps.map((overlap, index) => (
                <li key={index}>
                  {names(overlap.caregiverIds, caregivers)} ·{' '}
                  {labelShort.format(asDate(overlap.startsAt.slice(0, 10)))}{' '}
                  {overlap.startsAt.slice(11, 16)} und{' '}
                  {overlap.otherStartsAt.slice(11, 16)}
                </li>
              ))}
            </ul>
            <button
              className="primary"
              type="button"
              disabled={busy}
              onClick={() =>
                void submit({ ...conflict.payload, confirmOverlap: true })
              }
            >
              Trotzdem speichern
            </button>
            <button
              type="button"
              className="quiet"
              disabled={busy}
              onClick={() => setConflict(undefined)}
            >
              Zurück
            </button>
          </section>
        ) : cancel ? (
          <div className="warning">
            <p>
              {scope === 'FUTURE'
                ? 'Diesen und alle folgenden Termine absagen?'
                : 'Diesen Termin absagen?'}
            </p>
            <button
              type="button"
              className="danger"
              disabled={busy}
              onClick={() => void submit(payload())}
            >
              Absage bestätigen
            </button>
            <button
              type="button"
              className="quiet"
              disabled={busy}
              onClick={() => setCancel(false)}
            >
              Zurück
            </button>
          </div>
        ) : (
          <>
            <div className="input-row">
              <label>
                Beginn
                <input
                  type="datetime-local"
                  value={details.start}
                  onChange={(event) => update('start', event.target.value)}
                  required
                />
              </label>
              <label>
                Ende
                <input
                  type="datetime-local"
                  value={details.end}
                  onChange={(event) => update('end', event.target.value)}
                  required
                />
              </label>
            </div>
            <fieldset>
              <legend>Wer übernimmt die Betreuung?</legend>
              <div className="caregivers">
                {caregivers.map((person) => (
                  <label key={person.id}>
                    <input
                      type="checkbox"
                      checked={details.caregiverIds.includes(person.id)}
                      onChange={(event) =>
                        setDetails({
                          ...details,
                          caregiverIds: event.target.checked
                            ? [...details.caregiverIds, person.id]
                            : details.caregiverIds.filter(
                                (id) => id !== person.id,
                              ),
                        })
                      }
                    />
                    {person.displayName}
                  </label>
                ))}
              </div>
            </fieldset>
            {!previous ? (
              <label>
                Wiederholung
                <select
                  value={intervalWeeks}
                  onChange={(event) => {
                    const value = event.target.value
                    setIntervalWeeks(value === '2' ? 2 : value === '1' ? 1 : 0)
                  }}
                >
                  <option value={0}>Einmalig</option>
                  <option value={1}>Wöchentlich</option>
                  <option value={2}>Alle zwei Wochen</option>
                </select>
              </label>
            ) : previous.weekly && (
              <p>
                Wiederholung:{' '}
                {previous.intervalWeeks === 2 ? 'Alle zwei Wochen' : 'Wöchentlich'}
              </p>
            )}
            {recurring && (!previous || scope === 'FUTURE') && (
              <label>
                Wiederholen bis (optional)
                <input
                  type="date"
                  min={details.start.slice(0, 10)}
                  value={lastDate}
                  onChange={(event) => setLastDate(event.target.value)}
                />
              </label>
            )}
            <label>
              Notiz (optional)
              <textarea
                maxLength={500}
                value={details.note}
                onChange={(event) => update('note', event.target.value)}
              />
            </label>
            <div className="actions">
              {previous && (
                <button
                  className="quiet danger-text"
                  type="button"
                  onClick={() => setCancel(true)}
                  disabled={busy}
                >
                  Betreuung absagen
                </button>
              )}
              <button className="primary" type="submit" disabled={busy}>
                Speichern
              </button>
            </div>
          </>
        )}
        {error && (
          <p role="alert" className="form-error">
            {error}
          </p>
        )}
      </form>
    </dialog>
  )
}

const adminPage = ['/admin', '/admin/'].includes(location.pathname)
createRoot(document.getElementById('root')!).render(
  adminPage ? <AdminApp /> : <App />,
)
