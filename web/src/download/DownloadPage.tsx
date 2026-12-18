import { useQuery } from '@tanstack/react-query'
import { useEffect, useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { getAndroidRelease, type AndroidRelease } from '../api/generated'
import { Button } from '../components/ui/button'
import {
  androidVersionName,
  isAndroidPhone,
  readEnvironment,
  rememberChoice,
} from '../lib/android-download'
import { formatDate, formatNumber } from '../lib/format'
import { problemType } from '../lib/problem'

/** The stable link: a 302 to a fresh presigned URL, so a page left open never offers a dead one. */
export const APK_LINK = '/api/app/android/apk'
const NO_RELEASE = 'https://watify.app/problems/no-android-release'
const VERIFY_COMMANDS = 'sha256sum watify.apk\napksigner verify --print-certs watify.apk'

/** Copy a value; where the clipboard is refused the value stays selectable on the page. */
function Fingerprint({ label, value }: { label: string; value: string }) {
  const { t } = useTranslation()
  const [copied, setCopied] = useState(false)
  useEffect(() => {
    if (!copied) return
    const timer = window.setTimeout(() => {
      setCopied(false)
    }, 2500)
    return () => {
      window.clearTimeout(timer)
    }
  }, [copied])
  return (
    <div className="mt-3">
      <h3 className="text-sm font-medium">{label}</h3>
      <div className="mt-1 flex items-start gap-2">
        <code className="min-w-0 flex-1 rounded-lg border border-border bg-surface px-3 py-2 font-mono text-xs break-all">
          {value}
        </code>
        <Button
          variant="outline"
          type="button"
          aria-label={t('download.copyLabel', { label })}
          onClick={() => {
            navigator.clipboard.writeText(value).then(
              () => {
                setCopied(true)
              },
              () => {
                setCopied(false)
              },
            )
          }}
        >
          {t('download.copy')}
        </Button>
        <span role="status" className="sr-only">
          {copied ? t('download.copied') : ''}
        </span>
      </div>
    </div>
  )
}

function Fact({ name, value }: { name: string; value: string }) {
  return (
    <div className="flex gap-2">
      <dt className="text-muted-foreground">{name}</dt>
      <dd className="font-medium">{value}</dd>
    </div>
  )
}

function Facts({ release }: { release: AndroidRelease }) {
  const { t } = useTranslation()
  const android = androidVersionName(release.min_sdk)
  return (
    <dl className="mt-4 flex flex-wrap gap-x-6 gap-y-1 text-sm">
      <Fact name={t('download.version')} value={release.version_name} />
      <Fact
        name={t('download.released')}
        value={formatDate(release.released_at, { dateStyle: 'long' })}
      />
      <Fact
        name={t('download.size')}
        value={t('download.sizeValue', {
          value: formatNumber(release.size_bytes / 1_000_000, { maximumFractionDigits: 1 }),
        })}
      />
      <Fact
        name={t('download.requires')}
        value={
          android
            ? t('download.requiresAndroid', { version: android })
            : t('download.requiresApi', { level: release.min_sdk })
        }
      />
    </dl>
  )
}

function ContinueLink({ next }: { next: string | undefined }) {
  const { t } = useTranslation()
  return (
    <Button variant="outline" asChild>
      <a
        href={next ?? '/'}
        onClick={() => {
          rememberChoice('browser')
        }}
      >
        {t('download.continueInTheBrowser')}
      </a>
    </Button>
  )
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="mt-8">
      <h2 className="text-lg font-semibold">{title}</h2>
      {children}
    </section>
  )
}

function Release({ release, next }: { release: AndroidRelease; next: string | undefined }) {
  const { t } = useTranslation()
  return (
    <>
      <Facts release={release} />
      {!isAndroidPhone(readEnvironment()) && (
        <p className="mt-4 rounded-xl border border-border bg-surface px-3 py-2 text-sm">
          {t('download.forAndroidPhones')}
        </p>
      )}
      <div className="mt-6 flex flex-wrap gap-3">
        <Button asChild>
          <a
            href={APK_LINK}
            onClick={() => {
              rememberChoice('app')
            }}
          >
            {t('download.downloadTheApp')}
          </a>
        </Button>
        <ContinueLink next={next} />
      </div>

      {release.notes.trim() && (
        <Section title={t('download.whatIsNew')}>
          <p className="mt-1 text-xs text-muted-foreground">{t('download.notesInEnglish')}</p>
          <p lang="en" className="mt-2 whitespace-pre-line">
            {release.notes}
          </p>
        </Section>
      )}

      <Section title={t('download.howToInstall')}>
        <ol className="mt-2 list-decimal space-y-1 pl-6">
          <li>{t('download.installOpen')}</li>
          <li>{t('download.installAllow')}</li>
          <li>{t('download.installTap')}</li>
        </ol>
      </Section>

      <Section title={t('download.playProtect')}>
        <p className="mt-2">{t('download.playProtectText')}</p>
      </Section>

      <Section title={t('download.checkTheFile')}>
        <p className="mt-2 text-sm">{t('download.checkTheFileText')}</p>
        <Fingerprint label={t('download.apkSha256')} value={release.sha256} />
        <Fingerprint label={t('download.certificateSha256')} value={release.signing_cert_sha256} />
        <pre className="mt-3 overflow-x-auto rounded-lg border border-border bg-surface px-3 py-2 font-mono text-xs">
          {VERIFY_COMMANDS}
        </pre>
      </Section>

      <Section title={t('download.updates')}>
        <p className="mt-2">{t('download.updatesText')}</p>
      </Section>
    </>
  )
}

/**
 * The Android download page (plan android-website-distribution § 7): what the latest release is,
 * how to install it and how to check it. `next` is where "Continue in the browser" goes back to.
 */
export function DownloadPage({ next }: { next?: string }) {
  const { t } = useTranslation()
  const release = useQuery({
    queryKey: ['android-release'],
    queryFn: async () => (await getAndroidRelease({ throwOnError: true })).data,
  })
  return (
    <>
      <h1 className="text-3xl font-bold">{t('download.pageTitle')}</h1>
      {release.isPending ? (
        <p className="mt-4" role="status">
          {t('common.loading')}
        </p>
      ) : release.isError ? (
        <>
          {problemType(release.error) === NO_RELEASE ? (
            <p className="mt-4" role="status">
              {t('download.notAvailableYet')}
            </p>
          ) : (
            <p className="mt-4 text-muted-foreground" role="status">
              {t('download.loadError')}
            </p>
          )}
          <div className="mt-6 flex flex-wrap gap-3">
            {problemType(release.error) !== NO_RELEASE && (
              <Button
                type="button"
                onClick={() => {
                  void release.refetch()
                }}
              >
                {t('common.retry')}
              </Button>
            )}
            <ContinueLink next={next} />
          </div>
        </>
      ) : (
        <Release release={release.data} next={next} />
      )}
    </>
  )
}
