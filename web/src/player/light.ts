/** Up to this height above the player the light lies over the page, higher up behind it. */
export const FRONT = 76

/** How far the light reaches in from a side of the page, in px, where there is room for it. */
const SIDE_REACH = 280
/** Half the width of the peak at the playhead, in px. */
const PEAK = 16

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
  const reach = Math.max(1, Math.min(SIDE_REACH, margin))
  const side = (distance: number, phase: number) => {
    const near = Math.max(0, 1 - distance / reach)
    const sway = 0.04 * Math.sin(time * 0.9 + phase)
    return height * (0.42 + 0.22 * level + sway) * near ** 1.7
  }
  const waves =
    7 + 5 * level + (2 + 3 * level) * Math.sin(x / 95 + time * 1.1) * Math.sin(x / 41 - time * 0.7)
  const peak =
    playheadX === null ? 0 : (20 + 26 * level) * Math.exp(-(((x - playheadX) / PEAK) ** 2) / 2)
  return side(x, 0) + side(width - x, 2) + waves + peak
}
