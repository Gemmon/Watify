import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { Field, PasswordRules } from './form'

describe('PasswordRules', () => {
  it('shows every rule and which are met', () => {
    render(<PasswordRules password="abc" />)
    expect(screen.getAllByRole('listitem')).toHaveLength(5)
    expect(screen.getByText(/A lowercase letter/)).toHaveTextContent('(met)')
    expect(screen.getByText(/An uppercase letter/)).toHaveTextContent('(not met yet)')
  })
})

describe('Field', () => {
  it('labels its input', () => {
    render(<Field label="Email" type="email" />)
    expect(screen.getByLabelText('Email')).toBeInTheDocument()
  })
})
