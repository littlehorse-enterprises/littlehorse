import { cn } from '@/components/utils'
import { Variable, WfRun } from 'littlehorse-client/proto'
import { WorkflowDefinition } from '@/types'
import { useRouter } from 'next/navigation'
import { FC, useMemo } from 'react'
import { useDiagram } from '../hooks/useDiagram'
import { useReplaceQueryValue } from '../hooks/useReplaceQueryValue'
import { ThreadRunPicker } from './ThreadRunPicker'

const ThreadTabList: FC<{ children: React.ReactNode; className?: string }> = ({ children, className }) => (
  <div
    role="tablist"
    aria-label="Thread selection"
    className={cn('inline-flex flex-wrap items-center gap-1 rounded-md bg-muted p-1', className)}
  >
    {children}
  </div>
)

const ThreadSpecTab: FC<{
  name: string
  isActive: boolean
  onClick: () => void
}> = ({ name, isActive, onClick }) => (
  <button
    type="button"
    role="tab"
    aria-selected={isActive}
    onClick={onClick}
    className={cn(
      'inline-flex items-center gap-1.5 rounded-sm px-3 py-1.5 text-sm font-medium transition-all',
      'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2',
      isActive
        ? 'bg-background text-foreground shadow-sm'
        : 'text-muted-foreground hover:bg-background/60 hover:text-foreground'
    )}
  >
    {name}
  </button>
)

type Props = {
  spec: WorkflowDefinition
  wfRun?: WfRun
  variables?: Variable[]
}

export const ThreadPanel: FC<Props> = ({ spec, wfRun, variables }) => {
  const { thread, setThread } = useDiagram()
  const router = useRouter()
  const replaceQuery = useReplaceQueryValue()

  const threadSpecNames = useMemo(
    () =>
      Object.keys(spec.threadSpecs).sort((a, b) => {
        if (a === spec.entrypointThreadName) return -1
        if (b === spec.entrypointThreadName) return 1
        return a.localeCompare(b)
      }),
    [spec]
  )

  if (wfRun) {
    return (
      <ThreadRunPicker
        wfRun={wfRun}
        selected={thread}
        variables={variables}
        onSelect={run => {
          setThread({ name: run.threadSpecName, number: run.number })
          router.replace(replaceQuery('threadRunNumber', String(run.number)))
        }}
      />
    )
  }

  return (
    <ThreadTabList>
      {threadSpecNames.map(name => (
        <ThreadSpecTab
          key={name}
          name={name}
          isActive={name === thread.name}
          onClick={() => {
            setThread({ name, number: 0 })
            router.replace(replaceQuery('thread', name))
          }}
        />
      ))}
    </ThreadTabList>
  )
}
