import { expect, test } from '@playwright/test'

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

  const familyContext = await browser.newContext()
  try {
    const family = await familyContext.newPage()
    await family.goto(link)
    await family.getByRole('button', { name: 'Einladung annehmen' }).click()
    await expect(
      family.getByRole('heading', { name: 'Betreuung', exact: true }),
    ).toBeVisible()

    const member = page.getByRole('article', { name: 'Test Betreuung' })
    await expect(member.getByText('Ansehen und bearbeiten')).toBeVisible()
    await expect(member.getByText('Einteilbar', { exact: true })).toBeVisible()
    await page.getByRole('button', { name: 'Aktualisieren' }).click()
    await expect(member.locator('time')).toHaveCount(1)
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
    await family.reload()
    await expect(
      family.getByText('Zum Anmelden', { exact: false }),
    ).toBeVisible()
  } finally {
    await familyContext.close()
  }
})
