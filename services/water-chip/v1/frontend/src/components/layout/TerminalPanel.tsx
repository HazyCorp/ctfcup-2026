import type { ReactNode } from 'react';

interface TerminalPanelProps {
  title?: string;
  inset?: boolean;
  children: ReactNode;
}

export default function TerminalPanel({ title, inset, children }: TerminalPanelProps) {
  return (
    <section className={`wc-panel${inset ? ' wc-panel-inset' : ''}`}>
      {title ? <h2 className="wc-panel-title">{title}</h2> : null}
      {children}
    </section>
  );
}
