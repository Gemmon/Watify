import type { SelectHTMLAttributes } from 'react'
import { cn } from '../../lib/utils'
import { fieldClass } from './field-class'

export function Select({ className, ...props }: SelectHTMLAttributes<HTMLSelectElement>) {
  return <select className={cn(fieldClass, className)} {...props} />
}
