import { useTranslation } from 'react-i18next'
import { useNavigate } from '@tanstack/react-router'
import { useState, type SyntheticEvent } from 'react'
import { Icon } from './icons'
import { Input } from './ui/input'

/** The quick search above every page; Enter opens the search page, which has the filters. */
export function SearchBox() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [value, setValue] = useState('')

  function submit(event: SyntheticEvent) {
    event.preventDefault()
    const q = value.trim()
    if (!q) return
    setValue('')
    void navigate({ to: '/search', search: { q } })
  }

  return (
    <form
      role="search"
      aria-label={t('searchBox.quickSearch')}
      onSubmit={submit}
      className="relative"
    >
      <Icon
        name="search"
        className="pointer-events-none absolute top-1/2 left-3.5 size-4 -translate-y-1/2 text-muted-foreground"
      />
      <Input
        type="search"
        aria-label={t('searchBox.searchForTracksAndPeople')}
        placeholder={t('searchBox.searchForTracksAndPeople')}
        value={value}
        onChange={(event) => {
          setValue(event.target.value)
        }}
        className="rounded-full pl-10 placeholder:text-muted-foreground"
      />
    </form>
  )
}
