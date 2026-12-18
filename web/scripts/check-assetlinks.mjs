import { readFile } from 'node:fs/promises'

// The Digital Asset Links statement must name the release key's fingerprint (D-096, plan § 7).
// A key change without this file would leave the app links unverified on every device.
const certificate = new URL('../../android/release-cert.sha256', import.meta.url)
const statement = new URL('../public/.well-known/assetlinks.json', import.meta.url)
const fingerprint = /^(?:[0-9A-F]{2}:){31}[0-9A-F]{2}$/

const errors = []
const expected = (await readFile(certificate, 'utf8')).replace(/\r?\n$/, '')
if (!fingerprint.test(expected)) {
  errors.push(`android/release-cert.sha256 is not one SHA-256 fingerprint: ${expected}`)
}

const list = JSON.parse(await readFile(statement, 'utf8'))
const statements = Array.isArray(list) ? list : []
if (statements.length !== 1) errors.push('assetlinks.json must hold exactly one statement')

const [entry] = statements
const target = entry?.target ?? {}
if (JSON.stringify(entry?.relation) !== '["delegate_permission/common.handle_all_urls"]') {
  errors.push('relation must be ["delegate_permission/common.handle_all_urls"]')
}
if (target.namespace !== 'android_app') errors.push('target.namespace must be "android_app"')
if (target.package_name !== 'app.watify') errors.push('target.package_name must be "app.watify"')
if (JSON.stringify(target.sha256_cert_fingerprints) !== JSON.stringify([expected])) {
  errors.push(
    `target.sha256_cert_fingerprints must be exactly [${expected}] (android/release-cert.sha256)`,
  )
}

if (errors.length) {
  console.error(errors.map((error) => `check-assetlinks: ${error}`).join('\n'))
  process.exitCode = 1
} else {
  console.log('check-assetlinks: assetlinks.json matches android/release-cert.sha256')
}
