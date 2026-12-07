import { describe, expect, it } from 'vitest'
import { isAnalysing, isSettled, needsPolling, pollDelayMs } from './poll'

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

describe('needsPolling', () => {
  it('keeps going until the track is processed', () => {
    expect(needsPolling({ status: 'uploaded', analysis_status: 'pending' })).toBe(true)
    expect(needsPolling({ status: 'processing', analysis_status: 'pending' })).toBe(true)
  })

  it('keeps going while a ready or published track is being analysed', () => {
    expect(isAnalysing({ status: 'ready', analysis_status: 'pending' })).toBe(true)
    expect(needsPolling({ status: 'ready', analysis_status: 'pending' })).toBe(true)
    expect(needsPolling({ status: 'published', analysis_status: 'pending' })).toBe(true)
  })

  it('stops once the analysis is done or failed, or the track will not play', () => {
    expect(needsPolling({ status: 'ready', analysis_status: 'done' })).toBe(false)
    expect(needsPolling({ status: 'published', analysis_status: 'failed' })).toBe(false)
    expect(needsPolling({ status: 'rejected', analysis_status: 'pending' })).toBe(false)
    expect(needsPolling({ status: 'held_for_review', analysis_status: 'pending' })).toBe(false)
    expect(isAnalysing({ status: 'failed', analysis_status: 'pending' })).toBe(false)
  })
})
