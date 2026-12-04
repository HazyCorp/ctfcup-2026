import { forwardRef, type ButtonHTMLAttributes } from 'react';

interface TerminalButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: 'default' | 'primary' | 'danger';
  small?: boolean;
}

const TerminalButton = forwardRef<HTMLButtonElement, TerminalButtonProps>(function TerminalButton(
  { variant = 'default', small, className, type, ...rest },
  ref,
) {
  const classes = [
    'wc-button',
    variant === 'primary' ? 'wc-button-primary' : '',
    variant === 'danger' ? 'wc-button-danger' : '',
    small ? 'wc-button-small' : '',
    className ?? '',
  ]
    .filter(Boolean)
    .join(' ');
  return <button ref={ref} type={type ?? 'button'} className={classes} {...rest} />;
});

export default TerminalButton;
