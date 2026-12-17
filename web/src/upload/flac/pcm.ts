export interface Pcm {
  channels: 1 | 2
  bits: 16 | 24
  sampleBytes: number
  sampleRate: number
  frames: number
  offset: number
  littleEndian: boolean
}

const PCM_GUID = [1, 0, 0, 0, 0, 0, 16, 0, 128, 0, 0, 170, 0, 56, 155, 113]

async function read(file: Blob, offset: number, length: number) {
  return new DataView(await file.slice(offset, offset + length).arrayBuffer())
}

function waveFormat(view: DataView) {
  const format = view.getUint16(0, true)
  const channels = view.getUint16(2, true)
  const sampleRate = view.getUint32(4, true)
  const containerBits = view.getUint16(14, true)
  let bits = containerBits
  if (format === 0xfffe) {
    if (
      view.byteLength < 40 ||
      view.getUint16(16, true) < 22 ||
      !PCM_GUID.every((byte, i) => byte === view.getUint8(24 + i))
    ) {
      return null
    }
    const mask = view.getUint32(20, true)
    if (mask && mask !== (channels === 1 ? 4 : 3)) return null
    bits = view.getUint16(18, true)
  } else if (format !== 1) {
    return null
  }
  const sampleBytes = containerBits / 8
  if (
    (channels !== 1 && channels !== 2) ||
    (bits !== 16 && bits !== 24) ||
    (sampleBytes !== 2 && sampleBytes !== 3 && sampleBytes !== 4) ||
    containerBits < bits ||
    view.getUint16(12, true) !== channels * sampleBytes
  ) {
    return null
  }
  return { channels, bits, sampleBytes, sampleRate, frames: undefined } as const
}

function aiffFormat(view: DataView) {
  const channels = view.getUint16(0)
  const frames = view.getUint32(2)
  const bits = view.getUint16(6)
  if ((channels !== 1 && channels !== 2) || (bits !== 16 && bits !== 24)) return null
  // AIFF stores the sample rate as an 80-bit extended float with an explicit integer bit.
  const exponent = view.getUint16(8)
  const high = view.getUint32(10)
  if (exponent >= 0x7fff || high < 0x80000000) return null
  const significand = high * 2 ** -31 + view.getUint32(14) * 2 ** -63
  const sampleRate = significand * 2 ** (exponent - 16383)
  return { channels, frames, bits, sampleRate, sampleBytes: bits / 8 } as const
}

/** Read the chunk headers and format fields; leave the PCM on the source Blob. */
export async function readPcm(file: Blob): Promise<Pcm | null> {
  if (file.size < 12) return null
  const header = await read(file, 0, 12)
  const wave = header.getUint32(0) === 0x52494646 && header.getUint32(8) === 0x57415645
  const aiff = header.getUint32(0) === 0x464f524d && header.getUint32(8) === 0x41494646
  if (!wave && !aiff) return null
  const end = 8 + header.getUint32(4, wave)
  if (end > file.size) return null

  let format: ReturnType<typeof waveFormat> | ReturnType<typeof aiffFormat> = null
  let audio: { offset: number; bytes: number } | undefined
  for (let cursor = 12; cursor + 8 <= end;) {
    const chunk = await read(file, cursor, 8)
    const id = chunk.getUint32(0)
    const length = chunk.getUint32(4, wave)
    const offset = cursor + 8
    if (offset + length > end) return null
    if (wave && id === 0x666d7420 && length >= 16) {
      format = waveFormat(await read(file, offset, Math.min(40, length)))
      if (!format) return null
    } else if (aiff && id === 0x434f4d4d && length >= 18) {
      format = aiffFormat(await read(file, offset, 18))
      if (!format) return null
    } else if (wave && id === 0x64617461) {
      audio = { offset, bytes: length }
    } else if (aiff && id === 0x53534e44 && length >= 8) {
      const skip = (await read(file, offset, 8)).getUint32(0)
      if (skip > length - 8) return null
      audio = { offset: offset + 8 + skip, bytes: length - 8 - skip }
    }
    if (format && audio) break
    cursor = offset + length + (length % 2)
  }
  if (!format || !audio) return null
  const { channels, bits, sampleBytes, sampleRate } = format
  if (!Number.isInteger(sampleRate) || sampleRate < 1 || sampleRate > 192_000) return null
  const stride = channels * sampleBytes
  const frames = format.frames ?? audio.bytes / stride
  if (!Number.isInteger(frames) || frames < 1 || frames * stride > audio.bytes) return null
  return {
    channels,
    bits,
    sampleBytes,
    sampleRate,
    frames,
    offset: audio.offset,
    littleEndian: wave,
  }
}

export function readSamples(
  view: DataView,
  pcm: Pcm,
  start: number,
  count: number,
  channels: Int32Array[],
) {
  const { bits, sampleBytes, littleEndian } = pcm
  const shift = sampleBytes * 8 - bits
  const stride = channels.length * sampleBytes
  for (const [channel, samples] of channels.entries()) {
    let offset = start * stride + channel * sampleBytes
    for (let i = 0; i < count; i++, offset += stride) {
      let sample: number
      if (sampleBytes === 2) sample = view.getInt16(offset, littleEndian)
      else if (sampleBytes === 4) sample = view.getInt32(offset, littleEndian)
      else if (littleEndian)
        sample = (view.getInt8(offset + 2) << 16) | view.getUint16(offset, true)
      else sample = (view.getInt8(offset) << 16) | view.getUint16(offset + 1)
      if (shift && sample & ((1 << shift) - 1)) throw new Error('Invalid PCM padding.')
      samples[i] = sample >> shift
    }
  }
}
