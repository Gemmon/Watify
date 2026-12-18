import { describe, expect, it } from 'vitest'
import { readPcm, readSamples } from './pcm'

function writeTag(view: DataView, offset: number, tag: string) {
  for (let i = 0; i < tag.length; i++) view.setUint8(offset + i, tag.charCodeAt(i))
}

function extensibleWave() {
  const view = new DataView(new ArrayBuffer(84))
  writeTag(view, 0, 'RIFF')
  view.setUint32(4, view.byteLength - 8, true)
  writeTag(view, 8, 'WAVEfmt ')
  view.setUint32(16, 40, true)
  view.setUint16(20, 0xfffe, true)
  view.setUint16(22, 2, true)
  view.setUint32(24, 192_000, true)
  view.setUint16(32, 8, true)
  view.setUint16(34, 32, true)
  view.setUint16(36, 22, true)
  view.setUint16(38, 24, true)
  view.setUint32(40, 3, true)
  new Uint8Array(view.buffer, 44, 16).set([
    1, 0, 0, 0, 0, 0, 16, 0, 128, 0, 0, 170, 0, 56, 155, 113,
  ])
  writeTag(view, 60, 'data')
  view.setUint32(64, 16, true)
  view.setInt32(68, -0x80000000, true)
  view.setInt32(72, 0x7fffff00, true)
  view.setInt32(76, -0x100, true)
  view.setInt32(80, 0x100, true)
  return view
}

function aiff() {
  const view = new DataView(new ArrayBuffer(66))
  writeTag(view, 0, 'FORM')
  view.setUint32(4, view.byteLength - 8)
  writeTag(view, 8, 'AIFFCOMM')
  view.setUint32(16, 18)
  view.setUint16(20, 1)
  view.setUint32(22, 3)
  view.setUint16(26, 24)
  view.setUint16(28, 16383 + 17)
  view.setUint32(30, 0xbb800000) // 192,000 Hz
  writeTag(view, 38, 'SSND')
  view.setUint32(42, 19)
  view.setUint32(46, 2) // Offset after the 8-byte sound-data header.
  new Uint8Array(view.buffer, 56, 9).set([0x80, 0, 0, 0x7f, 0xff, 0xff, 0xff, 0xff, 0xff])
  return view
}

describe('PCM input', () => {
  it('reads left-aligned 24-bit PCM from an extensible stereo WAVE', async () => {
    const view = extensibleWave()
    const pcm = await readPcm(new Blob([view.buffer]))
    expect(pcm).toEqual({
      channels: 2,
      bits: 24,
      sampleBytes: 4,
      sampleRate: 192_000,
      frames: 2,
      offset: 68,
      littleEndian: true,
    })
    if (!pcm) throw new Error('Expected PCM input')
    const left = new Int32Array(2)
    const right = new Int32Array(2)
    readSamples(new DataView(view.buffer, pcm.offset), pcm, 0, 2, [left, right])
    expect(Array.from(left)).toEqual([-8388608, -1])
    expect(Array.from(right)).toEqual([8388607, 1])
  })

  it('reads big-endian AIFF samples from the specified SSND offset', async () => {
    const view = aiff()
    const pcm = await readPcm(new Blob([view.buffer]))
    expect(pcm).toEqual({
      channels: 1,
      bits: 24,
      sampleBytes: 3,
      sampleRate: 192_000,
      frames: 3,
      offset: 56,
      littleEndian: false,
    })
    if (!pcm) throw new Error('Expected PCM input')
    const samples = new Int32Array(3)
    readSamples(new DataView(view.buffer, pcm.offset), pcm, 0, 3, [samples])
    expect(Array.from(samples)).toEqual([-8388608, 8388607, -1])
  })

  it('passes through AIFC, float WAVE, 8-bit PCM and layouts above stereo', async () => {
    const float = extensibleWave()
    float.setUint8(44, 3)
    const eightBit = extensibleWave()
    eightBit.setUint16(38, 8, true)
    const surround = extensibleWave()
    surround.setUint16(22, 6, true)
    const aifc = aiff()
    writeTag(aifc, 8, 'AIFC')
    for (const view of [float, eightBit, surround, aifc]) {
      await expect(readPcm(new Blob([view.buffer]))).resolves.toBeNull()
    }
  })
})
