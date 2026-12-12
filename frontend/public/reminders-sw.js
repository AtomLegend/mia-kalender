const messages = {
  reminder: 'Du hast bald einen Betreuungstermin.',
  change: 'Ein Betreuungstermin wurde geändert.',
  test: 'Benachrichtigungen funktionieren auf diesem Gerät.',
}

self.addEventListener('push', (event) => {
  let payload
  try {
    payload = event.data?.json()
  } catch {
    return
  }
  if (!payload || !Object.hasOwn(messages, payload.kind)) return
  const tag = typeof payload.tag === 'string' && /^[A-Za-z0-9_-]{1,32}$/.test(payload.tag)
    ? payload.tag
    : 'mia-reminder'
  event.waitUntil(self.registration.showNotification('Mia Kalender', {
    body: messages[payload.kind],
    icon: '/calendar-icon-192.png',
    tag,
    renotify: payload.kind === 'change',
  }))
})

self.addEventListener('notificationclick', (event) => {
  event.notification.close()
  const home = new URL('/', self.location.origin).href
  event.waitUntil((async () => {
    const windows = await self.clients.matchAll({ type: 'window', includeUncontrolled: true })
    const calendar = windows.find((client) => client.url === home)
    if (calendar) await calendar.focus()
    else await self.clients.openWindow(home)
  })())
})
