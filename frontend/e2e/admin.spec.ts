import { devices, expect, test } from '@playwright/test'
import { asDate, labelDate, today } from '../src/calendar'

test('admin creates and replaces an invitation, sees the family session and revokes it', async ({
  page,
  browser,
}) => {
  const password = process.env.MIA_E2E_ADMIN_PASSWORD
  test.skip(!password, 'Set MIA_E2E_ADMIN_PASSWORD on an isolated test stack.')

  await page.goto('/admin')
  await page.getByLabel('Benutzername').fill('test-owner')
  await page.getByLabel('Passwort').fill(password!)
  await page.getByRole('button', { name: 'Anmelden', exact: true }).click()
  await expect(
    page.getByRole('heading', { name: 'Familienkonten' }),
  ).toBeVisible()

  await page.getByRole('button', { name: 'Neues Konto' }).click()
  await page.getByLabel('Anzeigename').fill('Test Betreuung')
  await page.getByLabel('Konto-ID').fill('admin-e2e-carer')
  await page.getByLabel('Kann für Betreuung eingeteilt werden').check()
  await page
    .getByRole('button', { name: 'Konto erstellen und einladen' })
    .click()

  const invitation = page.getByRole('dialog')
  await expect(
    invitation.getByRole('img', { name: 'Einladungs-QR-Code' }),
  ).toBeVisible()
  const link = await invitation.getByLabel('Einladungslink').inputValue()
  await invitation.getByRole('button', { name: 'Schliessen' }).click()

  const familyContext = await browser.newContext(devices['Pixel 7'])
  try {
    const family = await familyContext.newPage()
    await family.addInitScript(() => Object.defineProperty(navigator, 'userAgentData', {
      configurable: true, value: { getHighEntropyValues: async () => ({ model: 'SM-S931B' }) },
    }))
    await family.goto(link)
    await family.getByRole('button', { name: 'Einladung annehmen' }).click()
    await expect(
      family.getByRole('heading', { name: 'Betreuung', exact: true }),
    ).toBeVisible()

    await family.getByRole('button', { name: 'Betreuung eintragen' }).click()
    await family.getByLabel('Test Betreuung').check()
    await family.getByRole('button', { name: 'Speichern', exact: true }).click()
    await expect(family.getByText('Betreuung gespeichert.')).toBeVisible()

    await family.getByRole('button', { name: 'Ferien eintragen' }).click()
    const vacation = family.getByRole('dialog', { name: 'Ferien eintragen' })
    await vacation.getByLabel('Titel').fill('Auszeit am See')
    await vacation.getByRole('button', { name: 'Ferien speichern' }).click()
    await expect(vacation.getByRole('alert')).toContainText('Betreuung während der Ferien')
    await vacation.getByRole('button', { name: 'Trotzdem speichern' }).click()
    await expect(family.getByText('Ferien gespeichert.')).toBeVisible()
    const entry = family.getByRole('button', { name: /Ferien Auszeit am See/ })
    await expect(entry).toHaveCSS('background-color', 'rgb(255, 242, 242)')
    await family.getByRole('button', { name: 'Monat', exact: true }).click()
    const day = family.getByRole('button', { name: labelDate.format(asDate(today())) + ', Einträge: 1, Ferien: 1' })
    await expect(day.getByText('Ferien')).toBeVisible()
    await day.click()
    await entry.click()
    const vacationDetails = family.getByRole('dialog', { name: 'Auszeit am See' })
    await expect(vacationDetails).toHaveCSS('background-color', 'rgb(255, 242, 242)')
    await expect(vacationDetails.getByText('Test Betreuung', { exact: true })).toBeVisible()
    await vacationDetails.getByRole('button', { name: 'Bearbeiten' }).click()
    await family.getByLabel('Titel').fill('Auszeit in den Bergen')
    await family.getByRole('button', { name: 'Ferien speichern' }).click()
    await family.getByRole('button', { name: 'Trotzdem speichern' }).click()
    await expect(family.getByRole('button', { name: /Ferien Auszeit in den Bergen/ })).toBeVisible()

    const member = page.getByRole('article', { name: 'Test Betreuung' })
    await expect(member.getByText('Ansehen und bearbeiten')).toBeVisible()
    await expect(member.getByText('Einteilbar', { exact: true })).toBeVisible()
    await page.getByRole('button', { name: 'Aktualisieren' }).click()
    await expect(member.getByText('Samsung Galaxy S25')).toBeVisible()
    await expect(member.locator('time')).toHaveCount(3)

    await page.getByRole('button', { name: 'Kalenderverlauf' }).click()
    const change = page.locator('article.history-entry').filter({ hasText: 'Geändert' }).first()
    await expect(change.getByText(/Test Betreuung \(admin-e2e-carer\)/)).toBeVisible()
    await change.getByRole('button', { name: 'Details anzeigen' }).click()
    const title = change.getByRole('row', { name: /Titel/ })
    await expect(title.getByRole('cell', { name: 'Auszeit am See' })).toBeVisible()
    await expect(title.getByRole('cell', { name: 'Auszeit in den Bergen' })).toBeVisible()
    await page.getByRole('button', { name: 'Familienkonten' }).click()
    await member.getByRole('button', { name: 'Neue Einladung' }).click()
    await expect(invitation.getByLabel('Einladungslink')).not.toHaveValue(link)
    await invitation.getByRole('button', { name: 'Schliessen' }).click()

    await family.reload()
    await expect(
      family.getByRole('heading', { name: 'Betreuung', exact: true }),
    ).toBeVisible()
    page.once('dialog', (confirmation) => confirmation.accept())
    await member.getByRole('button', { name: 'Zugriff widerrufen' }).click()
    await expect(member.getByText('Keine aktiven Sitzungen')).toBeVisible()
    await expect(member.locator('time')).toHaveCount(1)
    await family.reload()
    await expect(
      family.getByText('Zum Anmelden', { exact: false }),
    ).toBeVisible()
  } finally {
    await familyContext.close()
  }
})
