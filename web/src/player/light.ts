/** Up to this height above the player the light lies over the page, higher up behind it. */
export const FRONT = 110

/** The most the player's upper edge rises, in px. */
export const EDGE = 36

/**
 * The light at each side of the page: how far it reaches in where there is room, in px, and its
 * height as a part of the page's. The player's waveform ends where the right one begins: its
 * right padding in Player.tsx follows this reach.
 */
const LEFT = { reach: 270, height: 0.5, phase: 0 }
const RIGHT = { reach: 200, height: 0.58, phase: 2 }
/** With less free space than this beside the content, in px, the sides would be thin strips: none. */
const MIN_MARGIN = 96
/** Where the top of a side is, as a part of its reach: in from the edge, so it looks round. */
const CREST = 0.18
/** Half the width of the peak at the playhead, in px. */
const PEAK = 20

export interface Scene {
  width: number
  /** From the top of the page's column to the player's upper edge, in px. */
  height: number
  /** Free space beside the content, in px: the tall sides stay out of the text. */
  margin: number
  /** Where the playhead is, in px from the left; null when it cannot be measured. */
  playheadX: number | null
  /** Loudness, 0 to 1. */
  level: number
  /** Time the music has played, in seconds: it moves the waves. */
  time: number
}

/**
 * The upper edge of the light, in px above the player (D-065): high at the sides of the page,
 * low waves along the player, and a peak over the playhead.
 */
export function lightHeight(x: number, scene: Scene): number {
  const { width, height, margin, playheadX, level, time } = scene
  const side = (distance: number, { reach: most, height: part, phase }: typeof LEFT) => {
    if (margin < MIN_MARGIN) return 0
    const reach = Math.min(most, margin)
    const away = Math.abs(distance / reach - CREST) / (1 - CREST)
    if (away >= 1) return 0
    const sway = 0.04 * Math.sin(time * 0.9 + phase)
    return (height * (part + 0.22 * level + sway) * (1 + Math.cos(Math.PI * away))) / 2
  }
  const waves =
    7 + 5 * level + (2 + 3 * level) * Math.sin(x / 95 + time * 1.1) * Math.sin(x / 41 - time * 0.7)
  const peak =
    playheadX === null ? 0 : (26 + 28 * level) * Math.exp(-(((x - playheadX) / PEAK) ** 2) / 2)
  return side(x, LEFT) + side(width - x, RIGHT) + waves + peak
}

/** Half the width of the bulge of the player's edge under the playhead, in px. */
const BULGE = 44

/**
 * How far the player's upper edge rises above its box, in px: slow waves and a bulge under the
 * playhead, in the same motion as the light that stands on it. Never below the box.
 */
export function edgeHeight(x: number, { playheadX, level, time }: Scene): number {
  const waves =
    5 + 5 * level + (3 + 5 * level) * Math.sin(x / 120 - time * 1.3) * Math.sin(x / 67 + time * 0.8)
  const bulge =
    playheadX === null ? 0 : (5 + 11 * level) * Math.exp(-(((x - playheadX) / BULGE) ** 2) / 2)
  return waves + bulge
}
