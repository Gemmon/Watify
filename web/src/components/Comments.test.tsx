import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { Comments } from './Comments'
import { resetSessionForTests, setSession } from '../lib/session'

const api = vi.hoisted(() => ({
  listComments: vi.fn(),
  createComment: vi.fn(),
  createReport: vi.fn(),
  deleteComment: vi.fn(),
  editComment: vi.fn(),
  blockUser: vi.fn(),
  currentTerms: vi.fn(),
  acceptTerms: vi.fn(),
}))
vi.mock('../api/generated', () => api)
vi.mock('@tanstack/react-router', () => ({
  Link: ({ children }: { children: React.ReactNode }) => <a href="/login">{children}</a>,
}))

const ME = '11111111-1111-4111-8111-111111111111'
const OWNER = '22222222-2222-4222-8222-222222222222'
const OTHER = '33333333-3333-4333-8333-333333333333'

function token(sub: string) {
  const encode = (value: object) => btoa(JSON.stringify(value)).replace(/=+$/, '')
  return `${encode({ alg: 'none' })}.${encode({ sub })}.sig`
}

function comment(id: string, author: string, body: string, parent: string | null = null) {
  return {
    id,
    track_id: 't1',
    parent_id: parent,
    author_id: author,
    author_display_name: author === ME ? 'Me' : 'Other',
    body,
    created_at: '2026-12-05T10:00:00Z',
    edited_at: null,
    removed: false,
  }
}

function page(items: object[]) {
  return Promise.resolve({ data: { items, next_cursor: null } })
}

function renderComments() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <Comments trackId="t1" ownerId={OWNER} />
    </QueryClientProvider>,
  )
}

describe('Comments', () => {
  beforeEach(() => {
    resetSessionForTests()
    Object.values(api).forEach((fn) => fn.mockReset())
  })
  afterEach(() => {
    resetSessionForTests()
  })

  it('shows comments and replies as plain text, and asks signed-out visitors to sign in', async () => {
    api.listComments.mockReturnValue(
      page([
        {
          ...comment('c1', OTHER, '<img src=x onerror=alert(1)> hi'),
          replies: [comment('c2', ME, 'A reply', 'c1')],
        },
      ]),
    )
    renderComments()
    expect(await screen.findByText('<img src=x onerror=alert(1)> hi')).toBeInTheDocument()
    expect(document.querySelector('img')).toBeNull()
    expect(screen.getByRole('list', { name: 'Replies to Other' })).toHaveTextContent('A reply')
    expect(screen.getByRole('link', { name: 'Sign in' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Report' })).toBeNull()
  })

  it('offers edit and delete on own comments, report and block on others', async () => {
    setSession(token(ME), 600)
    api.listComments.mockReturnValue(
      page([
        { ...comment('c1', ME, 'Mine'), replies: [] },
        { ...comment('c3', OTHER, 'Theirs'), replies: [] },
      ]),
    )
    renderComments()
    const mine = await screen.findByRole('article', { name: 'Comment by Me' })
    expect(within(mine).queryByRole('button', { name: 'Edit' })).toBeInTheDocument()
    expect(within(mine).queryByRole('button', { name: 'Delete' })).toBeInTheDocument()
    expect(within(mine).queryByRole('button', { name: 'Report' })).toBeNull()
    const theirs = screen.getByRole('article', { name: 'Comment by Other' })
    expect(within(theirs).queryByRole('button', { name: 'Report' })).toBeInTheDocument()
    expect(within(theirs).queryByRole('button', { name: 'Block Other' })).toBeInTheDocument()
    expect(within(theirs).queryByRole('button', { name: 'Edit' })).toBeNull()
    expect(within(theirs).queryByRole('button', { name: 'Delete' })).toBeNull()
  })

  it("lets the track owner delete another user's comment", async () => {
    setSession(token(OWNER), 600)
    api.listComments.mockReturnValue(page([{ ...comment('c3', OTHER, 'Theirs'), replies: [] }]))
    renderComments()
    const theirs = await screen.findByRole('article', { name: 'Comment by Other' })
    expect(within(theirs).queryByRole('button', { name: 'Delete' })).toBeInTheDocument()
  })

  it('posts a comment and reloads the list', async () => {
    setSession(token(ME), 600)
    api.listComments.mockReturnValue(page([]))
    api.createComment.mockResolvedValue({ data: comment('c9', ME, 'Hello') })
    renderComments()
    await userEvent.type(await screen.findByLabelText('Add a comment'), 'Hello')
    await userEvent.click(screen.getByRole('button', { name: 'Post comment' }))
    await waitFor(() => {
      expect(api.createComment).toHaveBeenCalledWith(
        expect.objectContaining({ path: { track_id: 't1' }, body: { body: 'Hello' } }),
      )
    })
    await waitFor(() => {
      expect(api.listComments).toHaveBeenCalledTimes(2)
    })
  })

  it('offers to accept the terms when posting is refused for them', async () => {
    setSession(token(ME), 600)
    api.listComments.mockReturnValue(page([]))
    api.createComment.mockRejectedValue({
      status: 403,
      title: 'Terms not accepted',
      type: 'https://watify.app/problems/terms-not-accepted',
    })
    api.currentTerms.mockResolvedValue({ data: { version: 'v2' } })
    api.acceptTerms.mockResolvedValue({})
    renderComments()
    await userEvent.type(await screen.findByLabelText('Add a comment'), 'Hello')
    await userEvent.click(screen.getByRole('button', { name: 'Post comment' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Accept the terms' }))
    await waitFor(() => {
      expect(api.acceptTerms).toHaveBeenCalledWith(
        expect.objectContaining({ body: { terms_version: 'v2' } }),
      )
    })
    expect(await screen.findByText('Terms accepted. You can post now.')).toBeInTheDocument()
  })

  it('reports a comment', async () => {
    setSession(token(ME), 600)
    api.listComments.mockReturnValue(page([{ ...comment('c3', OTHER, 'Rude'), replies: [] }]))
    api.createReport.mockResolvedValue({ data: {} })
    renderComments()
    await userEvent.click(await screen.findByRole('button', { name: 'Report' }))
    await userEvent.selectOptions(screen.getByLabelText('Why are you reporting it?'), 'spam')
    await userEvent.click(screen.getByRole('button', { name: 'Send report' }))
    await waitFor(() => {
      expect(api.createReport).toHaveBeenCalledWith(
        expect.objectContaining({
          body: { target_type: 'comment', target_id: 'c3', reason: 'spam', details: null },
        }),
      )
    })
    expect(await screen.findByRole('status')).toHaveTextContent('A moderator will look')
  })
})
