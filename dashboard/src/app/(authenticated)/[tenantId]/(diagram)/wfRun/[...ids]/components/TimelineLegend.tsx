import { Button } from '@/components/ui/button'
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover'
import { CircleXIcon, InfoIcon } from 'lucide-react'
import { ReactNode } from 'react'
import { LHStatus } from 'littlehorse-client/proto'
import { WF_RUN_STATUS } from '../../../components/Sidebar/Components/StatusColor'
import { statusLabel } from './executionTimelineData'

const LegendSymbol = ({ children }: { children: ReactNode }) => (
  <span className="relative h-5 w-10 shrink-0" aria-hidden="true">
    {children}
  </span>
)

const ENTRIES: { title: string; description: string; symbol: ReactNode }[] = [
  {
    title: 'Working',
    description: 'A task worker ran this step, including time queued',
    symbol: <span className="absolute inset-x-1 top-[3px] h-3.5 rounded-[3px] bg-green-500" />,
  },
  {
    title: 'Waiting',
    description: 'An event, timer, person or child threads',
    symbol: <span className="absolute inset-x-1 top-[3px] h-3.5 rounded-[3px] border border-green-400 bg-green-100" />,
  },
  {
    title: 'Thread',
    description: 'Its span, with its steps drawn on it while collapsed',
    symbol: (
      <>
        <span className="absolute inset-x-1 top-1/2 h-px bg-green-500/60" />
        <span className="absolute left-3 top-[5px] h-2.5 w-4 rounded-[3px] bg-green-500" />
      </>
    ),
  },
  {
    title: 'For-each threads',
    description: 'First thread start to last thread end',
    symbol: (
      <>
        <span className="absolute inset-x-1 top-[5px] h-2.5 rounded-[3px] border border-green-400 bg-green-100" />
        <span className="absolute left-[2px] top-[6px] h-2 w-2 rotate-45 rounded-[1px] bg-green-500" />
      </>
    ),
  },
  {
    title: 'Instant step',
    description: 'Finished as it started',
    symbol: <span className="absolute left-4 top-[6px] h-2 w-2 rotate-45 rounded-[1px] bg-green-500" />,
  },
  {
    title: 'Failed',
    description: 'Where the step failed, with its error',
    symbol: (
      <span className="absolute left-3 top-0.5 grid h-4 w-4 place-items-center rounded-full bg-yellow-200 text-yellow-600">
        <CircleXIcon className="h-3 w-3" strokeWidth={2.5} />
      </span>
    ),
  },
  {
    title: 'Now',
    description: 'Running steps grow until they finish',
    symbol: (
      <>
        <span className="absolute inset-y-0 right-1 w-3 bg-muted" />
        <span className="absolute left-1 right-4 top-[3px] h-3.5 rounded-l-[3px] border border-blue-400 bg-blue-100" />
        <span className="absolute inset-y-0 right-4 w-px bg-blue-500" />
      </>
    ),
  },
]

export const TimelineLegend = () => (
  <Popover>
    <PopoverTrigger asChild>
      <Button variant="outline" size="sm" aria-label="Timeline legend" className="gap-2">
        <InfoIcon aria-hidden="true" />
        Legend
      </Button>
    </PopoverTrigger>
    <PopoverContent align="end" className="w-[360px] max-w-[calc(100vw-2rem)] p-4" aria-label="Timeline legend">
      <h3 className="text-sm font-medium">Legend</h3>
      <ul className="mt-3 space-y-2.5">
        {ENTRIES.map(({ title, description, symbol }) => (
          <li key={title} className="flex items-center gap-3">
            <LegendSymbol>{symbol}</LegendSymbol>
            <div className="min-w-0">
              <p className="text-xs font-medium">{title}</p>
              <p className="text-[11px] leading-tight text-muted-foreground">{description}</p>
            </div>
          </li>
        ))}
      </ul>
      <ul className="mt-3 flex flex-wrap gap-2 border-t pt-3">
        {Object.entries(WF_RUN_STATUS).map(([status, { Icon, backgroundColor, textColor }]) => (
          <li
            key={status}
            className={`flex items-center gap-1 rounded px-1.5 py-0.5 text-xs capitalize ${backgroundColor} ${textColor}`}
          >
            <Icon className="h-3 w-3" aria-hidden />
            {statusLabel(Number(status))}
          </li>
        ))}
      </ul>
      <p className="mt-2 text-xs text-muted-foreground">
        Entrypoint, exit and branch steps are hidden unless they fail or start a thread.
      </p>
    </PopoverContent>
  </Popover>
)
