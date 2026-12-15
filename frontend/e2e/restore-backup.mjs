import { chromium, expect } from '@playwright/test'

const [origin, archive] = process.argv.slice(2)
const browser = await chromium.launch()
try {
  const page = await browser.newPage({ viewport: { width: 390, height: 844 } })
  await page.goto(origin + '/admin')
  await page.getByLabel('Benutzername').fill(process.env.MIA_BACKUP_TEST_USER)
  await page.getByLabel('Passwort', { exact: true }).fill(process.env.MIA_BACKUP_TEST_PASSWORD)
  await page.getByRole('button', { name: 'Anmelden', exact: true }).click()
  await page.getByRole('button', { name: 'Sicherung importieren' }).click()
  await page.getByLabel('Sicherungsdatei').setInputFiles(archive)
  await page.getByLabel('Administratorpasswort').fill(process.env.MIA_BACKUP_TEST_PASSWORD)
  await page.getByRole('checkbox', { name: /Familiendaten/ }).check()
  await page.getByRole('button', { name: 'Wiederherstellen', exact: true }).click()
  await expect(page.getByText(/Die Daten wurden wiederhergestellt/)).toBeVisible({ timeout: 90_000 })
} finally {
  await browser.close()
}
