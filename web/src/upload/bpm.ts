/** A BPM as people read it: a whole number, or one decimal after a correction. */
export function formatBpm(bpm: number): string {
  return String(Number(bpm.toFixed(1)))
}
