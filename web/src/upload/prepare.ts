import { translate } from '../i18n'
import type { Preparation, PreparationMessage, RefusalReason } from './prepare.worker'

const REFUSALS: Record<RefusalReason, string> = {
  'too-long': 'validate.audioTooLong',
  'too-large': 'validate.preparedAudioTooLarge',
}

export function prepareAudio(
  file: File,
  signal: AbortSignal,
  onProgress: (percent: number) => void,
): Promise<Preparation> {
  return new Promise((resolve) => {
    const original = { kind: 'original' } as const
    if (signal.aborted || typeof Worker === 'undefined') {
      resolve(original)
      return
    }

    let worker: Worker
    try {
      worker = new Worker(new URL('./prepare.worker.ts', import.meta.url), { type: 'module' })
    } catch {
      resolve(original)
      return
    }
    const finish = (result: Preparation) => {
      signal.removeEventListener('abort', abort)
      worker.terminate()
      resolve(result)
    }
    const abort = () => {
      finish(original)
    }
    signal.addEventListener('abort', abort, { once: true })
    worker.onmessage = ({ data }: MessageEvent<PreparationMessage>) => {
      if (data.kind === 'progress') onProgress(data.percent)
      else if (data.kind === 'refused')
        finish({ kind: 'refused', message: translate(REFUSALS[data.reason]) })
      else finish(data)
    }
    worker.onerror = abort
    worker.onmessageerror = abort
    try {
      worker.postMessage(file)
    } catch {
      abort()
    }
  })
}
