const MAX_ORDER = 8
const PRECISION = 15
const BLOCK_SIZE = 4096

// Welch window. The full block is common to all channels and all but the last frame.
function makeWindow(length: number) {
  return Float64Array.from({ length }, (_, i) => 1 - ((2 * i) / (length - 1) - 1) ** 2)
}

const blockWindow = makeWindow(BLOCK_SIZE)

/** Fit predictors from one autocorrelation and quantize only the lowest estimated cost. */
export function linearPredictor(samples: Int32Array, bits: number, weighted: Float64Array) {
  const maxOrder = Math.min(MAX_ORDER, samples.length - 2)
  if (maxOrder < 1) return
  const window = samples.length === BLOCK_SIZE ? blockWindow : makeWindow(samples.length)
  for (let i = 0; i < samples.length; i++) {
    weighted[i] = (samples[i] as number) * (window[i] as number)
  }
  const correlation = new Float64Array(maxOrder + 1)
  for (let lag = 0; lag <= maxOrder; lag++) {
    let sum = 0
    for (let i = lag; i < samples.length; i++) {
      sum += (weighted[i] as number) * (weighted[i - lag] as number)
    }
    correlation[lag] = sum
  }

  const coefficients = new Float64Array(maxOrder)
  const best = new Float64Array(maxOrder)
  let bestCost = Infinity
  let bestOrder = 0
  let error = correlation[0] ?? 0
  for (let order = 1; order <= maxOrder && error > 0; order++) {
    let cross = correlation[order] ?? 0
    for (let i = 0; i < order - 1; i++) {
      cross -= (coefficients[i] ?? 0) * (correlation[order - 1 - i] ?? 0)
    }
    const reflection = cross / error
    if (Math.abs(reflection) >= 1) break
    // Update mirrored pairs together so each uses the previous order's coefficients.
    for (let left = 0, right = order - 2; left <= right; left++, right--) {
      const a = coefficients[left] ?? 0
      const b = coefficients[right] ?? 0
      coefficients[left] = a - reflection * b
      coefficients[right] = b - reflection * a
    }
    coefficients[order - 1] = reflection
    error *= 1 - reflection ** 2
    // Error is squared amplitude. Approximate residual bit rate from its RMS
    // and charge for the warm-up samples and quantized coefficients.
    const length = samples.length - order
    const cost = length * Math.log2(1 + Math.sqrt(error / length)) + order * (bits + PRECISION)
    if (cost < bestCost) {
      bestCost = cost
      bestOrder = order
      best.set(coefficients)
    }
  }
  if (bestOrder) return quantize(best.subarray(0, bestOrder))
}

function quantize(coefficients: Float64Array) {
  let peak = 0
  for (const coefficient of coefficients) peak = Math.max(peak, Math.abs(coefficient))
  const limit = 2 ** (PRECISION - 1) - 1
  const shift = Math.min(15, Math.floor(Math.log2(limit / (peak || 1))))
  const scale = 2 ** shift
  let carry = 0
  const weights = Int32Array.from(coefficients, (coefficient) => {
    carry += coefficient * scale
    const weight = Math.round(carry)
    carry -= weight
    return weight
  })
  return { weights, precision: PRECISION, shift }
}

export type LinearPredictor = ReturnType<typeof quantize>

/** A 25-bit side sample times 15-bit weights fits exactly in a JS number, including the sum. */
export function lpcResiduals(
  samples: Int32Array,
  { weights, shift }: LinearPredictor,
  residuals: Int32Array,
) {
  const order = weights.length
  const scale = 2 ** -shift
  for (let i = order; i < samples.length; i++) {
    let prediction = 0
    for (let lag = 0; lag < order; lag++) {
      prediction += (weights[lag] as number) * (samples[i - lag - 1] as number)
    }
    const residual = (samples[i] as number) - Math.floor(prediction * scale)
    if (residual <= -0x80000000 || residual > 0x7fffffff) return false
    residuals[i] = residual
  }
  return true
}
