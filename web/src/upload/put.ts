/**
 * PUT a file to a presigned URL (D-017) with progress. `fetch` cannot report upload
 * progress, so this uses XMLHttpRequest. Send exactly the headers the API returned.
 */
export function putFile(
  target: { url: string; headers: Record<string, string> },
  file: Blob,
  onProgress?: (loaded: number, total: number) => void,
): Promise<void> {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest()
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
        reject(new Error(`The storage service refused the file (HTTP ${String(xhr.status)}).`))
      }
    }
    xhr.onerror = () => {
      reject(new Error('The upload was interrupted. Check your connection and try again.'))
    }
    xhr.onabort = () => {
      reject(new Error('The upload was cancelled.'))
    }
    xhr.send(file)
  })
}
