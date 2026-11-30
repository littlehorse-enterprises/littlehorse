import { Comparator, Edge, ThreadSpec, VariableAssignment, VariableMutation } from 'littlehorse-client/proto'
import {
  formatNodeOutputSourceLabel,
  getEdgeOperandDisplayText,
  getOperandDisplayText,
  getTruthyConditionDisplayText,
  hasResolvedNodeOutput,
  getNodeRunTransitions,
  isNopConditionalBranch,
  parseEdgeCondition,
} from './edgeConditionDisplay'

import { conditionLabelParts, edgeLabelSize } from './edgeLabel'
import { extractEdges } from './extractEdges'

const nodeOutput: VariableAssignment = {
  source: { oneofKind: 'nodeOutput', nodeOutput: { nodeName: '1-greet-TASK' } },
  path: { oneofKind: undefined },
} as VariableAssignment

const variable = (name: string): VariableAssignment =>
  ({ source: { oneofKind: 'variableName', variableName: name }, path: { oneofKind: undefined } }) as VariableAssignment

const literal = (str: string): VariableAssignment =>
  ({
    source: { oneofKind: 'literalValue', literalValue: { value: { oneofKind: 'str', str } } },
    path: { oneofKind: undefined },
  }) as VariableAssignment

describe('formatNodeOutputSourceLabel', () => {
  it('extracts the task name from TASK node ids', () => {
    expect(formatNodeOutputSourceLabel('1-greet-TASK')).toBe('greet')
    expect(formatNodeOutputSourceLabel('2-fetch-address-TASK')).toBe('fetch-address')
  })

  it('returns the original name for other node types', () => {
    expect(formatNodeOutputSourceLabel('2-nop-NOP')).toBe('2-nop-NOP')
  })
})

describe('hasResolvedNodeOutput', () => {
  it('is true when a runtime value exists', () => {
    expect(
      hasResolvedNodeOutput(nodeOutput, {
        nodeOutputValues: { '1-greet-TASK': { value: { oneofKind: 'str', str: 'hi' } } },
      })
    ).toBe(true)
  })

  it('is false without runtime context', () => {
    expect(hasResolvedNodeOutput(nodeOutput)).toBe(false)
  })
})

describe('isNopConditionalBranch', () => {
  it('is true when a nop has several edges and one is conditional', () => {
    expect(
      isNopConditionalBranch([
        { edgeCondition: { oneofKind: 'condition', condition: variable('enabled') } },
        { edgeCondition: { oneofKind: undefined } },
      ])
    ).toBe(true)
  })

  it('is false for a single outgoing edge', () => {
    expect(
      isNopConditionalBranch([{ edgeCondition: { oneofKind: 'condition', condition: variable('enabled') } }])
    ).toBe(false)
  })
})

describe('parseEdgeCondition', () => {
  it('parses legacy comparator conditions', () => {
    const parsed = parseEdgeCondition({
      oneofKind: 'legacyCondition',
      legacyCondition: { left: nodeOutput, comparator: Comparator.EQUALS, right: literal('hi') },
    })
    expect(parsed?.leftOperand).toEqual(nodeOutput)
    expect(parsed?.operatorSymbol).toBe('==')
  })

  it('parses expression conditions', () => {
    const parsed = parseEdgeCondition({
      oneofKind: 'condition',
      condition: {
        source: {
          oneofKind: 'expression',
          expression: {
            lhs: variable('score'),
            rhs: literal('10'),
            operation: { oneofKind: 'comparator', comparator: Comparator.LESS_THAN },
          },
        },
        path: { oneofKind: undefined },
      } as VariableAssignment,
    })
    expect(parsed?.operatorSymbol).toBe('<')
    expect(parsed?.isTruthyCheck).toBeUndefined()
  })

  it('parses BOOL variable truthiness conditions', () => {
    const parsed = parseEdgeCondition({ oneofKind: 'condition', condition: variable('enabled') })
    expect(parsed?.isTruthyCheck).toBe(true)
    expect(getTruthyConditionDisplayText(variable('enabled'))).toBe('enabled')
  })

  it('is null without a condition', () => {
    expect(parseEdgeCondition({ oneofKind: undefined })).toBeNull()
    expect(parseEdgeCondition(undefined)).toBeNull()
  })
})

describe('operand display text', () => {
  it('formats variable comparisons without WfSpec braces', () => {
    expect(getEdgeOperandDisplayText(variable('tier'))).toBe('tier')
  })

  it('prefers the source label when requested', () => {
    expect(getOperandDisplayText(nodeOutput, undefined, { preferSourceLabel: true })).toBe('greet')
  })

  it('shows the resolved output when runtime context is provided', () => {
    expect(
      getEdgeOperandDisplayText(nodeOutput, {
        nodeOutputValues: { '1-greet-TASK': { value: { oneofKind: 'str', str: 'hello there, Obi-Wan' } } },
      })
    ).toBe('hello there, Obi-Wan')
  })
})

describe('getNodeRunTransitions', () => {
  const visit = (nodeName: string, position: number) => ({
    nodeName,
    id: { position, threadRunNumber: 0 },
  })

  it('does not infer a loop return from a previously visited entry', () => {
    const transitions = getNodeRunTransitions([
      visit('entry', 0),
      visit('loop-entry', 1),
      visit('loop-check', 2),
      visit('exit', 3),
    ])
    expect(transitions?.get('loop-check')).toEqual(new Set(['exit']))
  })

  it('follows numeric positions across lexical scan order and retains repeated transitions', () => {
    const transitions = getNodeRunTransitions([
      visit('loop-entry', 10),
      visit('loop-check', 11),
      visit('exit', 12),
      visit('loop-check', 9),
    ])
    expect(transitions?.get('loop-check')).toEqual(new Set(['exit', 'loop-entry']))
  })

  it('does not join visits across gaps', () => {
    expect(getNodeRunTransitions([visit('check', 9), visit('exit', 11)])?.get('check')).toBeUndefined()
  })
})

test.each([false, true])('keeps an unlabeled fallback in server order, with mutation %s', hasMutation => {
  const mutation = VariableMutation.create({ lhsName: 'attempts' })
  const outgoingEdges = [
    Edge.create({
      sinkNodeName: 'retry',
      edgeCondition: { oneofKind: 'condition', condition: variable('can-retry') },
    }),
    Edge.create({
      sinkNodeName: 'retry-limit',
      edgeCondition: { oneofKind: 'condition', condition: variable('at-limit') },
    }),
    Edge.create({ sinkNodeName: 'exit', variableMutations: hasMutation ? [mutation] : [] }),
  ]
  const edges = extractEdges(
    ThreadSpec.create({ nodes: { check: { outgoingEdges, node: { oneofKind: 'nop', nop: {} } } } })
  )
  expect(edges.map(edge => edge.target)).toEqual(['retry', 'retry-limit', 'exit'])
  expect(edges.map(edge => conditionLabelParts(edge.data!).map(part => part.text))).toEqual([
    ['If', 'can-retry'],
    ['If', 'at-limit'],
    [],
  ])
  expect(edges[2].data?.variableMutations).toEqual(hasMutation ? [mutation] : [])
  expect(edgeLabelSize(edges[2].data)).toEqual(hasMutation ? { w: 16, h: 16 } : undefined)
})
