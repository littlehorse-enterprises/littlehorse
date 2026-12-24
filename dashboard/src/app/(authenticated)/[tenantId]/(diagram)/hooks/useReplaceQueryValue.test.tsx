import { renderHook } from '@testing-library/react'
import { useReplaceQueryValue } from './useReplaceQueryValue'

jest.mock('next/navigation', () => ({
  usePathname: () => '/default/wfRun/order',
  useSearchParams: () => new URLSearchParams('threadRunNumber=1&node=process&nodeRunPosition=2&view=run'),
}))

it('clears a timeline step when moving to another thread', () => {
  const { result } = renderHook(useReplaceQueryValue)
  expect(result.current('threadRunNumber', '3')).toBe('/default/wfRun/order?threadRunNumber=3&view=run')
})
