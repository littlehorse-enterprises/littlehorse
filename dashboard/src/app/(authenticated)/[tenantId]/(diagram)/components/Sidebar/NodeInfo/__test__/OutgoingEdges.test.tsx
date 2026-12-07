import { fireEvent, render, screen } from '@testing-library/react'
import '@testing-library/jest-dom'
import { Edge } from 'littlehorse-client/proto'
import { useDiagram } from '../../../../hooks/useDiagram'
import { OutgoingEdges } from '../OutgoingEdges'

jest.mock('../../../../hooks/useDiagram', () => ({ useDiagram: jest.fn() }))
jest.mock('../Mutations', () => ({ Mutations: () => null }))
const mockedUseDiagram = useDiagram as jest.Mock

const GROUP = 'handler:5-fail-task-TASK:0'
const nodes = [{ id: '1-value-TASK' }, { id: `${GROUP}/0-entrypoint-ENTRYPOINT` }, { id: `${GROUP}/1-value-TASK` }]

const selectAfterClick = (selectedNode: object) => {
  const setNodes = jest.fn()
  mockedUseDiagram.mockReturnValue({ nodes, setNodes, selectedNode })
  const { container } = render(<OutgoingEdges outgoingEdges={[Edge.create({ sinkNodeName: '1-value-TASK' })]} />)
  expect(screen.getByText('1-value-TASK')).toBeInTheDocument()
  fireEvent.click(container.querySelector('svg.cursor-pointer')!)
  return setNodes.mock.calls[0][0]
    .filter((node: { selected: boolean }) => node.selected)
    .map((n: { id: string }) => n.id)
}

test("a node inside an inlined handler links to its sink in the same handler, not the parent's same-named node", () => {
  expect(selectAfterClick({ id: `${GROUP}/0-entrypoint-ENTRYPOINT`, data: { groupId: GROUP } })).toEqual([
    `${GROUP}/1-value-TASK`,
  ])
})

test("a node of the open thread links to that thread's sink", () => {
  expect(selectAfterClick({ id: '0-entrypoint-ENTRYPOINT', data: {} })).toEqual(['1-value-TASK'])
})
