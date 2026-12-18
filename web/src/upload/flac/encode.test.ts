import { describe, expect, it } from 'vitest'
import { BitWriter, crc8, crc16 } from './bits'
import { encodeFlac, writeFrameHeader } from './encode'
import { planRice, writeRice } from './rice'

describe('FLAC bit fields', () => {
  it('writes signed fields, unary values and zero padding across byte boundaries', () => {
    const writer = new BitWriter(3)
    writer.write(5, 3) // 101
    writer.write(-2, 5) // 11110
    writer.unary(9) // nine zeros, then a one
    writer.write(3, 2)
    writer.align()
    expect(writer.bytes()).toEqual(Uint8Array.of(0xbe, 0x00, 0x70))
  })

  it('matches the check values for CRC-8 and CRC-16/UMTS', () => {
    const bytes = new TextEncoder().encode('123456789')
    expect(crc8(bytes)).toBe(0xf4)
    expect(crc16(bytes)).toBe(0xfee8)
  })

  it('writes a fixed-block frame header and a short frame with a multi-byte number', () => {
    const pcm = { channels: 2, bits: 24, sampleRate: 48_000 } as const
    const first = new BitWriter(16)
    writeFrameHeader(first, 0, 4096, pcm)
    expect(first.bytes()).toEqual(Uint8Array.of(0xff, 0xf8, 0xcc, 0x1c, 0, 48, 0x35))
    const last = new BitWriter(16)
    writeFrameHeader(last, 128, 23, pcm)
    expect(last.bytes()).toEqual(Uint8Array.of(0xff, 0xf8, 0x7c, 0x1c, 0xc2, 0x80, 0, 22, 48, 0x63))
  })
})

describe('FLAC residuals', () => {
  it('folds signed residuals and writes their Rice quotients and remainders', () => {
    const residuals = Int32Array.of(0, -1, 1, -2)
    const plan = planRice(residuals, 0)
    const writer = new BitWriter(3)
    writeRice(writer, residuals, plan)
    writer.align()
    expect(plan.bits).toBe(20)
    expect(writer.bytes()).toEqual(Uint8Array.of(0x00, 0x29, 0x10))
  })

  it('uses separate partitions with zero-width and signed escape coding', () => {
    const residuals = Int32Array.from({ length: 64 }, (_, i) => (i < 32 ? 0 : i % 2 ? 4096 : -4096))
    const plan = planRice(residuals, 0)
    const writer = new BitWriter(59)
    writeRice(writer, residuals, plan)
    expect(plan.partitionOrder).toBe(1)
    expect(plan.bits).toBe(472)
    expect(plan.partitions.map(({ parameter, rawWidth }) => [parameter, rawWidth])).toEqual([
      [15, 0],
      [15, 14],
    ])
    // The first two signed 14-bit residuals are -4096 and 4096.
    expect(writer.bytes().subarray(0, 7)).toEqual(
      Uint8Array.of(0x07, 0xc1, 0xee, 0xc0, 0x01, 0x00, 0x0c),
    )
  })
})

describe('FLAC stream', () => {
  it('records frame sizes and sample count including a one-sample tail', async () => {
    const pcm = {
      bits: 16,
      channels: 1,
      sampleBytes: 2,
      sampleRate: 48_000,
      offset: 0,
      frames: 4097,
      littleEndian: true,
    } as const
    const source = new Blob([new Uint8Array(pcm.frames * 2)])
    const file = await encodeFlac(source, pcm)
    if (!file) throw new Error('Expected FLAC output')
    expect(file.type).toBe('audio/flac')
    const view = new DataView(await file.arrayBuffer())
    expect(view.getUint32(0)).toBe(0x664c6143)
    expect(view.getUint16(8)).toBe(4096)
    expect(view.getUint16(10)).toBe(4096)
    expect(view.getUint32(12) >>> 8).toBe(12)
    expect(view.getUint32(15) >>> 8).toBe(14)
    expect(view.getUint32(22)).toBe(pcm.frames)
    expect(view.getBigUint64(26)).toBe(0n)
    expect(view.getBigUint64(34)).toBe(0n)
    expect(file.size).toBe(42 + 12 + 14)
    const frame = new Uint8Array(view.buffer, 42, 12)
    expect(crc16(frame)).toBe(0)
    await expect(encodeFlac(source, pcm, { maxBytes: file.size - 1 })).resolves.toBeNull()
  })
})
