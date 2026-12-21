import type { ComponentProps } from 'react';

export type Tone = 'success' | 'warning' | 'danger' | 'info' | 'neutral' | 'accent';

/** Status pill. Its text is the content, so assistive tech reads it as before; tone and dot are CSS only. */
export function Badge({
  tone = 'neutral',
  className,
  ...rest
}: ComponentProps<'span'> & { tone?: Tone }) {
  return (
    <span {...rest} className={className ? `ui-badge ${className}` : 'ui-badge'} data-tone={tone} />
  );
}
