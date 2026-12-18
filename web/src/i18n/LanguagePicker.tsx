import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { updateMe } from '../api/generated'
import { Select } from '../components/ui/select'
import { useCurrentUserId, userIdFromToken } from '../lib/current-user'
import { ME_KEY } from '../lib/me'
import { problemMessage } from '../lib/problem'
import { accessTokenNow, isSignedIn, useSignedIn } from '../lib/session'
import {
  changeLanguage,
  currentLanguage,
  isLanguage,
  languages,
  loadLanguage,
  rememberLanguage,
} from './index'

export function LanguagePicker() {
  const { t } = useTranslation()
  const id = useId()
  const signedIn = useSignedIn()
  const userId = useCurrentUserId()
  const queryClient = useQueryClient()
  const save = useMutation({
    mutationFn: async (locale: keyof typeof languages) => {
      // Load the catalog before persisting a choice that this client cannot display.
      await loadLanguage(locale)
      const profile = signedIn
        ? (await updateMe({ body: { locale }, throwOnError: true })).data
        : null
      return { locale, profile, owner: userId, wasSignedIn: signedIn }
    },
    onSuccess: async ({ locale, profile, owner, wasSignedIn }) => {
      if (wasSignedIn !== isSignedIn() || userIdFromToken(accessTokenNow()) !== owner) return
      if (profile) {
        const queryKey = [...ME_KEY, owner]
        await queryClient.cancelQueries({ queryKey, exact: true })
        queryClient.setQueryData(queryKey, profile)
      }
      rememberLanguage(locale)
      await changeLanguage(locale)
    },
  })
  return (
    <div className="flex flex-wrap items-center gap-2">
      <label htmlFor={id}>{t('settings.language')}</label>
      <Select
        id={id}
        className="w-auto max-w-full"
        disabled={save.isPending}
        value={currentLanguage()}
        onChange={(event) => {
          const value = event.target.value
          if (isLanguage(value)) save.mutate(value)
        }}
      >
        {Object.entries(languages).map(([code, name]) => (
          <option key={code} value={code} lang={code}>
            {name}
          </option>
        ))}
      </Select>
      {save.isError && (
        <p role="alert" className="text-danger">
          {problemMessage(save.error)}
        </p>
      )}
    </div>
  )
}
