import { getVariableValue } from '@/app/utils'
import { FC } from 'react'
import { useDiagram } from '../../../hooks/useDiagram'
import { NodeVariable } from '../Components/NodeVariable'

/** `threadRunNumber` is the exit NodeRun's own thread, which differs from the open one for an inlined handler. */
export const ExitNodeRun: FC<{ threadRunNumber?: number }> = ({ threadRunNumber }) => {
  const { thread, wfRun } = useDiagram()

  const number = threadRunNumber ?? thread.number
  const threadRun = wfRun?.threadRuns.find(tr => tr.number === number)
  const output = threadRun?.output

  return <NodeVariable label="Return output:" text={output ? getVariableValue(output) : 'N/A'} />
}
