import { expect, test } from '@playwright/test'
import type { Locator } from '@playwright/test'

async function qrFrame(dialog: Locator) {
  const qr = dialog.getByRole('img', { name: 'Einladungs-QR-Code' })
  const path = await qr.locator('path').getAttribute('d')
  const size = Number((await qr.getAttribute('viewBox'))?.split(' ')[2])
  if (!path || !size) throw new Error('Expected the admin invitation QR code')
  return { path, size }
}

test('camera denial keeps direct invitation sign-in available', async ({ page }) => {
  await page.addInitScript(() => {
    navigator.mediaDevices.getUserMedia = async () => {
      throw new DOMException('Permission denied', 'NotAllowedError')
    }
  })
  await page.goto('/')
  await page.getByRole('button', { name: 'QR-Code scannen' }).click()
  await expect(page.getByRole('alert')).toContainText('Einladungslink')
  await expect(page.getByRole('button', { name: 'QR-Code scannen' })).toBeVisible()
})

test('scanner stops a camera granted after cancellation', async ({ page }) => {
  await page.addInitScript(() => {
    let resolveCamera: (stream: MediaStream) => void
    navigator.mediaDevices.getUserMedia = () =>
      new Promise((resolve) => { resolveCamera = resolve })
    document.addEventListener('test-grant-camera', () => {
      const stream = document.createElement('canvas').captureStream()
      resolveCamera(stream)
      document.addEventListener('test-check-camera', () => {
        document.body.dataset.cameraState = stream.getVideoTracks()[0]?.readyState
      })
    })
  })
  await page.goto('/')
  await page.getByRole('button', { name: 'QR-Code scannen' }).focus()
  await page.keyboard.press('Enter')
  await expect(page.getByRole('status')).toHaveText('Kamera wird geöffnet …')
  await page.keyboard.press('Enter')
  await expect(page.getByRole('button', { name: 'QR-Code scannen' })).toBeFocused()
  await page.evaluate(() => document.dispatchEvent(new Event('test-grant-camera')))
  await expect.poll(() => page.evaluate(() => {
    document.dispatchEvent(new Event('test-check-camera'))
    return document.body.dataset.cameraState
  })).toBe('ended')
})

test('scanner rejects another origin and redeems a real QR only after confirmation', async ({
  page,
  browser,
  baseURL,
}) => {
  const password = process.env.MIA_E2E_ADMIN_PASSWORD
  test.skip(!password, 'Set MIA_E2E_ADMIN_PASSWORD on an isolated test stack.')
  await page.goto('/admin')
  await page.getByLabel('Benutzername').fill('test-owner')
  await page.getByLabel('Passwort').fill(password!)
  await page.getByRole('button', { name: 'Anmelden', exact: true }).click()
  await page.getByRole('button', { name: 'Neues Konto' }).click()
  await page.getByLabel('Anzeigename').fill('Scanner Betreuung')
  await page.getByLabel('Konto-ID').fill('scanner-e2e-carer')
  await page.getByLabel('Kann für Betreuung eingeteilt werden').check()
  await page.getByRole('button', { name: 'Konto erstellen und einladen' }).click()
  const dialog = page.getByRole('dialog')
  const originalFrame = await qrFrame(dialog)
  await dialog.getByRole('button', { name: 'Schliessen' }).click()
  const expectedOrigin = new URL(baseURL!).origin
  const other = new URL(expectedOrigin)
  other.hostname = other.hostname === 'localhost' ? '127.0.0.1' : 'localhost'
  const context = await browser.newContext()
  try {
    await context.addInitScript((initialFrame) => {
      let qr = initialFrame
      document.addEventListener('test-camera-frame', (event) => {
        qr = (event as CustomEvent<typeof initialFrame>).detail
      })
      navigator.mediaDevices.getUserMedia = async (constraints) => {
        if (constraints?.audio !== false) throw new Error('Requested audio')
        const canvas = document.createElement('canvas')
        const scale = 8
        canvas.width = canvas.height = (qr.size + 8) * scale
        const drawing = canvas.getContext('2d')!
        const frame = new Path2D(qr.path)
        const stream = canvas.captureStream(12)
        const track = stream.getVideoTracks()[0]
        function draw() {
          if (track?.readyState !== 'live') {
            document.body.dataset.cameraState = 'ended'
            return
          }
          drawing.setTransform(1, 0, 0, 1, 0, 0)
          drawing.fillStyle = 'white'
          drawing.fillRect(0, 0, canvas.width, canvas.height)
          drawing.setTransform(scale, 0, 0, scale, 4 * scale, 4 * scale)
          drawing.fillStyle = 'black'
          drawing.fill(frame)
          window.setTimeout(draw, 90)
        }
        draw()
        return stream
      }
    }, originalFrame)
    const family = await context.newPage()
    const requests: string[] = []
    const origins = new Set<string>()
    family.on('request', (request) => {
      const url = new URL(request.url())
      origins.add(url.origin)
      if (request.method() === 'POST') requests.push(url.pathname)
    })
    await family.goto(other.origin)
    await family.getByRole('button', { name: 'QR-Code scannen' }).click()
    await expect(family.getByRole('status')).toContainText('kein Mia-Kalender-Einladungscode')
    await expect(family).toHaveURL(other.origin + '/')
    expect(requests).toEqual([])
    expect([...origins]).toEqual([other.origin])
    await family.evaluate(() => {
      Object.defineProperty(document, 'hidden', { value: true })
      document.dispatchEvent(new Event('visibilitychange'))
    })
    await expect(family.locator('body')).toHaveAttribute('data-camera-state', 'ended')

    await family.goto(expectedOrigin)
    await family.getByRole('button', { name: 'QR-Code scannen' }).click()
    const accept = family.getByRole('button', { name: 'Einladung annehmen' })
    await expect(accept).toBeVisible()
    await expect(family).toHaveURL(expectedOrigin + '/')
    expect(requests).toEqual([])
    await expect(family.locator('body')).toHaveAttribute('data-camera-state', 'ended')
    await accept.click()
    await expect(family.getByRole('heading', { name: 'Betreuung', exact: true })).toBeVisible()

    expect(requests).toEqual(['/api/auth/invite'])

    await family.getByRole('button', { name: 'Abmelden' }).click()
    await family.getByRole('button', { name: 'QR-Code scannen' }).click()
    await accept.click()
    await expect(family.getByRole('alert')).toContainText('bereits verwendet')
    await family.getByRole('button', { name: 'Andere Einladung verwenden' }).click()
    await expect(family.getByRole('button', { name: 'QR-Code scannen' })).toBeVisible()

    const member = page.getByRole('article', { name: 'Scanner Betreuung' })
    await member.getByRole('button', { name: 'Neue Einladung' }).click()
    await family.evaluate((frame) => {
      document.dispatchEvent(new CustomEvent('test-camera-frame', { detail: frame }))
    }, await qrFrame(dialog))
    await family.getByRole('button', { name: 'QR-Code scannen' }).click()
    await accept.click()
    await expect(family.getByRole('heading', { name: 'Betreuung', exact: true })).toBeVisible()

    const reminders = family.getByRole('region', { name: 'Betreuungserinnerungen' })
    await reminders.getByRole('button', { name: 'Betreuungserinnerungen' }).click()
    await reminders.getByLabel('Erinnerungen für meine Termine').check()
    await reminders.getByLabel('Tage vor dem Termin').selectOption('2')
    await reminders.getByLabel('Uhrzeit (Schweiz)').fill('09:30')
    await reminders.getByRole('button', { name: 'Speichern' }).click()
    await expect(reminders.getByRole('status')).toHaveText('Erinnerungseinstellungen gespeichert.')

    // Exercise the UI with the server's warning flag. The backend test ages an actual session.
    await family.route('**/api/auth/session', async (route) => {
      const response = await route.fetch()
      await route.fulfill({ response, json: { ...(await response.json()), renewalWarning: true } })
    }, { times: 1 })
    await family.reload()
    const expiry = family.getByRole('region', { name: 'Deine Anmeldung läuft bald ab' })
    await expect(expiry).toBeVisible()
    await reminders.getByRole('button', { name: 'Betreuungserinnerungen' }).click()
    await expect(reminders.getByLabel('Tage vor dem Termin')).toHaveValue('2')
    await expect(reminders.getByLabel('Uhrzeit (Schweiz)')).toHaveValue('09:30')

    await dialog.getByRole('button', { name: 'Schliessen' }).click()
    await member.getByRole('button', { name: 'Neue Einladung' }).click()
    await family.evaluate((frame) => {
      document.dispatchEvent(new CustomEvent('test-camera-frame', { detail: frame }))
    }, await qrFrame(dialog))
    await expiry.getByRole('button', { name: 'QR-Code scannen' }).click()
    const renew = expiry.getByRole('button', { name: 'Anmeldung erneuern' })
    await expect(renew).toBeVisible()
    expect(requests).not.toContain('/api/auth/renew')
    await renew.click()
    await expect(expiry).toHaveCount(0)
    expect(requests.filter((path) => path === '/api/auth/renew')).toHaveLength(1)
  } finally {
    await context.close()
  }
})
