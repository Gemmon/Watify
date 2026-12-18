import { COVER_TYPES, MAX_COVER_BYTES } from './limits'

/**
 * The cover inside an audio file (D-093): ID3v2 (MP3, AAC, and a chunk of WAV and AIFF),
 * FLAC and MP4. Only the tags are read, never the audio. Anything missing, broken or over
 * the limits of a picked cover gives null: the upload then goes on without it.
 */

interface Picture {
  front: boolean
  data: Uint8Array<ArrayBuffer>
}

/** ID3 and FLAC number the kinds of picture the same way. */
const FRONT_COVER = 3
/** An ID3 tag can hold several pictures; a longer one is not worth the memory. */
const MAX_TAG_BYTES = 2 * MAX_COVER_BYTES
/** A broken file must not make the walk over its parts endless. */
const MAX_PARTS = 2_000

async function read(file: Blob, offset: number, length: number) {
  return new Uint8Array(await file.slice(offset, offset + length).arrayBuffer())
}

const ascii = (bytes: Uint8Array, at: number, length: number) =>
  String.fromCharCode(...bytes.subarray(at, at + length))

const uint32 = (bytes: Uint8Array, at: number) =>
  new DataView(bytes.buffer, bytes.byteOffset).getUint32(at)

/** The type by the first bytes: the one in the tag is often wrong or missing. */
function imageType(data: Uint8Array): (typeof COVER_TYPES)[number] | null {
  if (data.length < 12) return null
  if (data[0] === 0xff && data[1] === 0xd8 && data[2] === 0xff) return 'image/jpeg'
  if (uint32(data, 0) === 0x89504e47) return 'image/png'
  if (ascii(data, 0, 4) === 'RIFF' && ascii(data, 8, 4) === 'WEBP') return 'image/webp'
  return null
}

/** The front cover, or else the first picture that could be sent as a cover. */
function best(pictures: Picture[]): Picture | null {
  const usable = pictures.filter(
    ({ data }) => data.length <= MAX_COVER_BYTES && imageType(data) !== null,
  )
  return usable.find(({ front }) => front) ?? usable[0] ?? null
}

// --- ID3v2 ---

/** Four bytes of 7 bits each. */
function synchsafe(bytes: Uint8Array, at: number) {
  let value = 0
  for (const byte of bytes.subarray(at, at + 4)) value = value * 128 + (byte & 0x7f)
  return value
}

/** Undo unsynchronisation: a zero was put after every 0xFF. */
function resynchronise(bytes: Uint8Array<ArrayBuffer>) {
  const result = new Uint8Array(bytes.length)
  let length = 0
  for (let at = 0; at < bytes.length; at++) {
    const byte = bytes[at] ?? 0
    result[length++] = byte
    if (byte === 0xff && bytes[at + 1] === 0) at++
  }
  return result.subarray(0, length)
}

/** The index after a text that ends with a zero, or two in UTF-16; -1 when it has no end. */
function afterText(bytes: Uint8Array, start: number, wide: boolean) {
  if (!wide) {
    const end = bytes.indexOf(0, start)
    return end < 0 ? -1 : end + 1
  }
  for (let at = start; at + 1 < bytes.length; at += 2) {
    if (bytes[at] === 0 && bytes[at + 1] === 0) return at + 2
  }
  return -1
}

function id3Picture(body: Uint8Array<ArrayBuffer>, version: number): Picture | null {
  const wide = body[0] === 1 || body[0] === 2
  // 2.2 has a format of three letters; later versions a media type that ends with a zero.
  const kindAt = version === 2 ? 4 : afterText(body, 1, false)
  if (kindAt < 0) return null
  const dataAt = afterText(body, kindAt + 1, wide)
  return dataAt < 0 ? null : { front: body[kindAt] === FRONT_COVER, data: body.slice(dataAt) }
}

/** A 2.4 frame size; some programs (old iTunes) wrote it as a plain number. */
function frameSize24(tag: Uint8Array, at: number) {
  const safe = synchsafe(tag, at + 4)
  const plain = uint32(tag, at + 4)
  const endsWell = (size: number) => {
    const next = at + 10 + size
    if (next === tag.length) return true
    if (next > tag.length) return false
    return tag[next] === 0 || /^[A-Z][A-Z0-9]{3}$/.test(ascii(tag, next, 4))
  }
  return safe !== plain && !endsWell(safe) && endsWell(plain) ? plain : safe
}

async function id3Pictures(file: Blob, offset: number): Promise<Picture[]> {
  const header = await read(file, offset, 10)
  const version = header[3] ?? 0
  const flags = header[5] ?? 0
  const size = header.length < 10 ? 0 : synchsafe(header, 6)
  if (version < 2 || version > 4 || !size || size > MAX_TAG_BYTES) return []
  let tag = await read(file, offset + 10, size)
  const unsynchronised = (flags & 0x80) !== 0
  // Up to 2.3 the whole tag is unsynchronised, in 2.4 each frame on its own.
  if (unsynchronised && version < 4) tag = resynchronise(tag)

  const headerBytes = version === 2 ? 6 : 10
  let at = 0
  if (version > 2 && flags & 0x40 && tag.length >= 4) {
    at = version === 3 ? 4 + uint32(tag, 0) : synchsafe(tag, 0)
  }
  const pictures: Picture[] = []
  // A zero instead of a name is the padding after the last frame.
  while (at + headerBytes < tag.length && tag[at] !== 0) {
    const name = ascii(tag, at, version === 2 ? 3 : 4)
    const bytes =
      version === 2
        ? uint32(tag, at + 2) & 0xffffff
        : version === 3
          ? uint32(tag, at + 4)
          : frameSize24(tag, at)
    const start = at + headerBytes
    at = start + bytes
    if (!bytes || at > tag.length) break
    if (name !== 'APIC' && name !== 'PIC') continue
    let body = tag.slice(start, at)
    const format = version === 2 ? 0 : (tag[start - 1] ?? 0)
    if (version === 3) {
      if (format & 0xc0) continue // Compressed or encrypted.
      if (format & 0x20) body = body.slice(1)
    } else if (version === 4) {
      if (format & 0x0c) continue
      body = body.slice((format & 0x40 ? 1 : 0) + (format & 0x01 ? 4 : 0))
      if (unsynchronised || format & 0x02) body = resynchronise(body)
    }
    const picture = id3Picture(body, version)
    if (picture) pictures.push(picture)
  }
  return pictures
}

// --- FLAC ---

function flacPicture(block: Uint8Array<ArrayBuffer>): Picture | null {
  if (block.length < 32) return null
  const typeBytes = uint32(block, 4)
  if (typeBytes > block.length - 32) return null
  const descriptionBytes = uint32(block, 8 + typeBytes)
  // Width, height, depth and colours take 16 bytes, the length of the data 4.
  const dataAt = 8 + typeBytes + 4 + descriptionBytes + 20
  if (dataAt > block.length) return null
  const length = uint32(block, dataAt - 4)
  if (dataAt + length > block.length) return null
  return { front: uint32(block, 0) === FRONT_COVER, data: block.slice(dataAt, dataAt + length) }
}

async function flacPictures(file: Blob, offset: number): Promise<Picture[]> {
  const pictures: Picture[] = []
  let at = offset + 4
  for (let part = 0; part < MAX_PARTS; part++) {
    const header = await read(file, at, 4)
    if (header.length < 4) break
    const length = uint32(header, 0) & 0xffffff
    const kind = (header[0] ?? 0) & 0x7f
    if (kind === 6) {
      const picture = flacPicture(await read(file, at + 4, length))
      if (picture) pictures.push(picture)
    }
    if ((header[0] ?? 0) & 0x80) break
    at += 4 + length
  }
  return pictures
}

// --- MP4 ---

interface Part {
  name: string
  start: number
  end: number
}

async function mp4Parts(file: Blob, start: number, end: number, wanted: string) {
  const found: Part[] = []
  let at = start
  for (let part = 0; part < MAX_PARTS && at + 8 <= end; part++) {
    const header = await read(file, at, 16)
    if (header.length < 8) break
    let size = uint32(header, 0)
    let headerBytes = 8
    if (size === 1 && header.length === 16) {
      size = uint32(header, 8) * 2 ** 32 + uint32(header, 12)
      headerBytes = 16
    } else if (size === 0) size = end - at
    if (size < headerBytes || at + size > end) break
    const name = ascii(header, 4, 4)
    if (name === wanted) found.push({ name, start: at + headerBytes, end: at + size })
    at += size
  }
  return found
}

async function mp4Pictures(file: Blob): Promise<Picture[]> {
  let parent: Part = { name: '', start: 0, end: file.size }
  for (const name of ['moov', 'udta', 'meta', 'ilst', 'covr']) {
    const [part] = await mp4Parts(file, parent.start, parent.end, name)
    if (!part) return []
    if (name === 'meta') {
      // MP4 puts a version before the parts of `meta`, QuickTime does not.
      const inside = await read(file, part.start, 8)
      if (ascii(inside, 4, 4) !== 'hdlr') part.start += 4
    }
    parent = part
  }
  const pictures: Picture[] = []
  for (const { start, end } of await mp4Parts(file, parent.start, parent.end, 'data')) {
    // A type and a language come first. There is no kind: the first one is the cover.
    if (end - start - 8 > MAX_COVER_BYTES) continue
    pictures.push({ front: false, data: await read(file, start + 8, end - start - 8) })
  }
  return pictures
}

// --- WAV and AIFF ---

async function chunkPictures(file: Blob, littleEndian: boolean): Promise<Picture[]> {
  let at = 12
  for (let part = 0; part < MAX_PARTS; part++) {
    const header = await read(file, at, 8)
    if (header.length < 8) break
    if (ascii(header, 0, 4).toUpperCase() === 'ID3 ') return id3Pictures(file, at + 8)
    const length = new DataView(header.buffer).getUint32(4, littleEndian)
    at += 8 + length + (length % 2)
  }
  return []
}

async function pictures(file: Blob): Promise<Picture[]> {
  const start = await read(file, 0, 12)
  if (start.length < 12) return []
  if (ascii(start, 0, 3) === 'ID3') {
    const found = await id3Pictures(file, 0)
    if (best(found)) return found
    // Some programs put an ID3 tag before a FLAC file.
    const after = 10 + synchsafe(start, 6)
    return ascii(await read(file, after, 4), 0, 4) === 'fLaC' ? flacPictures(file, after) : []
  }
  if (ascii(start, 0, 4) === 'fLaC') return flacPictures(file, 0)
  if (ascii(start, 4, 4) === 'ftyp') return mp4Pictures(file)
  const form = ascii(start, 8, 4)
  if (ascii(start, 0, 4) === 'RIFF' && form === 'WAVE') return chunkPictures(file, true)
  if (ascii(start, 0, 4) === 'FORM' && form.startsWith('AIF')) return chunkPictures(file, false)
  return []
}

/** Whether the browser can draw it; the server would drop a damaged picture without a word. */
async function drawable(image: Blob) {
  if (typeof createImageBitmap === 'undefined') return true
  try {
    ;(await createImageBitmap(image)).close()
    return true
  } catch {
    return false
  }
}

export async function findEmbeddedCover(file: Blob): Promise<File | null> {
  try {
    const picture = best(await pictures(file))
    const type = picture && imageType(picture.data)
    if (!type) return null
    const cover = new File([picture.data], `cover.${type.slice('image/'.length)}`, { type })
    return (await drawable(cover)) ? cover : null
  } catch {
    return null
  }
}
