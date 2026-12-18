import { translate } from '../i18n'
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
  const noun = translate('moderation.' + NOUN[type])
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
      add(
        'restore',
        translate('actions.restore', { value: noun }),
        translate('actions.restoreThisSoItIsVisibleAgain', { value: noun }),
      )
    } else {
      add(
        'remove',
        translate('actions.remove', { value: noun }),
        translate('actions.removeThisEveryoneButItsOwnerStops', { value: noun }),
      )
    }
  }
  if (type === 'track') {
    if (state === 'held_for_review') {
      add(
        'restore',
        translate('actions.approveHeldTrack'),
        translate('actions.clearTheHoldAndLetTheTrack'),
      )
    }
    add(
      'uphold_copyright_strike',
      translate('actions.upholdCopyrightStrike'),
      translate('actions.recordACopyrightStrikeAgainstTheTrack'),
    )
  }
  if (type === 'user') {
    add(
      'clear_profile',
      translate('actions.clearProfile'),
      translate('actions.clearThisProfileSBioAndAvatar'),
    )
    if (state === 'banned') {
      add('restore', translate('actions.liftBan'), translate('actions.liftTheBanOnThisAccount'))
    } else {
      add('warn', translate('actions.warnUser'), translate('actions.recordAWarningAgainstThisUser'))
      add('ban', translate('actions.banUser'), translate('actions.banThisAccountItIsSignedOut'))
    }
  } else if (item.target_owner_id) {
    const owner = { type: 'user', id: item.target_owner_id } as const
    add(
      'warn',
      translate('actions.warnOwner'),
      translate('actions.recordAWarningAgainstTheOwnerOf', { value: noun }),
      owner,
    )
    add(
      'ban',
      translate('actions.banOwner'),
      translate('actions.banTheOwnerOfThisTheAccount', { value: noun }),
      owner,
    )
  }
  return specs
}
