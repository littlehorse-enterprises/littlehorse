import { FailureHandlerDef, FailureHandlerDef_LHFailureType } from 'littlehorse-client/proto'

// The server's reserved ERROR names (LHConstants.RESERVED_EXCEPTION_NAMES);
// anything else is a user-defined EXCEPTION.
const ERROR_NAMES = new Set([
  'CHILD_FAILURE',
  'VAR_SUB_ERROR',
  'VAR_MUTATION_ERROR',
  'TASK_FAILURE',
  'TIMEOUT',
  'VAR_ERROR',
  'TASK_ERROR',
  'INTERNAL_ERROR',
  'USER_TASK_CANCELLED',
])

// Umbrella names a handler can catch, as FailureHandlerDefModel.doesHandle matches them.
const CAUGHT_BY: Record<string, string[]> = {
  TASK_ERROR: ['TASK_FAILURE', 'TIMEOUT'],
  VAR_ERROR: ['VAR_MUTATION_ERROR', 'VAR_SUB_ERROR'],
}

export const handlerCatches = (handler: FailureHandlerDef, failureName: string): boolean => {
  const toCatch = handler.failureToCatch
  if (toCatch.oneofKind === 'specificFailure')
    return toCatch.specificFailure === failureName || !!CAUGHT_BY[toCatch.specificFailure]?.includes(failureName)
  if (toCatch.oneofKind === 'anyFailureOfType')
    return (
      (toCatch.anyFailureOfType === FailureHandlerDef_LHFailureType.FAILURE_TYPE_ERROR) === ERROR_NAMES.has(failureName)
    )
  return true
}
