import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react'
import {
  admin,
  ApiError,
  type AdminInvitation,
  type AdminMemberList,
} from './api'
import './admin.css'
import { AdminBackups } from './admin-backups'
import { AdminHistory } from './admin-history'

const timestamp = new Intl.DateTimeFormat('de-CH', {
  dateStyle: 'medium',
  timeStyle: 'short',
  timeZone: 'Europe/Zurich',
})
const emptyMember = { id: '', displayName: '', caregiver: false }

function remaining(expiry: string, now: number) {
  const minutes = Math.max(0, Math.ceil((Date.parse(expiry) - now) / 60_000))
  const days = Math.floor(minutes / (24 * 60))
  const hours = Math.floor((minutes % (24 * 60)) / 60)
  if (days) return days + ' T. ' + hours + ' Std.'
  return hours ? hours + ' Std. ' + (minutes % 60) + ' Min.' : minutes + ' Min.'
}

function requestError(error: unknown) {
  if (error instanceof ApiError) {
    if (error.status === 409) return 'Diese Konto-ID ist bereits vergeben.'
    if (error.status === 429)
      return 'Zu viele Anmeldeversuche. Versuche es in 15 Minuten erneut.'
    if (error.status === 400)
      return 'Prüfe deine Eingaben und versuche es erneut.'
  }
  return 'Die Anfrage konnte nicht abgeschlossen werden. Versuche es erneut.'
}

export function AdminApp() {
  const [username, setUsername] = useState<string | null | undefined>()
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [attempt, setAttempt] = useState(0)
  const [showHistory, setShowHistory] = useState(false)

  useEffect(() => {
    let active = true
    admin
      .session()
      .then((session) => {
        if (active) setUsername(session.username)
      })
      .catch((error) => {
        if (!active) return
        if (error instanceof ApiError && error.status === 401) setUsername(null)
        else setError('Die Verwaltung ist gerade nicht erreichbar.')
      })
    return () => {
      active = false
    }
  }, [attempt])

  async function login(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    const fields = new FormData(form)
    setBusy(true)
    setError('')
    try {
      const session = await admin.login(
        String(fields.get('username') ?? ''),
        String(fields.get('password') ?? ''),
      )
      setUsername(session.username)
    } catch (failure) {
      setError(
        failure instanceof ApiError && failure.status === 401
          ? 'Benutzername oder Passwort ungültig.'
          : requestError(failure),
      )
    } finally {
      form.reset()
      setBusy(false)
    }
  }

  async function logout() {
    setBusy(true)
    setError('')
    try {
      await admin.logout()
      setUsername(null)
    } catch (failure) {
      if (failure instanceof ApiError && failure.status === 401)
        setUsername(null)
      else setError(requestError(failure))
    } finally {
      setBusy(false)
    }
  }

  const expired = useCallback(() => {
    setShowHistory(false)
    setUsername(null)
    setError('Deine Admin-Sitzung ist abgelaufen. Melde dich erneut an.')
  }, [])

  return (
    <>
      <header className="top">
        <div className="shell navbar">
          <a className="brand admin-home" href="/">
            Mia Kalender
          </a>
          {username && (
            <div className="account">
              <span>{username}</span>
              <button
                className="quiet"
                type="button"
                onClick={logout}
                disabled={busy}
              >
                Admin abmelden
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
      {username ? (
        <>
          <nav className="shell admin-section-nav" aria-label="Verwaltung">
            <button type="button" className="quiet" aria-pressed={!showHistory} onClick={() => setShowHistory(false)}>
              Familienkonten
            </button>
            <button type="button" className="quiet" aria-pressed={showHistory} onClick={() => setShowHistory(true)}>
              Kalenderverlauf
            </button>
          </nav>
          {showHistory ? <AdminHistory onExpired={expired} /> : (
            <>
              <MemberManagement onExpired={expired} />
              <AdminBackups onExpired={expired} />
            </>
          )}
        </>
      ) : (
        <main className="shell sign-in">
          <section className="signin-card">
            <h1>Verwaltung</h1>
            {username === null ? (
              <form className="editor admin-login" onSubmit={login}>
                <label>
                  Benutzername
                  <input
                    name="username"
                    autoComplete="username"
                    required
                    maxLength={40}
                  />
                </label>
                <label>
                  Passwort
                  <input
                    name="password"
                    type="password"
                    autoComplete="current-password"
                    required
                    maxLength={128}
                  />
                </label>
                <button className="primary" type="submit" disabled={busy}>
                  Anmelden
                </button>
              </form>
            ) : error ? (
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
              <p role="status">Verwaltung wird geladen …</p>
            )}
          </section>
        </main>
      )}
    </>
  )
}

function MemberManagement({ onExpired }: { onExpired: () => void }) {
  const [list, setList] = useState<AdminMemberList>()
  const [clientOffset, setClientOffset] = useState(0)
  const [clientTime, setClientTime] = useState(Date.now)
  const [newMember, setNewMember] = useState(emptyMember)
  const [expanded, setExpanded] = useState(false)
  const [invitation, setInvitation] = useState<AdminInvitation>()
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [busy, setBusy] = useState(false)
  const expireRef = useRef(onExpired)
  expireRef.current = onExpired

  function failed(reason: unknown) {
    if (reason instanceof ApiError && reason.status === 401) expireRef.current()
    else setError(requestError(reason))
  }

  async function refresh() {
    const result = await admin.members()
    const receivedAt = Date.now()
    setList(result)
    setClientTime(receivedAt)
    setClientOffset(Date.parse(result.serverNow) - receivedAt)
  }

  useEffect(() => {
    void refresh().catch(failed)
    const timer = window.setInterval(() => setClientTime(Date.now()), 30_000)
    return () => window.clearInterval(timer)
  }, [])

  async function run(action: () => Promise<void>) {
    setBusy(true)
    setError('')
    setNotice('')
    try {
      await action()
    } catch (reason) {
      failed(reason)
    } finally {
      setBusy(false)
    }
  }

  function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    void run(async () => {
      const created = await admin.create(newMember)
      setNewMember(emptyMember)
      setExpanded(false)
      setInvitation(created)
      await refresh()
    })
  }

  return (
    <main className="shell calendar admin-page">
      <div className="headline">
        <h1>Familienkonten</h1>
        <button
          className="primary"
          type="button"
          onClick={() => setExpanded(!expanded)}
          aria-expanded={expanded}
          aria-controls="create-family-account"
          disabled={busy}
        >
          {expanded ? 'Formular schliessen' : 'Neues Konto'}
        </button>
      </div>
      {expanded && (
        <form
          id="create-family-account"
          className="admin-card editor"
          onSubmit={create}
        >
          <h2>Konto erstellen und einladen</h2>
          <label>
            Anzeigename
            <input
              value={newMember.displayName}
              maxLength={80}
              required
              onChange={(event) =>
                setNewMember({ ...newMember, displayName: event.target.value })
              }
            />
          </label>
          <label>
            Konto-ID
            <input
              value={newMember.id}
              maxLength={40}
              pattern={'[a-z0-9][a-z0-9\\-]{0,39}'}
              required
              onChange={(event) =>
                setNewMember({ ...newMember, id: event.target.value })
              }
            />
          </label>
          <label className="inline">
            <input
              type="checkbox"
              checked={newMember.caregiver}
              onChange={(event) =>
                setNewMember({ ...newMember, caregiver: event.target.checked })
              }
            />
            Kann für Betreuung eingeteilt werden
          </label>
          <button className="primary" type="submit" disabled={busy}>
            Konto erstellen und einladen
          </button>
        </form>
      )}
      {error && (
        <p className="global-error" role="alert">
          {error}
        </p>
      )}
      {notice && (
        <p className="notice" role="status">
          {notice}
        </p>
      )}
      <div className="toolbar">
        <h2>Konten und aktive Sitzungen</h2>
        <button
          className="quiet"
          type="button"
          onClick={() => void run(refresh)}
          disabled={busy}
        >
          Aktualisieren
        </button>
      </div>
      {!list && !error && <p role="status">Konten werden geladen …</p>}
      {list?.members.length === 0 && <p>Es gibt noch keine Familienkonten.</p>}
      <div className="admin-members">
        {list?.members.map((member) => {
          const now = clientTime + clientOffset
          const active = member.sessions.filter(
            (session) => Date.parse(session.expiresAt) > now,
          )
          return (
            <article
              className="admin-card admin-member"
              key={member.id}
              aria-labelledby={'member-' + member.id}
            >
              <header>
                <h3 id={'member-' + member.id}>{member.displayName}</h3>
                <span>{member.id}</span>
              </header>
              <dl>
                <div>
                  <dt>Kalender</dt>
                  <dd>Ansehen und bearbeiten</dd>
                </div>
                <div>
                  <dt>Betreuung</dt>
                  <dd>
                    {member.caregiver ? 'Einteilbar' : 'Nicht einteilbar'}
                  </dd>
                </div>
                <div>
                  <dt>Zuletzt im Kalender</dt>
                  <dd>{member.lastSeen ? (
                    <time dateTime={member.lastSeen}>{timestamp.format(new Date(member.lastSeen))}</time>
                  ) : 'Noch nicht erfasst'}</dd>
                </div>
              </dl>
              <h4>Aktive Sitzungen</h4>
              {active.length ? (
                <ul>
                  {active.map((session, index) => (
                    <li key={session.expiresAt + index}>
                      <strong>{session.deviceLabel ?? 'Unbekanntes Gerät'}</strong>
                      <div>Zuletzt im Kalender: {session.lastSeen ? (
                        <time dateTime={session.lastSeen}>{timestamp.format(new Date(session.lastSeen))}</time>
                      ) : 'Noch nicht erfasst'}</div>
                      <div>Gültig bis <time dateTime={session.expiresAt}>
                        {timestamp.format(new Date(session.expiresAt))}
                      </time>{' '}· noch {remaining(session.expiresAt, now)}</div>
                    </li>
                  ))}
                </ul>
              ) : (
                <p>Keine aktiven Sitzungen</p>
              )}
              <div className="admin-member-actions">
                <button
                  className="primary"
                  type="button"
                  disabled={busy}
                  onClick={() =>
                    void run(async () => {
                      setInvitation(await admin.invite(member.id))
                    })
                  }
                >
                  Neue Einladung
                </button>
                <button
                  className="quiet danger-text"
                  type="button"
                  disabled={busy}
                  onClick={() => {
                    if (
                      window.confirm(
                        'Alle Sitzungen und offenen Einladungen für ' +
                          member.displayName +
                          ' widerrufen?',
                      )
                    ) {
                      void run(async () => {
                        await admin.revoke(member.id)
                        setNotice('Zugriff widerrufen.')
                        await refresh()
                      })
                    }
                  }}
                >
                  Zugriff widerrufen
                </button>
              </div>
            </article>
          )
        })}
      </div>
      {invitation && (
        <InvitationDialog
          invitation={invitation}
          close={() => setInvitation(undefined)}
        />
      )}
    </main>
  )
}

function InvitationDialog({
  invitation,
  close,
}: {
  invitation: AdminInvitation
  close: () => void
}) {
  const modal = useRef<HTMLDialogElement>(null)
  const [copyState, setCopyState] = useState('')
  const qrPath = invitation.qrRows
    .map((row, y) =>
      Array.from(row, (cell, x) =>
        cell === '1' ? `M${x} ${y}h1v1h-1z` : '',
      ).join(''),
    )
    .join('')

  useEffect(() => {
    modal.current?.showModal()
  }, [])

  async function copy() {
    try {
      await navigator.clipboard.writeText(invitation.url)
      setCopyState('Link kopiert.')
    } catch {
      setCopyState('Markiere den Link, um ihn zu kopieren.')
    }
  }

  return (
    <dialog
      ref={modal}
      onCancel={(event) => {
        event.preventDefault()
        close()
      }}
      aria-labelledby="invitation-title"
    >
      <div className="editor">
        <div className="dialog-heading">
          <h2 id="invitation-title">Einladung für {invitation.accountId}</h2>
          <button
            className="icon-button"
            type="button"
            aria-label="Schliessen"
            onClick={close}
          >
            ×
          </button>
        </div>
        <svg
          className="admin-qr"
          role="img"
          aria-label="Einladungs-QR-Code"
          viewBox={`0 0 ${invitation.qrRows[0]?.length ?? 1} ${invitation.qrRows.length}`}
          shapeRendering="crispEdges"
        >
          <rect width="100%" height="100%" fill="white" />
          <path d={qrPath} fill="black" />
        </svg>
        <p>
          Gültig bis {timestamp.format(new Date(invitation.expiresAt))}. Einmal
          verwendbar.
        </p>
        <label>
          Einladungslink
          <input
            readOnly
            value={invitation.url}
            onFocus={(event) => event.target.select()}
          />
        </label>
        <button className="primary" type="button" onClick={copy}>
          Link kopieren
        </button>
        {copyState && <p role="status">{copyState}</p>}
      </div>
    </dialog>
  )
}
