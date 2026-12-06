export const zone = 'Europe/Zurich'
const local = new Intl.DateTimeFormat('en-CA', {
  timeZone: zone,
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
})
export const labelDate = new Intl.DateTimeFormat('de-CH', {
  timeZone: 'UTC',
  weekday: 'long',
  day: 'numeric',
  month: 'long',
})
export const labelShort = new Intl.DateTimeFormat('de-CH', {
  timeZone: 'UTC',
  day: 'numeric',
  month: 'short',
})
export const labelMonth = new Intl.DateTimeFormat('de-CH', {
  timeZone: 'UTC',
  month: 'long',
  year: 'numeric',
})

export function today(): string {
  const parts = Object.fromEntries(
    local.formatToParts(new Date()).map(({ type, value }) => [type, value]),
  )
  return parts.year + '-' + parts.month + '-' + parts.day
}

export function asDate(day: string): Date {
  return new Date(day + 'T00:00:00Z')
}

export function moveDay(day: string, by: number): string {
  const date = asDate(day)
  date.setUTCDate(date.getUTCDate() + by)
  return date.toISOString().slice(0, 10)
}

export function moveMonth(day: string, by: number): string {
  const date = asDate(day.slice(0, 7) + '-01')
  date.setUTCMonth(date.getUTCMonth() + by)
  return date.toISOString().slice(0, 10)
}

export function monthGrid(day: string): string[] {
  const first = moveMonth(day, 0)
  const start = moveDay(first, -((asDate(first).getUTCDay() + 6) % 7))
  return Array.from({ length: 42 }, (_, index) => moveDay(start, index))
}

export interface Details {
  start: string
  end: string
  caregiverIds: string[]
  note: string
}

export function covers(details: Details, day: string): boolean {
  return (
    details.start < moveDay(day, 1) + 'T00:00' &&
    details.end > day + 'T00:00:00'
  )
}

export function timeLabel(details: Details): string {
  const start = details.start.slice(11, 16)
  const end = details.end.slice(11, 16)
  if (details.start.slice(0, 10) === details.end.slice(0, 10))
    return start + ' – ' + end
  return (
    labelShort.format(asDate(details.start.slice(0, 10))) +
    ' ' +
    start +
    ' – ' +
    labelShort.format(asDate(details.end.slice(0, 10))) +
    ' ' +
    end
  )
}
