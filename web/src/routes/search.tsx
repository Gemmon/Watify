import { createFileRoute, useNavigate } from '@tanstack/react-router'
import { parseSearch } from '../lib/search-params'
import { SearchPage } from '../search/SearchPage'

export const Route = createFileRoute('/search')({
  validateSearch: parseSearch,
  component: Search,
})

function Search() {
  const params = Route.useSearch()
  const navigate = useNavigate()
  return (
    <SearchPage
      params={params}
      onSearch={(search, options) => {
        void navigate({ to: '/search', search, replace: options?.replace ?? false })
      }}
    />
  )
}
