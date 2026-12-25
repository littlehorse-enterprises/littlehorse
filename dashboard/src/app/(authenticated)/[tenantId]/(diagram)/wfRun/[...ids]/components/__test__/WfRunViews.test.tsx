import { getWfRun, type WfRunResponse } from '@/app/actions/getWfRun'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import {
  LHStatus,
  NodeRun,
  TaskNode,
  ThreadRun,
  Timestamp,
  WfRun as WfRunProto,
  WfSpec,
} from 'littlehorse-client/proto'
import { SWRConfig } from 'swr'
import { WfRun } from '../WfRun'

jest.mock('../../../../components/Sidebar', () => ({ Sidebar: () => <div>Step details</div> }))
jest.mock('../../../../components/Diagram', () => ({ Diagram: () => <div>Workflow graph</div> }))
jest.mock('../../../../hooks/useModal', () => ({
  useModal: () => ({ setModal: jest.fn(), setShowModal: jest.fn() }),
}))
jest.mock('../Variables', () => ({ Variables: () => null }))
jest.mock('../ChildWorkflows', () => ({ ChildWorkflows: () => null }))
jest.mock('@/app/actions/getWfRun', () => ({ getWfRun: jest.fn() }))
jest.mock('@/contexts/WhoAmIContext', () => ({ useWhoAmI: () => ({ tenantId: 'test-tenant' }) }))
let params = new URLSearchParams()
jest.mock('next/navigation', () => ({ useSearchParams: () => params }))

global.ResizeObserver = class {
  observe() {}
  disconnect() {}
  unobserve() {}
}

const time = (milliseconds: number) => Timestamp.fromDate(new Date(milliseconds))
const names = Array.from({ length: 5 }, (_, position) => `step-${position}`)
const response = (steps: number): WfRunResponse => ({
  wfRun: {
    ...WfRunProto.create({ id: { id: 'order' }, status: LHStatus.RUNNING, startTime: time(0) }),
    threadRuns: [
      {
        ...ThreadRun.create({ number: 0, threadSpecName: 'main', status: LHStatus.RUNNING }),
        nodeRuns: names.slice(0, steps).map((nodeName, position) =>
          NodeRun.create({
            id: { threadRunNumber: 0, position },
            nodeName,
            status: LHStatus.COMPLETED,
            arrivalTime: time(position * 1000),
            endTime: time(position * 1000 + 500),
          })
        ),
      },
    ],
  },
  wfSpec: WfSpec.create({
    entrypointThreadName: 'main',
    threadSpecs: {
      main: { nodes: { 'step-4': { node: { oneofKind: 'task', task: TaskNode.create() } } } },
    },
  }),
  variables: [],
  variablesTooLarge: false,
})
const step = (name: string) => screen.queryByRole('treeitem', { name: new RegExp(`^${name},`) })

it('keeps the current run on screen while a newly selected step loads, then opens it in the diagram', async () => {
  jest.mocked(getWfRun).mockResolvedValue(response(5))
  const view = () => (
    <SWRConfig value={{ dedupingInterval: 0 }}>
      <WfRun {...response(2)} />
    </SWRConfig>
  )
  const { rerender } = render(view())
  fireEvent.mouseDown(screen.getByRole('tab', { name: 'Execution timeline' }))
  await waitFor(() => expect(step('step-4')).toBeInTheDocument())

  let finish = (_: WfRunResponse) => {}
  jest.mocked(getWfRun).mockReturnValue(new Promise(resolve => (finish = resolve)))
  params = new URLSearchParams('threadRunNumber=0&node=step-4&nodeRunPosition=4')
  rerender(view())
  expect(step('step-4')).toHaveAttribute('aria-selected', 'true')
  await act(async () => finish(response(5)))

  fireEvent.click(screen.getByRole('button', { name: 'Show in diagram' }))
  expect(screen.getByText('Workflow graph')).toBeInTheDocument()
})
