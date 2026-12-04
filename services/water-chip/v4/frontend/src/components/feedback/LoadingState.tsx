interface LoadingStateProps {
  label?: string;
}

export default function LoadingState({ label }: LoadingStateProps) {
  return (
    <div className="wc-loading" role="status">
      {label ?? 'Contacting station'}
    </div>
  );
}
