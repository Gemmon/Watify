import { useTranslation } from 'react-i18next'
import licenses from '../../../docs/third-party-licenses.md?raw'
import { Markdown } from '../lib/markdown'

/** Watify's licence and its third-party notices (D-103): the text of `docs/third-party-licenses.md`. */
export function Licenses() {
  const { t, i18n } = useTranslation()
  return (
    <>
      {i18n.language !== 'en' && (
        <p className="mb-4 text-sm text-muted-foreground">{t('legal.englishOnly')}</p>
      )}
      <article lang="en">
        <Markdown source={licenses} />
      </article>
    </>
  )
}
