import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import { covers, monthGrid, moveDay, moveMonth, timeLabel } from './calendar.ts'

describe('family calendar dates', () => {
  it('moves across leap days and starts the grid on a Monday', () => {
    assert.equal(moveDay('2028-02-28', 1), '2028-02-29')
    assert.equal(moveMonth('2026-12-31', 1), '2027-01-01')
    assert.equal(monthGrid('2026-12-31')[0], '2026-11-30')
  })

  it('shows overnight shifts on both affected days but excludes an exact midnight end', () => {
    const details = {
      start: '2026-12-03T23:00',
      end: '2026-12-05T00:00',
      caregiverIds: ['oma'],
      note: '',
    }
    assert.equal(covers(details, '2026-12-03'), true)
    assert.equal(covers(details, '2026-12-04'), true)
    assert.equal(covers(details, '2026-12-05'), false)
    assert.match(timeLabel(details), /23:00/)
  })
})
