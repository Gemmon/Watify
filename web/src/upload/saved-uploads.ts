import { translate } from '../i18n'
import type { Submission } from './manager'

export interface SavedUpload {
  id: string
  owner: string
  file: File
  submission?: Submission
}

const databaseName = 'watify-uploads'
const storeName = 'uploads'
let database: Promise<IDBDatabase> | undefined

export function canResumeUploads() {
  return typeof indexedDB !== 'undefined' && !!navigator.locks
}

function openDatabase() {
  database ??= new Promise<IDBDatabase>((resolve, reject) => {
    const request = indexedDB.open(databaseName, 1)
    request.onupgradeneeded = () => {
      request.result.createObjectStore(storeName, { keyPath: 'id' }).createIndex('owner', 'owner')
    }
    request.onsuccess = () => {
      resolve(request.result)
    }
    request.onerror = () => {
      reject(request.error ?? new Error(translate('savedUploads.couldNotOpenUploadStorage')))
    }
  }).catch((error: unknown) => {
    database = undefined
    throw error
  })
  return database
}

async function change(action: (store: IDBObjectStore) => void, signal?: AbortSignal) {
  const db = await openDatabase()
  signal?.throwIfAborted()
  await new Promise<void>((resolve, reject) => {
    const transaction = db.transaction(storeName, 'readwrite')
    const abort = () => {
      transaction.abort()
    }
    const clean = () => signal?.removeEventListener('abort', abort)
    signal?.addEventListener('abort', abort, { once: true })
    transaction.oncomplete = () => {
      clean()
      resolve()
    }
    transaction.onabort = () => {
      clean()
      reject(
        transaction.error ??
          new Error(translate('savedUploads.writingToUploadStorageWasInterrupted')),
      )
    }
    action(transaction.objectStore(storeName))
  })
}

export function saveUpload(record: SavedUpload, signal: AbortSignal) {
  return change((store) => {
    store.put(record)
  }, signal)
}

export function removeSavedUpload(id: string) {
  return change((store) => {
    store.delete(id)
  })
}

export function removeOwnerUploads(owner: string) {
  return change((store) => {
    const request = store.index('owner').openKeyCursor(owner)
    request.onsuccess = () => {
      const cursor = request.result
      if (!cursor) return
      store.delete(cursor.primaryKey)
      cursor.continue()
    }
  })
}

async function read<T>(request: (store: IDBObjectStore) => IDBRequest<T>) {
  const db = await openDatabase()
  return new Promise<T>((resolve, reject) => {
    const result = request(db.transaction(storeName).objectStore(storeName))
    result.onsuccess = () => {
      resolve(result.result)
    }
    result.onerror = () => {
      reject(result.error ?? new Error(translate('savedUploads.couldNotReadUploadStorage')))
    }
  })
}

export function ownerUploadIds(owner: string) {
  return read((store) => store.index('owner').getAllKeys(owner))
}

export function readSavedUpload(id: string) {
  return read<SavedUpload | undefined>(
    (store) => store.get(id) as IDBRequest<SavedUpload | undefined>,
  )
}

/** Hold an exclusive lock from before the local copy is written until the task is stopped. */
export function lockUpload(id: string, signal: AbortSignal) {
  return new Promise<boolean>((resolve, reject) => {
    void navigator.locks
      .request('watify-upload:' + id, { ifAvailable: true }, (lock) => {
        if (!lock || signal.aborted) {
          resolve(false)
          return
        }
        resolve(true)
        return new Promise<void>((release) => {
          signal.addEventListener(
            'abort',
            () => {
              release()
            },
            { once: true },
          )
        })
      })
      .catch(reject)
  })
}

export async function hasUploadStorage(bytes: number) {
  try {
    // Throws where the browser has no estimate; saving the copy then finds out by itself.
    const { quota, usage } = await navigator.storage.estimate()
    return quota === undefined || usage === undefined || quota - usage >= bytes
  } catch {
    return true
  }
}
