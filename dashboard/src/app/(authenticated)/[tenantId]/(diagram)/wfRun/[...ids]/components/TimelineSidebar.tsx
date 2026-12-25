import type { WfRunResponse } from '@/app/actions/getWfRun'
import { Button } from '@/components/ui/button'
import { Workflow, X } from 'lucide-react'
import { Sidebar } from '../../../components/Sidebar'
import { DiagramProvider, type ThreadType } from '../../../context/DiagramContext'
import type { TimelineNode } from './executionTimelineData'

type Props = Pick<WfRunResponse, 'wfRun' | 'wfSpec'> & {
  selected: TimelineNode
  childThreads: number[]
  onShowInDiagram?: () => void
  onSelectThread: (thread: ThreadType) => void
  onClose: () => void
}

// A timeline step represents one particular visit to a node, including in loops.
export const TimelineSidebar = ({
  selected,
  childThreads,
  wfRun,
  wfSpec,
  onSelectThread,
  onClose,
  onShowInDiagram,
}: Props) => {
  const { nodeRun, thread: run } = selected
  const thread = { name: run.threadSpecName, number: run.number }
  const node = wfSpec.threadSpecs[thread.name]?.nodes[nodeRun.nodeName]
  if (!node) return null
  const selectedNode = {
    id: nodeRun.nodeName,
    type: node.node.oneofKind,
    position: { x: 0, y: 0 },
    data: { ...node, nodeRunsList: [nodeRun] },
  }
  return (
    <DiagramProvider
      value={{
        wfRun,
        thread,
        selectedNode,
        setThread: next => {
          const target = typeof next === 'function' ? next(thread) : next
          const named = wfRun.threadRuns.filter(t => t.threadSpecName === target.name)
          // Some links only know the ThreadSpec; in a loop, this step's own child is the one meant.
          const child =
            named.find(t => t.number === target.number) ?? named.find(t => childThreads.includes(t.number)) ?? named[0]
          if (child) onSelectThread({ name: target.name, number: child.number })
        },
        setSelectedNode: onClose,
      }}
    >
      <div
        className="min-w-0 lg:w-[330px]"
        onKeyDown={event => {
          if (event.key === 'Escape') onClose()
        }}
      >
        <div className="mb-1 flex h-8 items-center gap-1 pl-4">
          <span className="truncate text-xs text-muted-foreground">
            {thread.name} #{thread.number}
          </span>
          {onShowInDiagram && (
            <Button
              variant="ghost"
              size="sm"
              className="ml-auto h-8 gap-1.5 px-2 text-xs text-muted-foreground"
              onClick={onShowInDiagram}
            >
              <Workflow />
              Show in diagram
            </Button>
          )}
          <Button variant="ghost" size="icon" className="h-8 w-8" aria-label="Close step details" onClick={onClose}>
            <X />
          </Button>
        </div>
        <Sidebar showNodeRun />
      </div>
    </DiagramProvider>
  )
}
