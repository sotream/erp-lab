import { useState, type ComponentProps } from 'react';
import { CSPProvider } from '@base-ui/react/csp-provider';
import { Select as BS } from '@base-ui/react/select';
import { Icon } from '@erp/icons';

export type SelectOption = { value: string; label: string; disabled?: boolean };

type Props = Omit<ComponentProps<'button'>, 'value' | 'onChange' | 'children' | 'type'> & {
  options: SelectOption[];
  value: string;
  onValueChange: (value: string) => void;
  /** Shown while `value` is "" and no option has the value "". */
  placeholder?: string;
  name?: string;
  required?: boolean;
};

/**
 * The one dropdown of the app (Base UI Select, A6a tokens). `value` and `onValueChange` use "" for "no choice", as a
 * native select did; an option may carry "" (e.g. "All"). The list is portaled into the enclosing modal <dialog>
 * when there is one: a top-layer dialog hides anything portaled to <body>. Base UI injects no <style> element
 * (CSPProvider), so the strict style-src stays.
 */
export function Select({
  options,
  value,
  onValueChange,
  placeholder,
  name,
  required,
  disabled,
  className,
  ...trigger
}: Props) {
  const [container, setContainer] = useState<HTMLElement | undefined>();
  const selected = options.some((o) => o.value === value) ? value : null;
  return (
    <CSPProvider disableStyleElements>
      <BS.Root
        items={options}
        value={selected}
        onValueChange={(v) => onValueChange(v ?? '')}
        name={name}
        required={required}
        disabled={disabled}
        modal={false}
      >
        <BS.Trigger
          {...trigger}
          ref={(el) => setContainer(el?.closest('dialog') ?? undefined)}
          className={className ? `ui-select-trigger ${className}` : 'ui-select-trigger'}
        >
          <BS.Value placeholder={placeholder} className="ui-select-value" />
          <BS.Icon className="ui-select-icon">
            <Icon name="chevron-down" />
          </BS.Icon>
        </BS.Trigger>
        <BS.Portal container={container}>
          <BS.Positioner
            className="ui-select-positioner"
            sideOffset={4}
            collisionPadding={8}
            alignItemWithTrigger={false}
          >
            <BS.Popup className="ui-select-content">
              <BS.List className="ui-select-viewport">
                {options.map((o) => (
                  <BS.Item
                    key={o.value}
                    value={o.value}
                    label={o.label}
                    disabled={o.disabled}
                    className="ui-select-item"
                  >
                    <BS.ItemText>{o.label}</BS.ItemText>
                    <BS.ItemIndicator className="ui-select-check">
                      <Icon name="check" />
                    </BS.ItemIndicator>
                  </BS.Item>
                ))}
              </BS.List>
            </BS.Popup>
          </BS.Positioner>
        </BS.Portal>
      </BS.Root>
    </CSPProvider>
  );
}
