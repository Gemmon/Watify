import { useTranslation } from 'react-i18next'
import { useQuery } from '@tanstack/react-query'
import { createFileRoute, notFound } from '@tanstack/react-router'
import { getLegalDocument } from '../api/generated'
import { Markdown } from '../lib/markdown'
import { problemMessage } from '../lib/problem'

const DOCS = ['terms', 'privacy', 'copyright'] as const
type Doc = (typeof DOCS)[number]

/** The legal texts (D-029), served by `GET /legal/{doc}`: terms, privacy and copyright policy. */
export const Route = createFileRoute('/legal/$doc')({
  beforeLoad: ({ params }) => {
    if (!(DOCS as readonly string[]).includes(params.doc)) notFound({ throw: true })
  },
  component: Legal,
})

function Legal() {
  const { t, i18n } = useTranslation()
  const doc = Route.useParams().doc as Doc
  const text = useQuery({
    queryKey: ['legal', doc],
    queryFn: async () => (await getLegalDocument({ path: { doc }, throwOnError: true })).data,
  })
  if (text.isPending) return <p role="status">{t('common.loading')}</p>
  if (text.isError) {
    return (
      <p role="alert" className="text-danger">
        {problemMessage(text.error)}
      </p>
    )
  }
  return (
    <>
      {i18n.language !== 'en' && (
        <p className="mb-4 text-sm text-muted-foreground">{t('legal.englishOnly')}</p>
      )}
      <article lang="en">
        <Markdown source={text.data.content} />
      </article>
    </>
  )
}
