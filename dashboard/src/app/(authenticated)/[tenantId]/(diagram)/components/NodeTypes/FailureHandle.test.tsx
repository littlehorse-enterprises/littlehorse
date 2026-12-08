import { render, screen } from '@testing-library/react'
import { FailureHandlerDef } from 'littlehorse-client/proto'
import { ReactFlowProvider } from 'reactflow'
import nodeTypes from '.'

jest.mock('../../hooks/useDiagram', () => ({ useDiagram: () => ({}) }))
jest.mock('./SelectedNode', () => ({ SelectedNode: () => null }))

test('NOPs expose a bottom failure port and hidden-handler marker alongside their normal ports', () => {
  const Nop = nodeTypes.nop
  const props = {
    id: 'route',
    type: 'nop',
    selected: false,
    zIndex: 1,
    isConnectable: false,
    xPos: 0,
    yPos: 0,
    dragging: false,
  }
  const { container, rerender } = render(
    <ReactFlowProvider>
      <Nop {...props} data={{ failureHandlers: [FailureHandlerDef.create()], handlersHidden: true }} />
    </ReactFlowProvider>
  )
  expect(container.querySelector('[data-handleid="source-failure"]')).toHaveClass('react-flow__handle-bottom')
  expect(container.querySelector('[data-handleid="source-0"]')).toHaveClass('react-flow__handle-right')
  expect(screen.getByTitle('Has exception handlers: select the node to show them')).toBeInTheDocument()
  rerender(
    <ReactFlowProvider>
      <Nop {...props} data={{ failureHandlers: [] }} />
    </ReactFlowProvider>
  )
  expect(container.querySelector('[data-handleid="source-failure"]')).toBeNull()
  expect(screen.queryByTitle('Has exception handlers: select the node to show them')).toBeNull()
})
