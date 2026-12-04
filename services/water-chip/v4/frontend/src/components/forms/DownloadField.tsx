import { useState } from 'react';
import { useAuth } from '../../auth/AuthContext';
import { triggerBrowserDownload } from '../../api/client';
import TerminalInput from './TerminalInput';
import TerminalButton from './TerminalButton';
import ErrorTranscript from '../feedback/ErrorTranscript';
import SuccessTranscript from '../feedback/SuccessTranscript';

interface DownloadFieldProps {
  defaultName: string;
}

/**
 * Free-form export download. The name is sent to the backend verbatim
 * (URL-encoded via URLSearchParams) without any client-side normalization.
 */
export default function DownloadField({ defaultName }: DownloadFieldProps) {
  const { api } = useAuth();
  const [name, setName] = useState(defaultName);
  const [busy, setBusy] = useState<'download' | 'preview' | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [preview, setPreview] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);

  const trimmed = name;

  const runDownload = async () => {
    setBusy('download');
    setError(null);
    setNotice(null);
    try {
      const { blob, fileName } = await api.downloadExport(trimmed);
      triggerBrowserDownload(blob, fileName ?? trimmed.split(/[\\/]/).pop() ?? trimmed);
      setNotice('Export downloaded.');
    } catch (err) {
      setError(err);
    } finally {
      setBusy(null);
    }
  };

  const runPreview = async () => {
    setBusy('preview');
    setError(null);
    setNotice(null);
    setCopied(false);
    try {
      const { blob } = await api.downloadExport(trimmed);
      setPreview(await blob.text());
    } catch (err) {
      setError(err);
      setPreview(null);
    } finally {
      setBusy(null);
    }
  };

  const copyPreview = async () => {
    if (preview === null) {
      return;
    }
    try {
      await navigator.clipboard.writeText(preview);
      setCopied(true);
    } catch {
      setCopied(false);
    }
  };

  return (
    <div>
      <TerminalInput
        label="Export file name"
        hint="Sent to the station verbatim. Any name the station accepts may be entered."
        value={name}
        onChange={(event) => setName(event.target.value)}
        required
        autoComplete="off"
      />
      <ErrorTranscript error={error} title="EXPORT UNAVAILABLE" />
      <SuccessTranscript message={notice} />
      <div className="wc-actions">
        <TerminalButton
          variant="primary"
          disabled={busy !== null || trimmed.length === 0}
          onClick={() => void runDownload()}
        >
          {busy === 'download' ? 'Downloading…' : 'Download export'}
        </TerminalButton>
        <TerminalButton disabled={busy !== null || trimmed.length === 0} onClick={() => void runPreview()}>
          {busy === 'preview' ? 'Loading…' : 'Preview as text'}
        </TerminalButton>
      </div>
      {preview !== null ? (
        <div style={{ marginTop: '0.75rem' }}>
          <div className="wc-mono-block" data-testid="export-preview">
            {preview}
          </div>
          <div className="wc-actions">
            <TerminalButton small onClick={() => void copyPreview()}>
              {copied ? 'Copied' : 'Copy to clipboard'}
            </TerminalButton>
            <TerminalButton small onClick={() => setPreview(null)}>
              Close preview
            </TerminalButton>
          </div>
        </div>
      ) : null}
    </div>
  );
}
