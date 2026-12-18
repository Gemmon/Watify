import type { BitWriter } from './bits.ts'

interface Partition {
  start: number
  end: number
  sum: number
  max: number
}

interface Coding extends Partition {
  parameter: number
  rawWidth?: number
}

interface RicePlan {
  parameterBits: 4 | 5
  partitionOrder: number
  partitions: Coding[]
  bits: number
}

function fold(value: number) {
  return value >= 0 ? 2 * value : -2 * value - 1
}

function partitionTree(residuals: Int32Array, order: number) {
  let levels = 0
  let size = residuals.length
  // The block must split evenly and the first partition also contains the warm-up samples.
  while (levels < 4 && size % 2 === 0 && size / 2 > order) {
    levels++
    size /= 2
  }
  const leaves = 2 ** levels
  const tree = new Map<number, Partition>()
  for (let i = 0; i < leaves; i++) {
    const start = Math.max(i * size, order)
    const end = (i + 1) * size
    let sum = 0
    let max = 0
    for (let j = start; j < end; j++) {
      const value = fold(residuals[j] ?? 0)
      sum += value
      max = Math.max(max, value)
    }
    tree.set(leaves + i, { start, end, sum, max })
  }
  for (let node = leaves - 1; node > 0; node--) {
    const left = tree.get(2 * node)
    const right = tree.get(2 * node + 1)
    if (!left || !right) throw new Error('Missing Rice partition.')
    tree.set(node, {
      start: left.start,
      end: right.end,
      sum: left.sum + right.sum,
      max: Math.max(left.max, right.max),
    })
  }
  return { tree, levels }
}

/** Estimate the best partition layout, then count its exact encoded bits. */
export function planRice(residuals: Int32Array, predictorOrder: number): RicePlan {
  const { tree, levels } = partitionTree(residuals, predictorOrder)
  let best: RicePlan | undefined
  for (const parameterBits of [4, 5] as const) {
    const escape = (1 << parameterBits) - 1
    for (let partitionOrder = 0; partitionOrder <= levels; partitionOrder++) {
      const count = 2 ** partitionOrder
      let bits = 6 // Two bits for the coding method and four for the partition order.
      const partitions: Coding[] = []
      for (let i = count; i < 2 * count; i++) {
        const part = tree.get(i)
        if (!part) throw new Error('Missing Rice partition.')
        const length = part.end - part.start
        const parameter = Math.min(
          escape - 1,
          Math.max(0, Math.floor(Math.log2(part.sum / length))),
        )
        const riceBits = length * (parameter + 1) + Math.floor(part.sum / 2 ** parameter)
        const rawWidth = 32 - Math.clz32(part.max) // Width of the signed residuals, including sign.
        const rawBits = 5 + length * rawWidth
        const useEscape = rawWidth <= 31 && rawBits < riceBits
        partitions.push(
          useEscape ? { ...part, parameter: escape, rawWidth } : { ...part, parameter },
        )
        bits += parameterBits + (useEscape ? rawBits : riceBits)
      }
      if (!best || bits < best.bits) best = { parameterBits, partitionOrder, partitions, bits }
    }
  }
  if (!best) throw new Error('No Rice coding found.')

  best.bits = 6
  for (const { start, end, parameter, rawWidth } of best.partitions) {
    best.bits += best.parameterBits
    if (rawWidth !== undefined) best.bits += 5 + (end - start) * rawWidth
    else {
      best.bits += (end - start) * (parameter + 1)
      for (let i = start; i < end; i++) best.bits += fold(residuals[i] ?? 0) >>> parameter
    }
  }
  return best
}

export function writeRice(writer: BitWriter, residuals: Int32Array, plan: RicePlan) {
  writer.write(plan.parameterBits === 4 ? 0 : 1, 2)
  writer.write(plan.partitionOrder, 4)
  for (const { start, end, parameter, rawWidth } of plan.partitions) {
    writer.write(parameter, plan.parameterBits)
    if (rawWidth !== undefined) {
      writer.write(rawWidth, 5)
      for (let i = start; rawWidth && i < end; i++) writer.write(residuals[i] ?? 0, rawWidth)
    } else {
      for (let i = start; i < end; i++) {
        const value = fold(residuals[i] ?? 0)
        writer.unary(value >>> parameter)
        writer.write(value, parameter)
      }
    }
  }
}
