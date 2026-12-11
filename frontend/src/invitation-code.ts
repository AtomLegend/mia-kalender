const productionOrigins = ['https://werhuetetmia.ch', 'https://www.werhuetetmia.ch']
const loopbackHosts = ['localhost', '127.0.0.1', '[::1]']

export function invitationTokenFromScan(
  text: string,
  pageOrigin: string,
): string | null {
  if (text.length > 256) return null

  const separator = '/#invite='
  const split = text.indexOf(separator)
  if (split === -1) return null
  const origin = text.slice(0, split)
  const token = text.slice(split + separator.length)
  if (token.length !== 43 || /[^A-Za-z0-9_-]/.test(token)) return null

  if (productionOrigins.includes(pageOrigin)) {
    return productionOrigins.includes(origin) ? token : null
  }
  if (origin !== pageOrigin) return null
  const page = new URL(pageOrigin)
  return (page.protocol === 'http:' || page.protocol === 'https:') &&
    loopbackHosts.includes(page.hostname)
    ? token
    : null
}
