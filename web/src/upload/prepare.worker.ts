/// <reference lib="webworker" />

import { encodeFlac } from './flac/encode'
import { readPcm } from './flac/pcm'
import { MAX_AUDIO_BYTES, MAX_AUDIO_SECONDS } from './validate'

export type Preparation =
  { kind: 'original' } | { kind: 'encoded'; file: File } | { kind: 'refused'; message: string }

export type PreparationMessage = Preparation | { kind: 'progress'; percent: number }

const worker = self as unknown as DedicatedWorkerGlobalScope
const post = (message: PreparationMessage) => {
  worker.postMessage(message)
}

async function prepare(file: File): Promise<Preparation> {
  const pcm = await readPcm(file)
  if (!pcm) return { kind: 'original' }
  if (pcm.frames / pcm.sampleRate > MAX_AUDIO_SECONDS) {
    return { kind: 'refused', message: 'The audio is longer than 20 minutes.' }
  }
  const blob = await encodeFlac(file, pcm, {
    maxBytes: MAX_AUDIO_BYTES,
    onProgress: (percent) => {
      post({ kind: 'progress', percent })
    },
  })
  if (!blob) return { kind: 'refused', message: 'The prepared audio exceeds the 200 MB limit.' }
  const stem = file.name.replace(/\.[^.]+$/, '') || 'track'
  return { kind: 'encoded', file: new File([blob], stem + '.flac', { type: blob.type }) }
}

worker.onmessage = ({ data }: MessageEvent<File>) => {
  void prepare(data)
    .then(post)
    .catch(() => {
      post({ kind: 'original' })
    })
}
