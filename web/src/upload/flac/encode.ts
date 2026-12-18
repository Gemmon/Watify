import { BitWriter, crc8, crc16 } from './bits.ts'
import { readSamples, type Pcm } from './pcm.ts'
import { subframeWorkspace, writeSubframe } from './subframe.ts'

const BLOCK_SIZE = 4096
const READ_BLOCKS = 16
const STREAMINFO_BYTES = 42
const AUDIO_TYPE = 'audio/flac'

function writeFrameNumber(writer: BitWriter, number: number) {
  if (number < 128) {
    writer.write(number, 8)
    return
  }
  // FLAC extends the UTF-8 integer representation up to 31 bits for frame numbers.
  const bytes = Math.ceil((31 - Math.clz32(number)) / 5)
  writer.write((0xff << (8 - bytes)) | (number >>> (6 * (bytes - 1))), 8)
  for (let i = bytes - 2; i >= 0; i--) {
    writer.write(0x80 | ((number >>> (6 * i)) & 0x3f), 8)
  }
}

function frameRate(sampleRate: number) {
  if (sampleRate % 1000 === 0) return { code: 12, value: sampleRate / 1000, width: 8 }
  if (sampleRate <= 65535) return { code: 13, value: sampleRate, width: 16 }
  if (sampleRate % 10 === 0) return { code: 14, value: sampleRate / 10, width: 16 }
  return { code: 0, value: 0, width: 0 } // The exact rate is in STREAMINFO.
}

export function writeFrameHeader(
  writer: BitWriter,
  number: number,
  count: number,
  { channels, bits, sampleRate }: Pick<Pcm, 'channels' | 'bits' | 'sampleRate'>,
  assignment = channels - 1,
) {
  const rate = frameRate(sampleRate)
  writer.write(0xfff8, 16) // Sync, reserved bit, fixed block strategy.
  writer.write(count === BLOCK_SIZE ? 12 : 7, 4)
  writer.write(rate.code, 4)
  writer.write(assignment, 4)
  writer.write(bits === 16 ? 4 : 6, 3)
  writer.write(0, 1)
  writeFrameNumber(writer, number)
  if (count !== BLOCK_SIZE) writer.write(count - 1, 16)
  writer.write(rate.value, rate.width)
  writer.write(crc8(writer.bytes()), 8)
}

/** Approximate the cost of the order-2 residual from its mean absolute value. */
function stereoCost(samples: Int32Array) {
  let sum = 0
  for (let i = 2; i < samples.length; i++) {
    sum += Math.abs(
      (samples[i] as number) - 2 * (samples[i - 1] as number) + (samples[i - 2] as number),
    )
  }
  return Math.log2(1 + sum / (samples.length - 2))
}

function chooseChannels(
  [left, right]: Int32Array[],
  bits: number,
  mid: Int32Array,
  side: Int32Array,
) {
  if (!left) throw new Error('Missing PCM channel.')
  const l = { samples: left, width: bits }
  if (!right) return { assignment: 0, channels: [l] }
  const r = { samples: right, width: bits }
  const independent = { assignment: 1, channels: [l, r] }
  if (left.length <= 2) return independent

  mid = mid.subarray(0, left.length)
  side = side.subarray(0, left.length)
  for (let i = 0; i < left.length; i++) {
    const a = left[i] as number
    const b = right[i] as number
    mid[i] = (a + b) >> 1
    side[i] = a - b
  }
  const leftCost = stereoCost(left)
  const rightCost = stereoCost(right)
  const midCost = stereoCost(mid)
  const sideCost = stereoCost(side) + 2 / (left.length - 2) // One extra bit per side warm-up sample.
  const best = Math.min(leftCost, rightCost, midCost)
  if (leftCost + rightCost <= best + sideCost) return independent
  const s = { samples: side, width: bits + 1 }
  if (leftCost === best) return { assignment: 8, channels: [l, s] }
  if (rightCost === best) return { assignment: 9, channels: [s, r] }
  return { assignment: 10, channels: [{ samples: mid, width: bits }, s] }
}

function encodeFrame(
  pcm: Pcm,
  block: Int32Array[],
  count: number,
  number: number,
  mid: Int32Array,
  side: Int32Array,
  workspace: ReturnType<typeof subframeWorkspace>,
) {
  const { assignment, channels } = chooseChannels(
    block.map((samples) => samples.subarray(0, count)),
    pcm.bits,
    mid,
    side,
  )
  const bitsPerSample = pcm.bits * pcm.channels + (assignment >= 8 ? 1 : 0)
  const writer = new BitWriter(32 + Math.ceil((count * bitsPerSample) / 8))
  writeFrameHeader(writer, number, count, pcm, assignment)
  for (const { samples, width } of channels) writeSubframe(writer, samples, width, workspace)
  writer.align()
  writer.write(crc16(writer.bytes()), 16)
  return writer.bytes()
}

function streamInfo(pcm: Pcm, minFrame: number, maxFrame: number) {
  const header = new Uint8Array(STREAMINFO_BYTES)
  header.set([0x66, 0x4c, 0x61, 0x43, 0x80, 0, 0, 34]) // fLaC, one STREAMINFO block.
  const view = new DataView(header.buffer)
  // FLAC exempts the final block from the fixed block size, even if it has fewer than 16 samples.
  const blockSize = Math.max(16, Math.min(BLOCK_SIZE, pcm.frames))
  view.setUint16(8, blockSize)
  view.setUint16(10, blockSize)
  view.setUint16(12, minFrame >>> 8)
  view.setUint8(14, minFrame & 0xff)
  view.setUint16(15, maxFrame >>> 8)
  view.setUint8(17, maxFrame & 0xff)
  view.setUint32(
    18,
    (pcm.sampleRate << 12) |
      ((pcm.channels - 1) << 9) |
      ((pcm.bits - 1) << 4) |
      Math.floor(pcm.frames / 2 ** 32),
  )
  view.setUint32(22, pcm.frames)
  // Bytes 26–41 are the optional PCM MD5, zero when unavailable.
  return header
}

/** Encode PCM in bounded slices. Return null if the encoded file exceeds maxBytes. */
export async function encodeFlac(
  source: Blob,
  pcm: Pcm,
  {
    maxBytes = Infinity,
    onProgress,
  }: { maxBytes?: number; onProgress?: (percent: number) => void } = {},
): Promise<Blob | null> {
  const chunks: Blob[] = []
  const block = Array.from({ length: pcm.channels }, () => new Int32Array(BLOCK_SIZE))
  const stereoLength = pcm.channels === 2 ? BLOCK_SIZE : 0
  const mid = new Int32Array(stereoLength)
  const side = new Int32Array(stereoLength)
  const workspace = subframeWorkspace(BLOCK_SIZE)
  const stride = pcm.sampleBytes * pcm.channels
  const batchSize = BLOCK_SIZE * READ_BLOCKS
  let minFrame = Infinity
  let maxFrame = 0
  let bytes = STREAMINFO_BYTES
  let lastPercent = 0
  for (let start = 0; start < pcm.frames; start += batchSize) {
    const end = Math.min(pcm.frames, start + batchSize)
    const input = new DataView(
      await source.slice(pcm.offset + start * stride, pcm.offset + end * stride).arrayBuffer(),
    )
    const frames: Uint8Array<ArrayBuffer>[] = []
    for (let index = start; index < end; index += BLOCK_SIZE) {
      const count = Math.min(BLOCK_SIZE, end - index)
      readSamples(input, pcm, index - start, count, block)
      const frame = encodeFrame(pcm, block, count, index / BLOCK_SIZE, mid, side, workspace)
      minFrame = Math.min(minFrame, frame.byteLength)
      maxFrame = Math.max(maxFrame, frame.byteLength)
      bytes += frame.byteLength
      if (bytes > maxBytes) return null
      frames.push(frame)
    }
    chunks.push(new Blob(frames))
    const percent = Math.floor((100 * end) / pcm.frames)
    if (percent !== lastPercent) {
      onProgress?.(percent)
      lastPercent = percent
    }
  }
  return new Blob([streamInfo(pcm, minFrame, maxFrame), ...chunks], { type: AUDIO_TYPE })
}
