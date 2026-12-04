import { ApiError } from '../../api/client';

interface ErrorTranscriptProps {
  error: unknown;
  title?: string;
}

export function describeError(error: unknown): string {
  if (error instanceof ApiError) {
    return `[${error.code}] ${error.message}`;
  }
  if (error instanceof Error) {
    return error.message;
  }
  return 'Unknown station malfunction';
}

export default function ErrorTranscript({ error, title }: ErrorTranscriptProps) {
  if (!error) {
    return null;
  }
  return (
    <div className="wc-transcript wc-transcript-error" role="alert">
      {title ? `${title}\n` : ''}
      {describeError(error)}
    </div>
  );
}
