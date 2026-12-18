import { translate } from '../i18n'
/** Storage answered the PUT with an error status (a 403 is usually an expired link). */
export class StorageRefusal extends Error {
  readonly status: number
  constructor(status: number) {
    super(translate('put.storageRefusal', { value: String(status) }))
    this.name = 'StorageRefusal'
    this.status = status
  }
}

/**
 * PUT a file to a presigned URL (D-017) with progress. `fetch` cannot report upload
 * progress, so this uses XMLHttpRequest. Send exactly the headers the API returned.
 */
export function putFile(
  target: { url: string; headers: Record<string, string> },
  file: Blob,
  onProgress?: (loaded: number, total: number) => void,
  signal?: AbortSignal,
): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException(translate('put.theUploadWasCancelled'), 'AbortError'))
      return
    }
    const xhr = new XMLHttpRequest()
    const abort = () => {
      xhr.abort()
    }
    signal?.addEventListener('abort', abort, { once: true })
    xhr.onloadend = () => {
      signal?.removeEventListener('abort', abort)
    }
    xhr.open('PUT', target.url)
    for (const [name, value] of Object.entries(target.headers)) xhr.setRequestHeader(name, value)
    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable) onProgress?.(event.loaded, event.total)
    }
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) {
        onProgress?.(file.size, file.size)
        resolve()
      } else {
        reject(new StorageRefusal(xhr.status))
      }
    }
    xhr.onerror = () => {
      reject(new Error(translate('put.theUploadWasInterruptedCheckYourConnection')))
    }
    xhr.onabort = () => {
      reject(new Error(translate('put.theUploadWasCancelled')))
    }
    xhr.send(file)
  })
}
