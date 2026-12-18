import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { TaskView } from './manager'
import {
  announcement,
  SIGNAL_MS,
  uploadChange,
  useUploadSignal,
  type UploadChange,
} from './upload-signal'

vi.mock('./manager', async () => {
  const { create } = await import('zustand')
  return { useUpload: create(() => ({ tasks: [] as TaskView[] })) }
})
const { useUpload } = await import('./manager')

function task(id: string, changes: Partial<TaskView> = {}): TaskView {
  return {
    id,
    name: `${id}.wav`,
    size: 100,
    title: id,
    started: true,
    queued: false,
    submitted: true,
    sending: false,
    saving: false,
    percent: 0,
    ...changes,
  }
}

describe('what counts as a change of the uploads', () => {
  it('starts when a file begins to send', () => {
    expect(uploadChange([task('a')], [task('a', { sending: true })])).toEqual({ kind: 'started' })
  })

  it('ignores progress while sending', () => {
    const before = [task('a', { sending: true, percent: 10 })]
    expect(uploadChange(before, [task('a', { sending: true, percent: 40 })])).toBeNull()
  })

  it('ignores a file that starts while another is still sending', () => {
    const before = [task('a', { sending: true }), task('b')]
    const after = [task('a', { sending: true }), task('b', { sending: true })]
    expect(uploadChange(before, after)).toBeNull()
  })

  it('says sent only when the whole batch is closed', () => {
    const open = [task('a', { sending: true }), task('b', { sending: true })]
    const one = [task('a', { closed: true, resultId: 't1' }), task('b', { sending: true })]
    const both = [
      task('a', { closed: true, resultId: 't1' }),
      task('b', { closed: true, resultId: 't2' }),
    ]
    expect(uploadChange(open, one)).toBeNull()
    expect(uploadChange(one, both)).toEqual({ kind: 'sent', count: 2 })
  })

  it('counts only the batch that has just finished as sent', () => {
    const earlier = task('a', { closed: true, resultId: 't1' })
    const before = [earlier, task('b', { sending: true })]
    const after = [earlier, task('b', { closed: true, resultId: 't2' })]
    expect(uploadChange(before, after, new Set(['a']))).toEqual({ kind: 'sent', count: 1 })
  })

  it('needs attention on an error', () => {
    expect(
      uploadChange([task('a', { sending: true })], [task('a', { error: new Error('x') })]),
    ).toEqual({
      kind: 'attention',
    })
  })

  it('needs attention when the draft is gone', () => {
    const after = [task('a', { closed: true, notice: 'Choose the file again' })]
    expect(uploadChange([task('a', { saving: true })], after)).toEqual({ kind: 'attention' })
  })

  it('turns a file down, not sent, when the server refuses it after sending', () => {
    const after = [
      task('a', { closed: true, resultId: 't1', turnedDown: true, notice: 'Too large' }),
    ]
    expect(uploadChange([task('a', { saving: true })], after)).toEqual({
      kind: 'turnedDown',
      count: 1,
    })
  })

  it('turns a file down on a quota refusal', () => {
    const after = [task('a', { closed: true, refusal: 'Quota' })]
    expect(uploadChange([task('a', { sending: true })], after)).toEqual({
      kind: 'turnedDown',
      count: 1,
    })
  })

  it('ignores a file refused as soon as it is picked', () => {
    const after = [
      task('a', { started: false, submitted: false, closed: true, refusal: 'Not audio' }),
    ]
    expect(uploadChange([], after)).toBeNull()
  })
})

describe('what a screen reader hears', () => {
  it('says sent for sent files', () => {
    expect(announcement({ kind: 'sent', count: 1 })).toBe('Upload sent')
    expect(announcement({ kind: 'sent', count: 3 })).toBe('3 uploads sent')
  })

  it('says a turned-down file was turned down, never sent', () => {
    const text = announcement({ kind: 'turnedDown', count: 1 })
    expect(text).toBe('A file was turned down')
    expect(text).not.toMatch(/sent/i)
  })

  it('says when an upload needs attention or starts', () => {
    expect(announcement({ kind: 'attention' })).toBe('Upload needs attention')
    expect(announcement({ kind: 'started' })).toBe('Upload started')
  })
})

describe('how long the hint lasts', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    useUpload.setState({ tasks: [task('a')] })
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  const set = (tasks: TaskView[]) => {
    act(() => {
      useUpload.setState({ tasks })
    })
  }
  const wait = (ms: number) => {
    act(() => {
      vi.advanceTimersByTime(ms)
    })
  }

  it('turns on at a change and off after ten seconds', () => {
    const { result } = renderHook(() => useUploadSignal())
    expect(result.current).toBeNull()
    set([task('a', { sending: true })])
    expect(result.current).toEqual({ kind: 'started' })
    wait(SIGNAL_MS - 1)
    expect(result.current).not.toBeNull()
    wait(1)
    expect(result.current).toBeNull()
  })

  it('stays off while only the percent changes', () => {
    useUpload.setState({ tasks: [task('a', { sending: true, percent: 1 })] })
    const { result } = renderHook(() => useUploadSignal())
    for (const percent of [10, 50, 90]) set([task('a', { sending: true, percent })])
    expect(result.current).toBeNull()
  })

  it('starts the ten seconds again on a new change', () => {
    const { result } = renderHook(() => useUploadSignal())
    set([task('a', { sending: true })])
    wait(8_000)
    set([task('a', { closed: true, resultId: 't1' })])
    expect(result.current).toEqual({ kind: 'sent', count: 1 })
    wait(8_000)
    expect(result.current).toEqual({ kind: 'sent', count: 1 })
    wait(2_000)
    expect(result.current).toBeNull()
  })

  it('does not count an earlier upload again when a later one is sent', () => {
    useUpload.setState({ tasks: [task('a', { sending: true })] })
    const { result } = renderHook(() => useUploadSignal())
    const first = task('a', { closed: true, resultId: 't1' })
    set([first])
    expect(result.current).toEqual({ kind: 'sent', count: 1 })
    wait(SIGNAL_MS)
    // A second upload, without "new upload" clearing the first result.
    set([first, task('b')])
    set([first, task('b', { sending: true })])
    set([first, task('b', { closed: true, resultId: 't2' })])
    expect(result.current).toEqual({ kind: 'sent', count: 1 })
  })

  it('says how many of a batch were sent when the last one of three finishes', () => {
    useUpload.setState({
      tasks: [
        task('a', { sending: true }),
        task('b', { sending: true }),
        task('c', { queued: true }),
      ],
    })
    const { result } = renderHook(() => useUploadSignal())
    const done = (id: string) => task(id, { closed: true, resultId: `t-${id}` })
    set([done('a'), task('b', { sending: true }), task('c', { sending: true })])
    expect(result.current).toBeNull()
    wait(3_000)
    set([done('a'), done('b'), task('c', { sending: true })])
    expect(result.current).toBeNull()
    wait(3_000)
    set([done('a'), done('b'), done('c')])
    expect(result.current).toEqual({ kind: 'sent', count: 3 })
  })

  it('turns on for each kind of change', () => {
    useUpload.setState({ tasks: [task('a'), task('b')] })
    const { result } = renderHook(() => useUploadSignal())
    const steps: [TaskView[], UploadChange][] = [
      [[task('a', { sending: true }), task('b')], { kind: 'started' }],
      [[task('a', { sending: true }), task('b', { error: new Error('x') })], { kind: 'attention' }],
      [
        [task('a', { sending: true }), task('b', { closed: true, refusal: 'Quota' })],
        { kind: 'turnedDown', count: 1 },
      ],
      [
        [
          task('a', { closed: true, resultId: 't1' }),
          task('b', { closed: true, refusal: 'Quota' }),
        ],
        { kind: 'sent', count: 1 },
      ],
    ]
    for (const [tasks, change] of steps) {
      wait(SIGNAL_MS)
      expect(result.current).toBeNull()
      set(tasks)
      expect(result.current).toEqual(change)
    }
  })
})
