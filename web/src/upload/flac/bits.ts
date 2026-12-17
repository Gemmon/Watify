/** MSB-first fields, with signed values written as their low two's complement bits. */
export class BitWriter {
  private readonly buffer: Uint8Array<ArrayBuffer>
  private length = 0

  constructor(capacity: number) {
    this.buffer = new Uint8Array(capacity)
  }

  write(value: number, width: number) {
    while (width > 0) {
      const offset = this.length % 8
      const take = Math.min(8 - offset, width)
      width -= take
      const index = this.length >>> 3
      this.buffer[index] =
        (this.buffer[index] ?? 0) | (((value >>> width) & ((1 << take) - 1)) << (8 - offset - take))
      this.length += take
    }
  }

  unary(zeros: number) {
    // The backing buffer is already zeroed.
    this.length += zeros
    this.write(1, 1)
  }

  align() {
    this.length = (this.length + 7) & ~7
  }

  bytes() {
    if (this.length > 8 * this.buffer.length) throw new Error('FLAC frame exceeds its buffer.')
    return this.buffer.subarray(0, this.length >>> 3)
  }
}

function crcTable(width: number, polynomial: number) {
  const top = 1 << (width - 1)
  const mask = (1 << width) - 1
  return Uint16Array.from({ length: 256 }, (_, byte) => {
    let crc = byte << (width - 8)
    for (let bit = 0; bit < 8; bit++) {
      crc = ((crc << 1) ^ (crc & top ? polynomial : 0)) & mask
    }
    return crc
  })
}

const crc8Table = crcTable(8, 0x07)
const crc16Table = crcTable(16, 0x8005)

export function crc8(bytes: Uint8Array) {
  let crc = 0
  for (const byte of bytes) crc = crc8Table[crc ^ byte] ?? 0
  return crc
}

export function crc16(bytes: Uint8Array) {
  let crc = 0
  for (const byte of bytes) crc = ((crc << 8) & 0xffff) ^ (crc16Table[(crc >>> 8) ^ byte] ?? 0)
  return crc
}
