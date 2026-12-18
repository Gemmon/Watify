import { afterEach, describe, expect, it, vi } from 'vitest'
import { findEmbeddedCover } from './embedded-cover'
import { MAX_COVER_BYTES } from './limits'

type Bytes = number[]
const text = (value: string): Bytes => Array.from(value, (letter) => letter.charCodeAt(0))
const u32 = (value: number): Bytes =>
  [value >>> 24, value >>> 16, value >>> 8, value].map((b) => b & 255)
const le32 = (value: number): Bytes => u32(value).reverse()
const safe32 = (value: number): Bytes =>
  [value >>> 21, value >>> 14, value >>> 7, value].map((b) => b & 127)

/** Over 127 bytes, where a plain and a synchsafe size differ. */
const JPEG = [0xff, 0xd8, 0xff, 0xe0, ...Array.from({ length: 296 }, (_, i) => i & 255)]
const PNG = [0x89, ...text('PNG'), 13, 10, 26, 10, ...Array.from({ length: 200 }, () => 7)]
const AUDIO = Array.from({ length: 64 }, () => 0x55)

const picture = (data: Bytes, kind = 3) => [
  0,
  ...text('image/jpeg'),
  0,
  kind,
  ...text('x'),
  0,
  ...data,
]
const frame = (name: string, body: Bytes, size = u32, flags = [0, 0]) => [
  ...text(name),
  ...size(body.length),
  ...flags,
  ...body,
]
const id3 = (version: number, frames: Bytes, flags = 0) => [
  ...text('ID3'),
  version,
  0,
  flags,
  ...safe32(frames.length),
  ...frames,
]
const unsynchronise = (bytes: Bytes) =>
  bytes.flatMap((byte) => (byte === 0xff ? [byte, 0] : [byte]))

const flacBlock = (data: Bytes, kind = 3) => [
  ...u32(kind),
  ...u32(9),
  ...text('image/png'),
  ...u32(0),
  ...Array.from({ length: 16 }, () => 0),
  ...u32(data.length),
  ...data,
]
const flac = (...pictures: Bytes[]) => [
  ...text('fLaC'),
  ...[0, 0, 0, 34],
  ...Array.from({ length: 34 }, () => 1),
  ...pictures.flatMap((block) => [6, ...u32(block.length).slice(1), ...block]),
  ...[0x81, 0, 0, 2, 0, 0],
  ...AUDIO,
]
const box = (name: string, body: Bytes) => [...u32(8 + body.length), ...text(name), ...body]
const m4a = (data: Bytes, meta: Bytes = [0, 0, 0, 0]) => [
  ...box('ftyp', text('M4A 0000')),
  ...box('mdat', AUDIO),
  ...box(
    'moov',
    box(
      'udta',
      box('meta', [
        ...meta,
        ...box('hdlr', u32(0)),
        ...box('ilst', box('covr', box('data', [...u32(13), ...u32(0), ...data]))),
      ]),
    ),
  ),
]
const wav = (tag: Bytes) => {
  const body = [
    ...text('WAVE'),
    ...[...text('data'), ...le32(3), 1, 2, 3, 0],
    ...[...text('id3 '), ...le32(tag.length), ...tag],
  ]
  return [...text('RIFF'), ...le32(body.length), ...body]
}
const aiff = (tag: Bytes) => {
  const body = [...text('AIFF'), ...text('ID3 '), ...u32(tag.length), ...tag]
  return [...text('FORM'), ...u32(body.length), ...body]
}

async function find(bytes: Bytes) {
  const found = await findEmbeddedCover(new File([new Uint8Array(bytes)], 'song'))
  return found && { type: found.type, bytes: Array.from(new Uint8Array(await found.arrayBuffer())) }
}
const jpeg = { type: 'image/jpeg', bytes: JPEG }
const png = { type: 'image/png', bytes: PNG }

describe('findEmbeddedCover', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  const title = frame('TIT2', [0, ...text('Song')])
  const wide = [1, ...text('image/jpeg'), 0, 3, 0xff, 0xfe, 0x78, 0, 0, 0, ...JPEG]
  it.each([
    ['ID3v2.3', [...id3(3, [...title, ...frame('APIC', picture(JPEG)), 0, 0, 0]), ...AUDIO]],
    ['ID3v2.3 with a UTF-16 description', id3(3, frame('APIC', wide))],
    [
      'ID3v2.3 with an extended header',
      id3(3, [...u32(6), 0, 0, 0, 0, 0, 0, ...frame('APIC', picture(JPEG))], 0x40),
    ],
    ['ID3v2.3, unsynchronised', id3(3, unsynchronise(frame('APIC', picture(JPEG))), 0x80)],
    ['ID3v2.4', id3(4, [...frame('APIC', picture(JPEG), safe32), ...frame('TIT2', [0], safe32)])],
    ['ID3v2.4 with plain sizes', id3(4, [...frame('APIC', picture(JPEG)), ...title])],
    [
      'ID3v2.4, unsynchronised frame',
      id3(4, frame('APIC', [...safe32(0), ...unsynchronise(picture(JPEG))], safe32, [0, 3])),
    ],
    [
      'ID3v2.2',
      id3(
        2,
        (() => {
          const body = [0, ...text('JPG'), 3, 0, ...JPEG]
          return [...text('PIC'), ...u32(body.length).slice(1), ...body]
        })(),
      ),
    ],
    ['M4A', m4a(JPEG)],
    ['M4A with a QuickTime meta', m4a(JPEG, [])],
    ['WAV', wav(id3(3, frame('APIC', picture(JPEG))))],
    ['AIFF', aiff(id3(3, frame('APIC', picture(JPEG))))],
  ])('reads %s', async (_name, bytes) => {
    expect(await find(bytes)).toEqual(jpeg)
  })

  it('reads FLAC, also after an ID3 tag', async () => {
    expect(await find(flac(flacBlock(PNG)))).toEqual(png)
    expect(await find([...id3(3, title), ...flac(flacBlock(PNG))])).toEqual(png)
  })

  it('prefers the front cover, or else takes the first picture', async () => {
    const back = frame('APIC', picture(PNG, 4))
    expect(await find(id3(3, [...back, ...frame('APIC', picture(JPEG))]))).toEqual(jpeg)
    expect(await find(id3(3, [...back, ...frame('APIC', picture(JPEG, 5))]))).toEqual(png)
    expect(await find(flac(flacBlock(PNG, 4), flacBlock(JPEG)))).toEqual(jpeg)
  })

  it.each([
    ['no tag', AUDIO],
    ['an empty file', []],
    ['a tag without a picture', id3(3, title)],
    ['FLAC without a picture', flac()],
    ['a WAV without a tag', wav([]).slice(0, 24)],
    ['a picture in another format', id3(3, frame('APIC', picture(text('GIF89a----------'))))],
    [
      'a link in place of a picture',
      id3(3, frame('APIC', picture(text('http://example.com/a.jpg')))),
    ],
    ['a frame longer than the tag', id3(3, [...text('APIC'), ...u32(9_999), 0, 0, 1, 2])],
    ['a FLAC picture cut short', flac(flacBlock(PNG).slice(0, 60))],
    ['an MP4 with a broken size', [...box('ftyp', text('M4A 0000')), ...u32(3), ...text('moov')]],
  ])('finds nothing in %s', async (_name, bytes) => {
    expect(await find(bytes)).toBeNull()
  })

  it('ignores a picture over the limit of a cover', async () => {
    const block = flacBlock([...PNG])
    const big = new Uint8Array(MAX_COVER_BYTES + 1)
    big.set(PNG)
    const head = block.slice(0, block.length - PNG.length - 4)
    const size = head.length + 4 + big.length
    const bytes = [...text('fLaC'), 0x86, ...u32(size).slice(1), ...head, ...u32(big.length)]
    const file = new File([new Uint8Array(bytes), big], 'song.flac')
    expect(await findEmbeddedCover(file)).toBeNull()
  })

  it('ignores a picture the browser cannot draw', async () => {
    vi.stubGlobal('createImageBitmap', vi.fn().mockRejectedValue(new Error('broken')))
    expect(await find(m4a(JPEG))).toBeNull()
  })
})
