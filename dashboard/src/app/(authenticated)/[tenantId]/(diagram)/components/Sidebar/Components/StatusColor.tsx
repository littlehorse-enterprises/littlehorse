import { LHStatus, MetadataStatus, TaskStatus, WfSpec } from 'littlehorse-client/proto'
import {
  ArchiveIcon,
  CheckIcon,
  CirclePauseIcon,
  CirclePlayIcon,
  CircleSlashIcon,
  CircleXIcon,
  EllipsisIcon,
  LoaderCircleIcon,
  TriangleAlertIcon,
} from 'lucide-react'
type Pin = {
  color: string
  Icon: React.ForwardRefExoticComponent<
    React.PropsWithoutRef<React.SVGProps<SVGSVGElement>> & {
      title?: string
      titleId?: string
    } & React.RefAttributes<SVGSVGElement>
  >
}
type WfSpecStatusProp = Record<
  WfSpec['status'],
  { backgroundColor: string; textColor: string; animate?: boolean } & Pin
>

export const WF_SPEC_STATUS: WfSpecStatusProp = {
  [MetadataStatus.ACTIVE]: {
    color: 'blue',
    textColor: 'text-blue-800',
    backgroundColor: 'bg-blue-200',
    Icon: CirclePlayIcon,
    animate: true,
  },
  [MetadataStatus.ARCHIVED]: {
    color: 'gray',
    textColor: 'text-gray-700',
    backgroundColor: 'bg-gray-200',
    Icon: ArchiveIcon,
  },
  [MetadataStatus.TERMINATING]: {
    color: 'yellow',
    textColor: 'text-yellow-800',
    backgroundColor: 'bg-yellow-200',
    Icon: LoaderCircleIcon,
  },
}
// Literal classes for the execution timeline: solid work bars, light waiting bars, thread rails.
type TimelineColors = {
  work: string
  wait: string
  waitSelected: string
  rail: string
  ring: string
  text: string
  rowTint?: string
}
type WFRunStatusProp = Record<LHStatus, { backgroundColor: string; textColor: string; timeline: TimelineColors } & Pin>
type TaskStatusProp = Record<TaskStatus, { backgroundColor: string; textColor: string } & Pin>
export const WF_RUN_STATUS: WFRunStatusProp = {
  [LHStatus.STARTING]: {
    color: 'teal',
    textColor: 'text-teal-600',
    backgroundColor: 'bg-teal-200',
    Icon: EllipsisIcon,
    timeline: {
      work: 'bg-teal-500',
      wait: 'border border-teal-400 bg-teal-100',
      waitSelected: 'border border-teal-400 bg-teal-200',
      rail: 'bg-teal-500/60',
      ring: 'ring-teal-600/50',
      text: 'text-teal-700',
    },
  },
  [LHStatus.RUNNING]: {
    color: 'blue',
    textColor: 'text-blue-600',
    backgroundColor: 'bg-blue-200',
    Icon: CirclePlayIcon,
    timeline: {
      work: 'bg-blue-500',
      wait: 'border border-blue-400 bg-blue-100',
      waitSelected: 'border border-blue-400 bg-blue-200',
      rail: 'bg-blue-500/60',
      ring: 'ring-blue-600/50',
      text: 'text-blue-700',
    },
  },
  [LHStatus.COMPLETED]: {
    color: 'green',
    textColor: 'text-green-600',
    backgroundColor: 'bg-green-200',
    Icon: CheckIcon,
    timeline: {
      work: 'bg-green-500',
      wait: 'border border-green-400 bg-green-100',
      waitSelected: 'border border-green-400 bg-green-200',
      rail: 'bg-green-500/60',
      ring: 'ring-green-600/50',
      text: 'text-green-700',
    },
  },
  [LHStatus.HALTING]: {
    color: 'orange',
    backgroundColor: 'bg-orange-200',
    textColor: 'text-orange-600',
    Icon: CircleSlashIcon,
    timeline: {
      work: 'bg-orange-500',
      wait: 'border border-orange-400 bg-orange-100',
      waitSelected: 'border border-orange-400 bg-orange-200',
      rail: 'bg-orange-500/60',
      ring: 'ring-orange-600/50',
      text: 'text-orange-700',
    },
  },
  [LHStatus.HALTED]: {
    color: 'gray',
    textColor: 'text-gray-600',
    backgroundColor: 'bg-gray-200',
    Icon: CirclePauseIcon,
    timeline: {
      work: 'bg-gray-400',
      wait: 'border border-gray-400 bg-gray-100',
      waitSelected: 'border border-gray-400 bg-gray-200',
      rail: 'bg-gray-400/70',
      ring: 'ring-gray-500/50',
      text: 'text-gray-700',
    },
  },
  [LHStatus.ERROR]: {
    color: 'yellow',
    textColor: 'text-yellow-600',
    backgroundColor: 'bg-yellow-200',
    Icon: CircleXIcon,
    timeline: {
      work: 'bg-yellow-500',
      wait: 'border border-yellow-500 bg-yellow-100',
      waitSelected: 'border border-yellow-500 bg-yellow-200',
      rail: 'bg-yellow-500',
      ring: 'ring-yellow-600/60',
      text: 'text-yellow-700',
      rowTint: 'bg-yellow-50 [--row-bg:theme(colors.yellow.50)]',
    },
  },
  [LHStatus.EXCEPTION]: {
    color: 'red',
    textColor: 'text-red-600',
    backgroundColor: 'bg-red-200',
    Icon: TriangleAlertIcon,
    timeline: {
      work: 'bg-red-500',
      wait: 'border border-red-400 bg-red-100',
      waitSelected: 'border border-red-400 bg-red-200',
      rail: 'bg-red-500/60',
      ring: 'ring-red-600/50',
      text: 'text-red-700',
      rowTint: 'bg-red-50 [--row-bg:theme(colors.red.50)]',
    },
  },
}
export const TASK_STATUS: TaskStatusProp = {
  [TaskStatus.TASK_SCHEDULED]: {
    color: 'teal',
    textColor: 'text-teal-600',
    backgroundColor: 'bg-teal-200',
    Icon: EllipsisIcon,
  },
  [TaskStatus.TASK_RUNNING]: {
    color: 'blue',
    textColor: 'text-blue-600',
    backgroundColor: 'bg-blue-200',
    Icon: CirclePlayIcon,
  },
  [TaskStatus.TASK_SUCCESS]: {
    color: 'green',
    textColor: 'text-green-600',
    backgroundColor: 'bg-green-200',
    Icon: CheckIcon,
  },
  [TaskStatus.TASK_FAILED]: {
    color: 'orange',
    backgroundColor: 'bg-orange-200',
    textColor: 'text-orange-600',
    Icon: CircleSlashIcon,
  },
  [TaskStatus.TASK_TIMEOUT]: {
    color: 'yellow',
    textColor: 'text-yellow-600',
    backgroundColor: 'bg-yellow-200',
    Icon: CircleXIcon,
  },
  [TaskStatus.TASK_OUTPUT_SERDE_ERROR]: {
    color: 'orange',
    backgroundColor: 'bg-orange-200',
    textColor: 'text-orange-600',
    Icon: CircleSlashIcon,
  },
  [TaskStatus.TASK_INPUT_VAR_SUB_ERROR]: {
    color: 'orange',
    backgroundColor: 'bg-orange-200',
    textColor: 'text-orange-600',
    Icon: CircleSlashIcon,
  },
  [TaskStatus.TASK_EXCEPTION]: {
    color: 'red',
    textColor: 'text-red-600',
    backgroundColor: 'bg-red-200',
    Icon: TriangleAlertIcon,
  },
  [TaskStatus.TASK_PENDING]: {
    color: 'blue',
    textColor: 'text-blue-600',
    backgroundColor: 'bg-blue-200',
    Icon: CirclePlayIcon,
  },
}
