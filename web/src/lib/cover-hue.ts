import { useQuery } from '@tanstack/react-query'
import { coverArt } from './cover-art'

/** The hue of the accent amber, for a cover without a colour of its own. */
export const ACCENT_HUE = 75

const SAMPLE = 32
const BINS = 24
/** OKLab chroma under which a pixel counts as grey. */
const GREY = 0.04
/** A cover with fewer coloured pixels than this is a grey one. */
const MIN_COLOURED = 0.05

function linear(channel: number): number {
  const value = channel / 255
  return value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4
}

/**
 * The hue (OKLCH degrees) that most of the picture's colour has, or null for a grey picture.
 * Pixels vote with their chroma, so a vivid motif beats a large, nearly grey background.
 */
export function dominantHue(rgba: ArrayLike<number>): number | null {
  const bins = Array.from({ length: BINS }, () => ({ a: 0, b: 0, weight: 0 }))
  let coloured = 0
  for (let i = 0; i + 3 < rgba.length; i += 4) {
    const red = linear(rgba[i] ?? 0)
    const green = linear(rgba[i + 1] ?? 0)
    const blue = linear(rgba[i + 2] ?? 0)
    // sRGB to OKLab: https://bottosson.github.io/posts/oklab/
    const l = Math.cbrt(0.4122214708 * red + 0.5363325363 * green + 0.0514459929 * blue)
    const m = Math.cbrt(0.2119034982 * red + 0.6806995451 * green + 0.1073969566 * blue)
    const s = Math.cbrt(0.0883024619 * red + 0.2817188376 * green + 0.6299787005 * blue)
    const a = 1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s
    const b = 0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s
    const chroma = Math.hypot(a, b)
    if (chroma < GREY) continue
    coloured += 1
    const turn = (Math.atan2(b, a) / (2 * Math.PI) + 1) % 1
    const bin = bins[Math.floor(turn * BINS)]
    if (!bin) continue
    bin.a += a
    bin.b += b
    bin.weight += chroma
  }
  if (coloured < (rgba.length / 4) * MIN_COLOURED) return null
  const top = bins.reduce((best, bin) => (bin.weight > best.weight ? bin : best))
  return ((((Math.atan2(top.b, top.a) * 180) / Math.PI) % 360) + 360) % 360
}

async function readHue(url: string): Promise<number> {
  // Past the cache: the <img> of the same address was stored without CORS headers, and a
  // canvas may only be read when the picture came with them.
  const response = await fetch(url, { cache: 'no-store' })
  if (!response.ok) return ACCENT_HUE
  const picture = await createImageBitmap(await response.blob())
  const canvas = document.createElement('canvas')
  canvas.width = SAMPLE
  canvas.height = SAMPLE
  const context = canvas.getContext('2d', { willReadFrequently: true })
  if (!context) return ACCENT_HUE
  context.drawImage(picture, 0, 0, SAMPLE, SAMPLE)
  picture.close()
  return dominantHue(context.getImageData(0, 0, SAMPLE, SAMPLE).data) ?? ACCENT_HUE
}

/** The hue of a track's cover, or null while an uploaded one is still being read. */
export function useCoverHue(
  trackId: string,
  coverUrl: string | null | undefined,
  coverVersion?: string | null,
): number | null {
  const uploaded = useQuery({
    queryKey: ['cover-hue', trackId, coverVersion ?? null],
    enabled: Boolean(coverUrl),
    queryFn: () => readHue(coverUrl ?? ''),
    staleTime: Infinity,
    retry: false,
  })
  if (!coverUrl) return coverArt(trackId).hue
  return uploaded.isError ? ACCENT_HUE : (uploaded.data ?? null)
}
