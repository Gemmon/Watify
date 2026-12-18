/// <reference lib="webworker" />

import { encodeFlac } from './flac/encode'
import { readPcm } from './flac/pcm'
import { MAX_AUDIO_BYTES, MAX_AUDIO_SECONDS } from './limits'

export type Preparation =
  { kind: 'original' } | { kind: 'encoded'; file: File } | { kind: 'refused'; message: string }

/** Why the worker refused a file; the page words it in the person's language. */
export type RefusalReason = 'too-long' | 'too-large'

type WorkerResult =
  Exclude<Preparation, { kind: 'refused' }> | { kind: 'refused'; reason: RefusalReason }

export type PreparationMessage = WorkerResult | { kind: 'progress'; percent: number }

const worker = self as unknown as DedicatedWorkerGlobalScope
const post = (message: PreparationMessage) => {
  worker.postMessage(message)
}

async function prepare(file: File): Promise<WorkerResult> {
  const pcm = await readPcm(file)
  if (!pcm) return { kind: 'original' }
  if (pcm.frames / pcm.sampleRate > MAX_AUDIO_SECONDS) {
    return { kind: 'refused', reason: 'too-long' }
  }
  const blob = await encodeFlac(file, pcm, {
    maxBytes: MAX_AUDIO_BYTES,
    onProgress: (percent) => {
      post({ kind: 'progress', percent })
    },
  })
  if (!blob) return { kind: 'refused', reason: 'too-large' }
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
