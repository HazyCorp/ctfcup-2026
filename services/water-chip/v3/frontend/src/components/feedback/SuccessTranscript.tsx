interface SuccessTranscriptProps {
  message: string | null;
}

export default function SuccessTranscript({ message }: SuccessTranscriptProps) {
  if (!message) {
    return null;
  }
  return (
    <div className="wc-transcript wc-transcript-success" role="status">
      {message}
    </div>
  );
}
