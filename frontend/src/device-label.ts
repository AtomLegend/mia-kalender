const galaxyModels: Record<string, string> = {
  'SM-S931': 'Samsung Galaxy S25',
  'SM-S936': 'Samsung Galaxy S25+',
  'SM-S938': 'Samsung Galaxy S25 Ultra',
}

export function deviceLabel(model: string | undefined, userAgent: string) {
  const supplied = model?.trim()
  if (supplied && /^[\p{L}\p{N}][\p{L}\p{N} ._+()/-]{0,79}$/u.test(supplied)) {
    return galaxyModels[supplied.toUpperCase().slice(0, 7)] ?? supplied
  }
  if (/iPhone/i.test(userAgent)) return 'iPhone'
  if (/iPad/i.test(userAgent)) return 'iPad'
  if (/Android/i.test(userAgent)) return 'Android'
  if (/CrOS/i.test(userAgent)) return 'ChromeOS'
  if (/Windows/i.test(userAgent)) return 'Windows'
  if (/Macintosh/i.test(userAgent)) return 'Mac'
  if (/Linux/i.test(userAgent)) return 'Linux'
  return undefined
}
