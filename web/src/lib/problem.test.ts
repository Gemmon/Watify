import { describe, expect, it } from 'vitest'
import { problemMessage } from './problem'

describe('problemMessage', () => {
  it('shows field messages before the generic detail of a 422 validation problem', () => {
    expect(
      problemMessage({
        type: 'about:blank',
        status: 422,
        title: 'Validation error',
        detail: 'The request is not valid.',
        errors: [{ msg: 'Use a shorter title.' }, { msg: 'Enter a valid email address.' }],
      }),
    ).toBe('Use a shorter title. Enter a valid email address.')
  })
})
