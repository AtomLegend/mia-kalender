import assert from 'node:assert/strict'
import test from 'node:test'
import { invitationTokenFromScan } from './invitation-code.ts'

const bare = 'https://werhuetetmia.ch'
const www = 'https://www.werhuetetmia.ch'
const token = 'aB0_-'.repeat(8) + 'Ab0'
const invite = `/#invite=${token}`

test('accepts both production invitation origins and the matching local origin', () => {
  for (const page of [www, bare]) {
    for (const origin of [www, bare]) {
      assert.equal(invitationTokenFromScan(origin + invite, page), token)
    }
  }
  for (const local of ['http://localhost:8080', 'http://127.0.0.1:8080', 'http://[::1]:8080']) {
    assert.equal(invitationTokenFromScan(local + invite, local), token)
    assert.equal(invitationTokenFromScan(www + invite, local), null)
  }
})

test('rejects noncanonical URLs and tokens instead of interpreting their contents', () => {
  const rejected = [
    `http://www.werhuetetmia.ch${invite}`,
    `${www}.example.invalid${invite}`,
    `${www}:443${invite}`,
    `https://user@www.werhuetetmia.ch${invite}`,
    `javascript:${invite}`,
    `<p>${www}${invite}</p>`,
    `${www}/extra${invite}`,
    `${www}/?q=x#invite=${token}`,
    www + invite + '&invite=' + token,
    www + invite + '\n',
    ' ' + www + invite,
    www + invite.replace('aB0', '%61B0'),
    www + invite.slice(0, -1),
    www + invite + 'a'.repeat(300),
  ]
  for (const text of rejected) assert.equal(invitationTokenFromScan(text, www), null)
  assert.equal(invitationTokenFromScan('https://preview.example' + invite, 'https://preview.example'), null)
})
