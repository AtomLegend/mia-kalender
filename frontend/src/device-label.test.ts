import { strict as assert } from 'node:assert'
import { test } from 'node:test'
import { deviceLabel } from './device-label.ts'

test('uses a reliable reported device model and normalizes known Galaxy model codes', () => {
  assert.equal(deviceLabel('SM-S931B', 'Android'), 'Samsung Galaxy S25')
  assert.equal(deviceLabel('SM-S936U', 'Android'), 'Samsung Galaxy S25+')
  assert.equal(deviceLabel('Pixel 9', 'Android'), 'Pixel 9')
})

test('keeps a broad device label when a model is unavailable or unsuitable', () => {
  assert.equal(deviceLabel('', 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0)'), 'iPhone')
  assert.equal(deviceLabel('<script>', 'Android'), 'Android')
  assert.equal(deviceLabel(undefined, 'Unrecognized agent'), undefined)
})
