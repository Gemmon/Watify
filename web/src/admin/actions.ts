import type { ModAction, QueueItem, TargetType } from '../api/generated'

/** One button on a queue item: what it does, to which target, and the question it asks first. */
export interface ActionSpec {
  key: string
  label: string
  action: ModAction
  targetType: TargetType
  targetId: string
  question: string
}

const NOUN: Record<TargetType, string> = {
  track: 'track',
  comment: 'comment',
  playlist: 'playlist',
  user: 'profile',
}

/**
 * The moderation actions that fit a queue item and its target's state (D-043): an action
 * that does not fit the type is 422 and one the state does not allow is 409, so only
 * offer what can work. Warning or banning the owner acts on the user, not the content.
 */
export function actionsFor(item: QueueItem): ActionSpec[] {
  const { target_type: type, target_id: id, target_state: state } = item
  const noun = NOUN[type]
  const specs: ActionSpec[] = []
  const add = (
    action: ModAction,
    label: string,
    question: string,
    on: { type: TargetType; id: string } = { type, id },
  ) => {
    specs.push({
      key: `${action}:${on.type}`,
      label,
      action,
      targetType: on.type,
      targetId: on.id,
      question,
    })
  }

  if (type === 'track' || type === 'comment' || type === 'playlist') {
    if (state === 'removed') {
      add('restore', `Restore ${noun}`, `Restore this ${noun} so it is visible again?`)
    } else {
      add(
        'remove',
        `Remove ${noun}`,
        `Remove this ${noun}? Everyone but its owner stops seeing it.`,
      )
    }
  }
  if (type === 'track') {
    if (state === 'held_for_review') {
      add('restore', 'Approve held track', 'Clear the hold and let the track go on?')
    }
    add(
      'uphold_copyright_strike',
      'Uphold copyright strike',
      'Record a copyright strike against the track owner and remove the track? The third strike bans uploads.',
    )
  }
  if (type === 'user') {
    add('clear_profile', 'Clear profile', 'Clear this profile’s bio and avatar?')
    if (state === 'banned') {
      add('restore', 'Lift ban', 'Lift the ban on this account?')
    } else {
      add('warn', 'Warn user', 'Record a warning against this user?')
      add('ban', 'Ban user', 'Ban this account? It is signed out everywhere and cannot sign in.')
    }
  } else if (item.target_owner_id) {
    const owner = { type: 'user', id: item.target_owner_id } as const
    add('warn', 'Warn owner', `Record a warning against the owner of this ${noun}?`, owner)
    add(
      'ban',
      'Ban owner',
      `Ban the owner of this ${noun}? The account is signed out everywhere and cannot sign in.`,
      owner,
    )
  }
  return specs
}
