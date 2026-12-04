import { useRef, useState } from 'react';
import { FieldShell } from './field';
import { describeBytes, MAX_CLASS_FILE_BYTES } from '../../api/base64';

interface FileUploadFieldProps {
  label: string;
  accept: string;
  maxBytes: number;
  error?: string;
  hint?: string;
  required?: boolean;
  onFileSelected: (file: File | null) => void;
}

export default function FileUploadField({
  label,
  accept,
  maxBytes,
  error,
  hint,
  required,
  onFileSelected,
}: FileUploadFieldProps) {
  const inputRef = useRef<HTMLInputElement>(null);
  const [selected, setSelected] = useState<File | null>(null);
  const [sizeError, setSizeError] = useState<string | null>(null);

  const handleChange = (files: FileList | null) => {
    const file = files && files.length > 0 ? files[0] : null;
    setSelected(file);
    if (file && file.size > maxBytes) {
      setSizeError(
        `File is ${describeBytes(file.size)}; the station accepts at most ${describeBytes(MAX_CLASS_FILE_BYTES)}`,
      );
      onFileSelected(null);
      return;
    }
    setSizeError(null);
    onFileSelected(file);
  };

  return (
    <FieldShell
      label={label}
      error={error ?? sizeError ?? undefined}
      hint={
        hint ??
        (selected
          ? `Selected: ${selected.name} (${describeBytes(selected.size)})`
          : `Up to ${describeBytes(maxBytes)}`)
      }
      required={required}
    >
      {(fieldId, describedBy) => (
        <input
          ref={inputRef}
          id={fieldId}
          type="file"
          accept={accept}
          className="wc-input"
          required={required}
          aria-invalid={error || sizeError ? 'true' : 'false'}
          aria-describedby={describedBy}
          onChange={(event) => handleChange(event.target.files)}
        />
      )}
    </FieldShell>
  );
}
