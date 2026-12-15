import type { Details } from './calendar'

export interface Member {
  id: string
  displayName: string
  caregiver: boolean
}
export interface Session {
  member: Member
  caregivers: Member[]
  expiresAt: string
  renewalWarning: boolean
}
export interface Occurrence {
  shiftId: string
  slot: string
  details: Details
  weekly: boolean
  intervalWeeks: 1 | 2
  lastDate: string | null
}
export interface Schedule {
  revision: number
  occurrences: Occurrence[]
  vacations: Vacation[]
}
export interface VacationInput {
  title: string
  fromDate: string
  toDate: string
}
export interface Vacation extends VacationInput {
  id: string
  caregiverId: string
}
export interface VacationChange {
  revision: number
  id?: string
  vacation?: VacationInput
  confirmation?: string
}
export interface VacationOverlap {
  confirmation: string
  conflicts: { startsAt: string; endsAt: string }[]
  hasMore: boolean
}
export interface ShiftInput {
  details: Details
  weekly: boolean
  intervalWeeks?: 1 | 2
  lastDate: string | null
}
export interface ShiftChange {
  revision: number
  shift?: ShiftInput
  shiftId?: string
  slot?: string
  scope?: 'OCCURRENCE' | 'FUTURE'
  confirmOverlap?: boolean
}
export interface Overlap {
  startsAt: string
  otherStartsAt: string
  caregiverIds: string[]
}

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly overlaps: Overlap[] = [],
    readonly vacationOverlap?: VacationOverlap,
    readonly currentRevision?: number,
  ) {
    super('Request failed (' + status + ')')
  }
}

async function json<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(path, { ...init, cache: 'no-store' })
  if (!response.ok) {
    const problem = await response.json().catch(() => null)
    throw new ApiError(
      response.status,
      problem?.code === 'overlap' ? problem.overlaps : [],
      problem?.code === 'vacation-overlap' ? problem : undefined,
      problem?.code === 'vacation-calendar-changed' ? problem.revision : undefined,
    )
  }
  return response.status === 204 ? (undefined as T) : response.json()
}

async function post<T>(
  path: string,
  payload?: unknown,
  csrfPath = '/api/auth/csrf',
  signal?: AbortSignal,
): Promise<T> {
  const csrf = await json<{ header: string; token: string }>(csrfPath, { signal })
  return json<T>(path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', [csrf.header]: csrf.token },
    body: payload === undefined ? undefined : JSON.stringify(payload),
    signal,
  })
}

export const session = () => json<Session>('/api/auth/session')
export const reportActivity = (deviceLabel: string | undefined, signal: AbortSignal) =>
  post<void>('/api/auth/activity', { deviceLabel }, '/api/auth/csrf', signal)
export const signIn = (token: string) =>
  post<Session>('/api/auth/invite', { token })
export const signOut = () => post<void>('/api/auth/logout')
export const renewSession = (token: string) =>
  post<Session>('/api/auth/renew', { token })

export interface ReminderSettings {
  enabled: boolean
  daysBefore: number
  time: string
  publicKey: string
}

export const reminders = {
  settings: () => json<ReminderSettings>('/api/reminders'),
  save: (settings: Omit<ReminderSettings, 'publicKey'>) =>
    post<void>('/api/reminders/settings', settings),
  subscribe: (device: PushSubscriptionJSON) =>
    post<void>('/api/reminders/devices', device),
  remove: (endpoint: string) => post<void>('/api/reminders/devices/remove', { endpoint }),
  test: (endpoint: string) => post<void>('/api/reminders/test', { endpoint }),
}
export const schedule = (from: string, until: string, signal: AbortSignal) =>
  json<Schedule>('/api/schedule?' + new URLSearchParams({ from, until }), {
    signal,
  })
export const changeShift = (change: ShiftChange) =>
  post<{ revision: number }>('/api/schedule/changes', change)
export const changeVacation = (change: VacationChange) =>
  post<{ revision: number }>('/api/schedule/vacations', change)

export interface AdminMember {
  id: string
  displayName: string
  caregiver: boolean
  lastSeen: string | null
  sessions: {
    deviceLabel: string | null
    lastSeen: string | null
    expiresAt: string
  }[]
}

export interface HistoryEntry {
  id: string
  changedAt: string
  actorId: string
  actorName: string
  eventType: 'shift' | 'vacation'
  action: 'added' | 'edited' | 'deleted'
  scope: 'event' | 'occurrence' | 'future'
  eventDate: string
}

export type HistoryValue = string | string[] | null

export interface HistoryDelta {
  before: Record<string, HistoryValue> | null
  after: Record<string, HistoryValue> | null
  slot?: string
}

export interface AdminMemberList {
  serverNow: string
  members: AdminMember[]
}

export interface AdminInvitation {
  accountId: string
  url: string
  expiresAt: string
  qrRows: string[]
}

const adminPost = <T>(path: string, body?: unknown) =>
  post<T>('/api/admin' + path, body, '/api/admin/csrf')

export const admin = {
  session: () => json<{ username: string }>('/api/admin/session'),
  login: (username: string, password: string) =>
    adminPost<{ username: string }>('/login', { username, password }),
  logout: () => adminPost<void>('/logout'),
  members: () => json<AdminMemberList>('/api/admin/members'),
  history: (before?: string, signal?: AbortSignal) =>
    json<{ entries: HistoryEntry[]; next: string | null }>(
      '/api/admin/history' + (before ? '?before=' + encodeURIComponent(before) : ''),
      { signal },
    ),
  historyDetails: (id: string, signal?: AbortSignal) =>
    json<{ event: HistoryDelta; related: HistoryDelta[] }>(
      '/api/admin/history/' + encodeURIComponent(id),
      { signal },
    ),
  backups: () =>
    json<{ dates: string[]; restoreEnabled: boolean }>('/api/admin/backups'),
  importBackup: async (form: FormData) => {
    const csrf = await json<{ header: string; token: string }>('/api/admin/csrf')
    return json<void>('/api/admin/backups/import', {
      method: 'POST',
      headers: { [csrf.header]: csrf.token },
      body: form,
    })
  },
  create: (member: Pick<AdminMember, 'id' | 'displayName' | 'caregiver'>) =>
    adminPost<AdminInvitation>('/members', member),
  invite: (id: string) =>
    adminPost<AdminInvitation>(
      '/members/' + encodeURIComponent(id) + '/invitations',
    ),
  revoke: (id: string) =>
    adminPost<void>('/members/' + encodeURIComponent(id) + '/revoke'),
}
