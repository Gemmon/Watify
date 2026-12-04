import { describe, expect, it } from 'vitest'
import { isSettled, pollDelayMs } from './poll'

describe('pollDelayMs', () => {
  it('backs off and stops at 5 seconds', () => {
    expect(pollDelayMs(0)).toBe(1000)
    expect(pollDelayMs(1)).toBe(1500)
    expect(pollDelayMs(2)).toBe(2250)
    expect(pollDelayMs(20)).toBe(5000)
  })
})

describe('isSettled', () => {
  it('waits through uploaded and processing only', () => {
    expect(isSettled('uploaded')).toBe(false)
    expect(isSettled('processing')).toBe(false)
    expect(isSettled('ready')).toBe(true)
    expect(isSettled('rejected')).toBe(true)
    expect(isSettled('held_for_review')).toBe(true)
  })
})
