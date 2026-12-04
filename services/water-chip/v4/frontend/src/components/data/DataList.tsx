import type { ReactNode } from 'react';

export interface DataListItem {
  label: string;
  value: ReactNode;
}

export default function DataList({ items }: { items: DataListItem[] }) {
  return (
    <dl className="wc-datalist">
      {items.map((item) => (
        <div key={item.label} style={{ display: 'contents' }}>
          <dt>{item.label}</dt>
          <dd>{item.value}</dd>
        </div>
      ))}
    </dl>
  );
}
