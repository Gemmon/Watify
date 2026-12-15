/** FNV-1a: small and stable, enough to spread the colours. */
function hash(seed: string): number {
  let value = 2166136261
  for (let i = 0; i < seed.length; i++) {
    value ^= seed.charCodeAt(i)
    value = Math.imul(value, 16777619)
  }
  return value >>> 0
}

/** Shapes and colours of a generated cover, in a 100 by 100 box. The same seed gives the same art. */
export function coverArt(seed: string) {
  const h = hash(seed)
  const hue = h % 360
  // The second hue sits 30 to 109 degrees away: related to the first, but not the same.
  const bandHue = (hue + 30 + ((h >>> 9) % 80)) % 360
  const count = 5 + ((h >>> 17) % 4)
  const step = 150 / count
  return {
    /** The hue of the rings, for what should match the cover. */
    hue: bandHue,
    base: `oklch(0.36 0.11 ${String(hue)})`,
    band: `oklch(0.58 0.15 ${String(bandHue)})`,
    core: `oklch(0.86 0.13 ${String((bandHue + 25) % 360)})`,
    x: 18 + ((h >>> 3) % 64),
    y: 18 + ((h >>> 11) % 64),
    coreRadius: step * 0.45,
    rings: Array.from({ length: count }, (_, index) => ({
      radius: step * (count - index),
      opacity: 0.35 + (index / count) * 0.65,
    })),
  }
}
