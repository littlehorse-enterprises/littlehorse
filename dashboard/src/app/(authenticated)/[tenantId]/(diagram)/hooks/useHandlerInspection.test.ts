import { renderHook } from '@testing-library/react'
import { useHandlerInspection } from './useHandlerInspection'
import type { NodeInContext } from '../context'
import type { ExceptionHandlerData } from '../components/ExceptionHandlers/exceptionHandlers'

it('follows initial and sidebar selections and preserves the root for inline children', () => {
  const inspect = jest.fn()
  const groups = ['first', 'second'].map(sourceNodeId => ({ sourceNodeId })) as ExceptionHandlerData[]
  const node = (id: string, groupId?: string) => ({ id, data: { groupId } }) as unknown as NodeInContext
  const { rerender } = renderHook(
    ({ selected, inspected }: { selected: NodeInContext; inspected?: string }) =>
      useHandlerInspection(selected, true, groups, inspected, inspect),
    { initialProps: { selected: node('first'), inspected: undefined as string | undefined } }
  )
  expect(inspect).toHaveBeenLastCalledWith('first')
  rerender({ selected: node('second'), inspected: 'first' })
  expect(inspect).toHaveBeenLastCalledWith('second')
  inspect.mockClear()
  rerender({ selected: node('handler:second:0/start', 'handler:second:0'), inspected: 'second' })
  expect(inspect).not.toHaveBeenCalled()
  rerender({ selected: node('finish'), inspected: 'second' })
  expect(inspect).toHaveBeenLastCalledWith(undefined)
})
