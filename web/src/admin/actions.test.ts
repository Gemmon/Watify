import { describe, expect, it } from 'vitest'
import type { QueueItem } from '../api/generated'
import { actionsFor } from './actions'

function item(overrides: Partial<QueueItem>): QueueItem {
  return {
    id: 'r1',
    kind: 'report',
    created_at: '2026-12-07T10:00:00Z',
    details: null,
    hold_reason: null,
    matched_track_id: null,
    reason: 'abuse',
    reporter_id: 'u1',
    target_id: 't1',
    target_label: 'Something',
    target_owner_id: 'owner',
    target_state: 'visible',
    target_type: 'comment',
    ...overrides,
  }
}

const labels = (queueItem: QueueItem) => actionsFor(queueItem).map((spec) => spec.label)

describe('actionsFor', () => {
  it('offers remove, then restore once it is removed, for a comment or a playlist', () => {
    expect(labels(item({ target_type: 'comment' }))).toEqual([
      'Remove comment',
      'Warn owner',
      'Ban owner',
    ])
    expect(labels(item({ target_type: 'playlist', target_state: 'removed' }))).toEqual([
      'Restore playlist',
      'Warn owner',
      'Ban owner',
    ])
  })

  it('offers approving a held track and the copyright strike', () => {
    const held = labels(
      item({ kind: 'held_track', target_type: 'track', target_state: 'held_for_review' }),
    )
    expect(held).toContain('Approve held track')
    expect(held).toContain('Uphold copyright strike')
  })

  it('acts on the owner as a user, and clears or bans a profile', () => {
    const owner = actionsFor(item({ target_type: 'comment' })).find(
      (spec) => spec.label === 'Ban owner',
    )
    expect(owner).toMatchObject({ targetType: 'user', targetId: 'owner', action: 'ban' })
    expect(labels(item({ target_type: 'user', target_owner_id: null }))).toEqual([
      'Clear profile',
      'Warn user',
      'Ban user',
    ])
    expect(labels(item({ target_type: 'user', target_state: 'banned' }))).toContain('Lift ban')
  })
})
