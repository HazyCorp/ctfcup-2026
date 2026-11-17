import { type ReactNode } from 'react';

export function heading(title: string, action?: ReactNode) {
  return (
    <div className="page-heading">
      <h1>{title}</h1>
      {action}
    </div>
  );
}
