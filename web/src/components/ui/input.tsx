import type { InputHTMLAttributes } from 'react'
import { cn } from '../../lib/utils'
import { fieldClass } from './field-class'

export function Input({ className, ...props }: InputHTMLAttributes<HTMLInputElement>) {
  return (
    <input
      className={cn(
        fieldClass,
        'file:mr-3 file:rounded-full file:bg-muted file:px-3 file:py-1 file:font-medium',
        className,
      )}
      {...props}
    />
  )
}
