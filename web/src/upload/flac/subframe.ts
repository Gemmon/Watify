import type { BitWriter } from './bits.ts'
import { linearPredictor, lpcResiduals, type LinearPredictor } from './lpc.ts'
import { planRice, writeRice } from './rice.ts'

export function subframeWorkspace(length: number) {
  return {
    fixed: new Int32Array(length),
    lpc: new Int32Array(length),
    weighted: new Float64Array(length),
  }
}

type Subframe = { cost: number } & (
  | { kind: 'constant' }
  | { kind: 'verbatim' }
  | {
      kind: 'predictive'
      order: number
      lpc?: LinearPredictor
      rice: ReturnType<typeof planRice>
      residuals: Int32Array
    }
)

/** Compare fixed orders using mean absolute residual on a common sample range. */
function fixedOrder(samples: Int32Array, bits: number) {
  if (samples.length < 5) return 0
  const firstDifference = (samples[1] as number) - (samples[0] as number)
  const secondDifference = (samples[2] as number) - (samples[1] as number)
  let previous = samples[3] as number
  let first = previous - (samples[2] as number)
  let second = first - secondDifference
  let third = second - (secondDifference - firstDifference)
  let sum0 = 0
  let sum1 = 0
  let sum2 = 0
  let sum3 = 0
  let sum4 = 0
  for (let i = 4; i < samples.length; i++) {
    const sample = samples[i] as number
    const d1 = sample - previous
    const d2 = d1 - first
    const d3 = d2 - second
    sum0 += Math.abs(sample)
    sum1 += Math.abs(d1)
    sum2 += Math.abs(d2)
    sum3 += Math.abs(d3)
    sum4 += Math.abs(d3 - third)
    previous = sample
    first = d1
    second = d2
    third = d3
  }
  const sums = [sum0, sum1, sum2, sum3, sum4]
  let bestOrder = 0
  let bestCost = Infinity
  for (let order = 0; order < sums.length; order++) {
    const cost =
      (samples.length - order) * Math.log2(1 + (sums[order] as number) / (samples.length - 4)) +
      order * bits
    if (cost < bestCost) {
      bestCost = cost
      bestOrder = order
    }
  }
  return bestOrder
}

function planSubframe(
  samples: Int32Array,
  bits: number,
  workspace: ReturnType<typeof subframeWorkspace>,
): Subframe {
  if (samples.every((sample) => sample === samples[0])) {
    return { kind: 'constant', cost: 8 + bits }
  }

  let best: Subframe = { kind: 'verbatim', cost: 8 + samples.length * bits }
  function consider(residuals: Int32Array, order: number, lpc?: LinearPredictor) {
    const rice = planRice(residuals, order)
    const lpcBits = lpc ? 9 + lpc.precision * order : 0
    const cost = 8 + order * bits + lpcBits + rice.bits
    if (cost < best.cost) {
      best = { kind: 'predictive', cost, order, lpc, rice, residuals }
    }
  }

  const order = fixedOrder(samples, bits)
  const fixed = workspace.fixed.subarray(0, samples.length)
  fixed.set(samples)
  for (let pass = 0; pass < order; pass++) {
    for (let i = samples.length - 1; i > pass; i--) {
      fixed[i] = (fixed[i] as number) - (fixed[i - 1] as number)
    }
  }
  consider(fixed, order)
  const lpc = linearPredictor(samples, bits, workspace.weighted)
  const residuals = workspace.lpc.subarray(0, samples.length)
  if (lpc && lpcResiduals(samples, lpc, residuals)) {
    consider(residuals, lpc.weights.length, lpc)
  }
  return best
}

export function writeSubframe(
  writer: BitWriter,
  samples: Int32Array,
  bits: number,
  workspace: ReturnType<typeof subframeWorkspace>,
) {
  const plan = planSubframe(samples, bits, workspace)
  if (plan.kind === 'constant') {
    writer.write(0, 8)
    writer.write(samples[0] ?? 0, bits)
  } else if (plan.kind === 'verbatim') {
    writer.write(2, 8)
    for (const sample of samples) writer.write(sample, bits)
  } else {
    const { lpc, order } = plan
    writer.write(lpc ? (31 + order) << 1 : (8 + order) << 1, 8)
    for (let i = 0; i < order; i++) writer.write(samples[i] ?? 0, bits)
    if (lpc) {
      writer.write(lpc.precision - 1, 4)
      writer.write(lpc.shift, 5)
      for (const weight of lpc.weights) writer.write(weight, lpc.precision)
    }
    writeRice(writer, plan.residuals, plan.rice)
  }
}
