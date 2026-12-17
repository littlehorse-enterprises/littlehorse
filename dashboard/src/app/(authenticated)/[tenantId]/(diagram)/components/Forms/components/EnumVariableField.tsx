import { getPrimitiveFormDefaultValue, getTypedVariableValueFromTypeDef } from '@/app/utils'
import { Field, FieldError } from '@/components/ui/field'
import { cn } from '@/components/utils'
import { TypeDefinition, VariableValue, WfRunVariableAccessLevel } from 'littlehorse-client/proto'
import { CircleAlert } from 'lucide-react'
import { FC, useEffect, useMemo } from 'react'
import { Controller, useFormContext, useWatch } from 'react-hook-form'
import { SelectEnum } from './SelectEnum'
import { TypeDefinitionBadge } from './TypeDefinitionBadge'
import VariableFieldHeader from './VariableFieldHeader'

export type EnumTypeDef = TypeDefinition & {
  definedType: Extract<TypeDefinition['definedType'], { oneofKind: 'inlineEnumDef' }>
}

type EnumVariableFieldProps = {
  name: string
  fieldId?: string
  typeDef: EnumTypeDef
  required?: boolean
  accessLevel?: WfRunVariableAccessLevel
  description?: string
  masked?: boolean
  disabled?: boolean
  defaultValue?: VariableValue
  includeDefaultValue?: boolean
  onTypedValueChange?: (value?: VariableValue) => void
}

export const EnumVariableField: FC<EnumVariableFieldProps> = ({
  name,
  fieldId = name,
  typeDef,
  required = false,
  accessLevel,
  description,
  masked,
  disabled = false,
  defaultValue,
  includeDefaultValue = false,
  onTypedValueChange,
}) => {
  const { control, getFieldState, setValue, formState } = useFormContext()
  const value = useWatch({ name: fieldId, control })
  const fieldError = getFieldState(fieldId, formState).error
  const defaultFormValue = useMemo(() => {
    const parsed = getPrimitiveFormDefaultValue(defaultValue)
    return typeof parsed === 'string' ? parsed : undefined
  }, [defaultValue])

  useEffect(() => {
    if (disabled || value !== undefined || defaultFormValue === undefined) return
    setValue(fieldId, defaultFormValue, { shouldDirty: false })
  }, [defaultFormValue, disabled, fieldId, setValue, value])

  useEffect(() => {
    if (!onTypedValueChange) return
    if (disabled || value === undefined || value === '') {
      onTypedValueChange(undefined)
      return
    }
    if (!includeDefaultValue && !getFieldState(fieldId).isDirty) {
      onTypedValueChange(undefined)
      return
    }

    try {
      onTypedValueChange(getTypedVariableValueFromTypeDef(typeDef, String(value)))
    } catch {
      onTypedValueChange(undefined)
    }
  }, [disabled, fieldId, getFieldState, includeDefaultValue, onTypedValueChange, typeDef, value])

  return (
    <Field>
      <VariableFieldHeader
        name={name}
        description={description}
        typeBadge={<TypeDefinitionBadge typeDef={typeDef} />}
        accessLevel={accessLevel}
        required={required}
        masked={masked}
      />

      <Controller
        name={fieldId}
        control={control}
        rules={{
          required: !disabled && required ? `${name} is required` : false,
          validate: input => {
            if (disabled || !input) return true
            try {
              getTypedVariableValueFromTypeDef(typeDef, String(input))
            } catch (error) {
              return error instanceof Error ? error.message : 'Invalid enum value'
            }
            return true
          },
        }}
        render={({ field }) => (
          <SelectEnum
            id={fieldId}
            ref={field.ref}
            inlineEnumDef={typeDef.definedType.inlineEnumDef}
            value={field.value ?? ''}
            onValueChange={field.onChange}
            disabled={disabled}
            allowClear={!required}
            placeholder={defaultFormValue !== undefined ? 'Use default' : undefined}
            className={cn(fieldError && 'border-destructive', 'w-fit')}
          />
        )}
      />

      {fieldError && (
        <FieldError className="flex items-center gap-1 text-sm text-destructive">
          <CircleAlert size={16} />
          {String(fieldError.message)}
        </FieldError>
      )}
    </Field>
  )
}
