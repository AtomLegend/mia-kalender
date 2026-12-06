import { execFileSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { expect, test } from '@playwright/test'
import { asDate, labelDate, moveDay, today } from '../src/calendar'

test('accepts an invitation, edits a weekly shift and adds an every-two-weeks shift', async ({
  page,
}) => {
  const invitation = process.env.MIA_E2E_INVITE
  if (!invitation)
    throw new Error('Set MIA_E2E_INVITE to a fresh one-time invitation.')
  await page.goto(invitation.trim())
  await page.getByRole('button', { name: 'Einladung annehmen' }).click()
  await expect(
    page.getByRole('heading', { name: 'Betreuung', exact: true }),
  ).toBeVisible()
  expect(new URL(page.url()).hash).toBe('')

  await page.goto(invitation.trim())
  await expect(
    page.getByText('Melde dich zuerst ab', { exact: false }),
  ).toBeVisible()
  expect(new URL(page.url()).hash).toBe('')
  await page.getByRole('button', { name: 'Zum Kalender' }).click()

  const nextDay = moveDay(today(), 1)
  await page.getByRole('button', { name: 'Betreuung eintragen' }).click()
  await page.getByLabel('Beginn').fill(nextDay + 'T09:00')
  await page.getByLabel('Ende').fill(nextDay + 'T12:00')
  await page.getByLabel('Test Oma').check()
  await page.getByRole('combobox', { name: 'Wiederholung' }).selectOption('1')
  await page.getByLabel('Notiz (optional)').fill('Abholen')
  await page.getByRole('button', { name: 'Speichern', exact: true }).click()
  await expect(page.getByText('Betreuung gespeichert.')).toBeVisible()

  const appointment = page
    .getByRole('button', { name: /Test Oma.*Abholen/ })
    .first()
  await appointment.click()
  await page.getByLabel('Test Opa').check()
  await page.getByLabel('Notiz (optional)').fill('Bücher mitbringen')
  await page.getByRole('button', { name: 'Speichern', exact: true }).click()
  await expect(page.getByText('Bücher mitbringen')).toHaveCount(1)
  await expect(page.getByText('Abholen').first()).toBeVisible()

  await page.getByRole('button', { name: 'Betreuung eintragen' }).click()
  await page.getByLabel('Beginn').fill(nextDay + 'T14:00')
  await page.getByLabel('Ende').fill(nextDay + 'T16:00')
  await page.getByLabel('Test Opa').check()
  await page.getByRole('combobox', { name: 'Wiederholung' }).selectOption('2')
  await expect(page.getByLabel('Wiederholen bis (optional)')).toBeVisible()
  await page.getByLabel('Notiz (optional)').fill('Alle zwei Wochen abholen')
  await page.getByRole('button', { name: 'Speichern', exact: true }).click()

  for (const [offset, count] of [[0, 1], [7, 0], [14, 1]] as const) {
    const heading = page.getByRole('heading', {
      name: labelDate.format(asDate(moveDay(nextDay, offset))),
      exact: true,
    })
    await expect(
      heading.locator('..').getByText('Alle zwei Wochen abholen', { exact: true }),
    ).toHaveCount(count)
  }

  await page.getByRole('button', { name: 'Monat', exact: true }).click()
  if (nextDay.slice(0, 7) !== today().slice(0, 7)) {
    await page.getByRole('button', { name: 'Nächster Zeitraum' }).click()
  }
  await page
    .getByRole('button', {
      name: labelDate.format(asDate(nextDay)) + ', Einträge: 2',
    })
    .click()
  await expect(page.getByText('Bücher mitbringen')).toBeVisible()
  await expect(page.getByText('Alle zwei Wochen', { exact: true })).toBeVisible()

  if (process.env.MIA_E2E_RESTART === 'true') {
    const repo = fileURLToPath(new URL('../../', import.meta.url))
    execFileSync('docker', ['compose', 'stop', 'app', 'db'], {
      cwd: repo,
      stdio: 'inherit',
    })
    execFileSync(
      'docker',
      ['compose', 'up', '-d', '--wait', '--wait-timeout', '120'],
      { cwd: repo, stdio: 'inherit' },
    )
  }
  await page.reload()
  await expect(page.getByText('Bücher mitbringen')).toBeVisible()
  await page.getByRole('button', { name: 'Abmelden' }).click()
  await expect(page.getByText('Zum Anmelden', { exact: false })).toBeVisible()
})
