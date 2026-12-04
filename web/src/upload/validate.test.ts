import { describe, expect, it } from 'vitest'
import { checkAudioFile, checkCoverFile, MAX_AUDIO_BYTES } from './validate'

describe('checkAudioFile', () => {
  it('accepts audio within the limit', () => {
    expect(checkAudioFile({ type: 'audio/mpeg', size: 1000 })).toBeNull()
    expect(checkAudioFile({ type: 'application/ogg', size: 1000 })).toBeNull()
  })
  it('refuses other types, empty files and files over 200 MB', () => {
    expect(checkAudioFile({ type: 'image/png', size: 1000 })).toMatch(/audio file/)
    expect(checkAudioFile({ type: '', size: 1000 })).toMatch(/audio file/)
    expect(checkAudioFile({ type: 'audio/wav', size: 0 })).toMatch(/empty/)
    expect(checkAudioFile({ type: 'audio/wav', size: MAX_AUDIO_BYTES + 1 })).toMatch(/200 MB/)
  })
})

describe('checkCoverFile', () => {
  it('accepts JPEG, PNG and WebP up to 10 MB', () => {
    expect(checkCoverFile({ type: 'image/png', size: 1000 })).toBeNull()
    expect(checkCoverFile({ type: 'image/gif', size: 1000 })).toMatch(/JPEG, PNG or WebP/)
    expect(checkCoverFile({ type: 'image/jpeg', size: 11 * 1024 * 1024 })).toMatch(/10 MB/)
  })
})
