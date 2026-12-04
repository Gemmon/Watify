import { describe, expect, it } from 'vitest'
import { passwordIsValid, passwordRules } from './password'

describe('password rules (D-034)', () => {
  it('accepts a password with every kind of character', () => {
    expect(passwordIsValid('Abcdef1!')).toBe(true)
  })

  it.each([
    ['Ab1!', 'length'],
    ['ABCDEF1!', 'lower'],
    ['abcdef1!', 'upper'],
    ['Abcdefg!', 'digit'],
    ['Abcdefg1', 'symbol'],
  ])('rejects %s because of the %s rule', (password, ruleId) => {
    expect(passwordIsValid(password)).toBe(false)
    expect(passwordRules(password).find((rule) => rule.id === ruleId)?.met).toBe(false)
  })

  it('counts a space as a symbol, like the API', () => {
    expect(passwordIsValid('Abcdef1 ')).toBe(true)
  })

  it('rejects more than 128 characters', () => {
    expect(passwordIsValid('Aa1!' + 'x'.repeat(125))).toBe(false)
  })
})
