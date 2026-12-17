import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { createHash } from 'node:crypto'
import { mkdtemp, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { promisify } from 'node:util'
import { encodeFlac } from '../src/upload/flac/encode.ts'
import { readPcm } from '../src/upload/flac/pcm.ts'

function fixture(rate, bits, channels) {
  const sampleBytes = bits / 8
  const stride = channels * sampleBytes
  const frames = 3 * rate
  const wav = Buffer.alloc(44 + frames * stride)
  wav.write('RIFF', 0)
  wav.writeUInt32LE(wav.length - 8, 4)
  wav.write('WAVEfmt ', 8)
  wav.writeUInt32LE(16, 16)
  wav.writeUInt16LE(1, 20)
  wav.writeUInt16LE(channels, 22)
  wav.writeUInt32LE(rate, 24)
  wav.writeUInt32LE(rate * stride, 28)
  wav.writeUInt16LE(stride, 32)
  wav.writeUInt16LE(bits, 34)
  wav.write('data', 36)
  wav.writeUInt32LE(frames * stride, 40)
  const peak = 2 ** (bits - 1) - 1
  let seed = 0x12345678
  for (let frame = 0; frame < frames; frame++) {
    for (let channel = 0; channel < channels; channel++) {
      let value = 0
      if (frame < rate) {
        const phase = (2 * Math.PI * frame) / rate
        value = 0.7 * Math.sin(440 * phase) + 0.25 * Math.sin((660 + 110 * channel) * phase)
      } else if (frame < 2 * rate) {
        seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0
        value = 2 * (seed / 2 ** 32) - 1
      }
      wav.writeIntLE(
        Math.round(peak * value),
        44 + frame * stride + channel * sampleBytes,
        sampleBytes,
      )
    }
  }
  return wav
}

const ffmpeg = process.env.FFMPEG || 'ffmpeg'
const run = promisify(execFile)
const directory = await mkdtemp(join(tmpdir(), 'watify-flac-'))
try {
  for (const rate of [44100, 48000]) {
    for (const bits of [16, 24]) {
      for (const channels of [1, 2]) {
        const name = `${rate}-${bits}bit-${channels}ch`
        const source = new Blob([fixture(rate, bits, channels)])
        const pcm = await readPcm(source)
        assert(pcm, `${name}: invalid WAV fixture`)
        const flac = await encodeFlac(source, pcm)
        assert(flac, `${name}: failed to encode WAV fixture`)
        const path = join(directory, name + '.flac')
        await writeFile(path, new Uint8Array(await flac.arrayBuffer()))

        const expected = createHash('md5')
          .update(new Uint8Array(await source.slice(pcm.offset).arrayBuffer()))
          .digest('hex')
        const { stdout } = await run(ffmpeg, [
          '-v',
          'error',
          '-xerror',
          '-i',
          path,
          '-c:a',
          `pcm_s${bits}le`,
          '-f',
          'md5',
          '-',
        ])
        const actual = stdout.trim()
        assert.equal(actual, `MD5=${expected}`, `${name}: decoded PCM differs from the WAV fixture`)
        console.log(`${name} ${actual}`)
      }
    }
  }
} finally {
  await rm(directory, { recursive: true, force: true })
}
