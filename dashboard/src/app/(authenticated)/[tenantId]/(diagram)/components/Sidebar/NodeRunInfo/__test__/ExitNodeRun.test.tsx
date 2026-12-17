import { render, screen } from '@testing-library/react'
import '@testing-library/jest-dom'
import { useDiagram } from '../../../../hooks/useDiagram'
import { ExitNodeRun } from '../ExitNodeRun'

jest.mock('../../../../hooks/useDiagram', () => ({ useDiagram: jest.fn() }))
const mockedUseDiagram = useDiagram as jest.Mock

const str = (s: string) => ({ value: { oneofKind: 'str', str: s } })

describe('ExitNodeRun', () => {
  beforeEach(() =>
    mockedUseDiagram.mockReturnValue({
      thread: { name: 'entrypoint', number: 0 },
      wfRun: {
        threadRuns: [
          { number: 0, output: str('PARENT RETURN') },
          { number: 1, output: str('HANDLER RETURN') },
        ],
      },
    })
  )

  test("shows the output of the exit NodeRun's own thread, not the open one", () => {
    render(<ExitNodeRun threadRunNumber={1} />)
    expect(screen.getByText('HANDLER RETURN')).toBeInTheDocument()
    expect(screen.queryByText('PARENT RETURN')).not.toBeInTheDocument()
  })

  test('falls back to the open thread', () => {
    render(<ExitNodeRun />)
    expect(screen.getByText('PARENT RETURN')).toBeInTheDocument()
  })
})
