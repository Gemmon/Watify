import { describe, expect, it } from 'vitest'
import type { ActiveDraft } from './manager'
import {
  mergeUploads,
  trackActions,
  trackEditError,
  uploadReason,
  uploadState,
  uploadsToPoll,
} from './my-uploads'
import { POLL_GIVE_UP_MS } from './poll'

const draft = (id: string, owner = 'me'): ActiveDraft => ({
  id,
  owner,
  title: id,
  sending: true,
  saving: false,
})

describe('My uploads', () => {
  it('matches local drafts by owner and id and shows only unmatched local transfers separately', () => {
    const listed = draft('listed')
    const pending = draft('pending')
    const { active, unlisted } = mergeUploads(
      [{ id: listed.id }],
      [listed, pending, draft('other', 'them')],
      'me',
    )
    expect([...active.keys()]).toEqual(['listed', 'pending'])
    expect(unlisted).toEqual([pending])
    expect(uploadState({ status: 'draft' }, active.get('listed'))).toBe('Sending audio…')
    expect(uploadState({ status: 'processing' }, active.get('listed'))).toBe('Processing')
    expect(uploadState({ status: 'ready' }, active.get('listed'))).toBe('Ready to publish')
  })

  it('offers Discard for drafts and limits Publish and playback to tracks with a stream', () => {
    expect(trackActions('draft', true)).toEqual({
      edit: false,
      discard: true,
      publish: false,
      play: false,
    })
    expect(trackActions('draft', false).edit).toBe(true)
    expect(trackActions('ready', false)).toEqual({
      edit: true,
      discard: false,
      publish: true,
      play: true,
    })
    expect(trackActions('published', false)).toEqual({
      edit: true,
      discard: false,
      publish: false,
      play: true,
    })
    expect(trackActions('rejected', false).edit).toBe(false)
    expect(trackActions('removed', false).edit).toBe(false)
  })

  it('explains rejected, failed and legacy held uploads', () => {
    expect(uploadReason({ status: 'rejected', status_reason: 'too_long' })).toContain('20 minutes')
    expect(uploadReason({ status: 'failed', status_reason: 'processing_error' })).toContain(
      'processing',
    )
    expect(uploadReason({ status: 'held_for_review', status_reason: 'duplicate' })).toContain(
      'possible duplicate',
    )
    expect(uploadReason({ status: 'held_for_review', status_reason: null })).toContain('moderator')
  })
})

describe('My uploads polling', () => {
  const startedAt = 10
  const now = startedAt + 1_000
  const context = { owner: 'me', startedAt, now, drafts: [], handoffs: [] }

  it('only watches processing tracks and drafts this owner is sending or saving', () => {
    const tracks = [
      { id: 'remote', status: 'draft' },
      { id: 'active', status: 'draft' },
      { id: 'saving', status: 'draft' },
      { id: 'other-owner', status: 'draft' },
      { id: 'idle', status: 'draft' },
      { id: 'uploaded', status: 'uploaded' },
      { id: 'processing', status: 'processing' },
      { id: 'ready', status: 'ready' },
    ] as const
    const drafts = [
      draft('active'),
      { ...draft('saving'), sending: false, saving: true },
      draft('other-owner', 'them'),
      { ...draft('idle'), sending: false },
    ]
    expect(uploadsToPoll([...tracks], { ...context, drafts }).map(({ id }) => id)).toEqual([
      'active',
      'saving',
      'uploaded',
      'processing',
    ])
  })

  it('keeps watching a stale draft after handoff and stops once it is ready', () => {
    const track = { id: 'handed-off', status: 'draft' } as const
    const handoff = { id: track.id, owner: 'me', at: now - 1 }
    expect(uploadsToPoll([track], { ...context, handoffs: [handoff] })).toEqual([track])
    expect(
      uploadsToPoll([{ ...track, status: 'ready' }], { ...context, handoffs: [handoff] }),
    ).toEqual([])
    expect(
      uploadsToPoll([track], { ...context, handoffs: [{ ...handoff, at: now - POLL_GIVE_UP_MS }] }),
    ).toEqual([])
  })

  it('stops watching at the deadline, even when processing continues', () => {
    expect(
      uploadsToPoll([{ id: 'slow', status: 'processing' }], {
        ...context,
        now: startedAt + POLL_GIVE_UP_MS,
      }),
    ).toEqual([])
  })
})

describe('track edit errors', () => {
  it.each([
    [401, 'Sign in to do this.'],
    [404, 'Track not found.'],
    [409, 'A rejected or removed track cannot be edited.'],
  ])('shows the detail for a %s response', (status, detail) => {
    expect(trackEditError({ status, title: 'Error', detail })).toBe(detail)
  })

  it('shows field validation and distinguishes an upload ban', () => {
    expect(
      trackEditError({
        status: 422,
        title: 'Validation error',
        errors: [{ msg: 'Use a shorter title.' }],
      }),
    ).toBe('Use a shorter title.')
    expect(
      trackEditError({
        status: 403,
        title: 'Uploads banned',
        type: 'https://watify.app/problems/upload-banned',
      }),
    ).toContain('editing is unavailable')
  })
})
