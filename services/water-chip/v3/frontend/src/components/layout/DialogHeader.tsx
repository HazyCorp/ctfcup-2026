interface DialogHeaderProps {
  title: string;
  subtitle?: string;
}

export default function DialogHeader({ title, subtitle }: DialogHeaderProps) {
  return (
    <header className="wc-dialog-header">
      <h1 className="wc-dialog-title">{title}</h1>
      {subtitle ? <p className="wc-dialog-subtitle">{subtitle}</p> : null}
    </header>
  );
}
