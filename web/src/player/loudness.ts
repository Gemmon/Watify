/** How fast the lights follow the music, in ms: quick enough to see, too slow to flash. */
const FOLLOW_MS = 130

/**
 * How loud a track is at a place in it, 0 to 1 against its own quiet and loud parts. Read from
 * the waveform's peaks, so the audio itself need not go through Web Audio, which would mute a
 * stream whose server sends no CORS headers.
 */
export function loudnessOf(peaks: number[] | null): (part: number) => number {
  if (!peaks || peaks.length === 0) return () => 0.5
  const sorted = [...peaks].sort((a, b) => a - b)
  const at = (part: number) => sorted[Math.floor(part * (sorted.length - 1))] ?? 0
  const quiet = at(0.1)
  const range = at(0.95) - quiet
  if (range < 0.02) return () => 0.5
  return (part) => {
    const place = Math.min(1, Math.max(0, part)) * (peaks.length - 1)
    const index = Math.floor(place)
    const from = peaks[index] ?? 0
    const value = from + ((peaks[index + 1] ?? from) - from) * (place - index)
    return Math.min(1, Math.max(0, (value - quiet) / range))
  }
}

/** One step of `level` towards `target` after `elapsedMs`. */
export function follow(level: number, target: number, elapsedMs: number): number {
  return level + (target - level) * (1 - Math.exp(-Math.max(0, elapsedMs) / FOLLOW_MS))
}
