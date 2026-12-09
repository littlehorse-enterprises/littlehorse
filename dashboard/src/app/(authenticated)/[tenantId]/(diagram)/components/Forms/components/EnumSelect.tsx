import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { InlineEnumDef } from 'littlehorse-client/proto'
import { forwardRef } from 'react'

const UNSET_VALUE = '\0'

type EnumSelectProps = {
  inlineEnumDef: InlineEnumDef
  value: string
  onValueChange: (value: string) => void
  id?: string
  disabled?: boolean
  allowClear?: boolean
  className?: string
  placeholder?: string
}

export const EnumSelect = forwardRef<HTMLButtonElement, EnumSelectProps>(
  (
    {
      inlineEnumDef,
      value,
      onValueChange,
      id,
      disabled,
      allowClear = false,
      className,
      placeholder = 'Select a value',
    },
    ref
  ) => (
    <Select value={value} onValueChange={next => onValueChange(next === UNSET_VALUE ? '' : next)} disabled={disabled}>
      <SelectTrigger id={id} ref={ref} className={className}>
        <SelectValue placeholder={placeholder} />
      </SelectTrigger>
      <SelectContent>
        {allowClear && (
          <>
            <SelectItem value={UNSET_VALUE} className="text-muted-foreground focus:text-muted-foreground">
              {placeholder}
            </SelectItem>
            <div role="separator" className="my-1 border-b border-border" />
          </>
        )}
        {inlineEnumDef.members.map(member => (
          <SelectItem key={member.name} value={member.name}>
            {member.name}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  )
)

EnumSelect.displayName = 'EnumSelect'
