import { fireEvent, render, screen } from '@testing-library/react'
import { NodeProps } from 'reactflow'
import { ExceptionHandlerChip } from './ExceptionHandler'
import { ExceptionHandlerData } from '../ExceptionHandlers/exceptionHandlers'

const toggleHandler = jest.fn()
const setThread = jest.fn()
const replace = jest.fn()
jest.mock('../../hooks/useDiagram', () => ({ useDiagram: () => ({ toggleHandler, setThread }) }))
jest.mock('next/navigation', () => ({ useRouter: () => ({ replace }) }))
jest.mock('../../hooks/useReplaceQueryValue', () => ({
  useReplaceQueryValue: () => (key: string, value: string) => `?${key}=${value}`,
}))
jest.mock('reactflow', () => ({ ...jest.requireActual('reactflow'), Handle: () => null }))

beforeEach(() => jest.clearAllMocks())

it.each([false, true])('keeps the chip button interactive and keyboard reachable (cycle: %s)', cycle => {
  const data: ExceptionHandlerData = {
    groupId: 'handler:task:0',
    sourceNodeId: 'task',
    handlerIndex: 0,
    failureHandlers: [],
    handlerSpecName: 'recovery',
    catchLabel: 'ERROR',
    rethrows: false,
    cycle,
  }
  render(
    <div style={{ pointerEvents: 'none' }}>
      <ExceptionHandlerChip {...({ data } as NodeProps<ExceptionHandlerData>)} />
    </div>
  )
  const button = screen.getByRole('button')
  // React Flow disables pointer events on nonselectable node wrappers. The button must override it.
  expect(button).toHaveClass('pointer-events-auto')
  expect(button.tabIndex).toBe(0)
  button.focus()
  expect(button).toHaveFocus()
  fireEvent.click(button)
  if (cycle) {
    expect(setThread).toHaveBeenCalledWith({ name: 'recovery', number: 0 })
    expect(replace).toHaveBeenCalledWith('?thread=recovery')
    expect(toggleHandler).not.toHaveBeenCalled()
  } else {
    expect(toggleHandler).toHaveBeenCalledWith('handler:task:0')
    expect(setThread).not.toHaveBeenCalled()
  }
})
