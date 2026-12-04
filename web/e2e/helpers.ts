import { readFileSync } from 'node:fs'

/**
 * The API runs with MAIL_BACKEND=console and LOG_FORMAT=json, writing to API_LOG_FILE.
 * The console mailer logs every email with its links, so the test finds the
 * verification link there, the way a person would find it in their inbox.
 */
export function findLink(logFile: string, to: string, fragment: string): string | undefined {
  let text: string
  try {
    text = readFileSync(logFile, 'utf8')
  } catch {
    return undefined
  }
  for (const line of text.split('\n')) {
    if (!line.includes('"email"') || !line.includes(to)) continue
    try {
      const entry = JSON.parse(line) as { event?: string; to?: string; links?: string[] }
      if (entry.event !== 'email' || entry.to !== to) continue
      const link = entry.links?.find((candidate) => candidate.includes(fragment))
      if (link) return link
    } catch {
      // A log line that is not JSON (a traceback, a warning): not ours.
    }
  }
  return undefined
}
