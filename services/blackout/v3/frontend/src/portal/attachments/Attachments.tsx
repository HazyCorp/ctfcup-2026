import { type FormEvent } from 'react';
import { useApi } from '../../api';
import { Badge, ErrorMessage } from '../../ui';
import { useArchivePage, useSave } from '../shared/queries';
import { type Row } from '../shared/types';
import { ArchivePages, Loading } from '../shared/Loading';

export function Attachments({
  owner,
  id,
  onUploaded,
}: {
  owner: string;
  id: string;
  onUploaded?: (r: Row) => void;
}) {
  const { api, request } = useApi();
  const q = useArchivePage(`files?owner_type=${owner}&owner_id=${id}`),
    save = useSave();

  async function upload(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();

    const form = e.currentTarget,
      file = (form.elements.namedItem('file') as HTMLInputElement).files?.[0];

    if (!file) return;

    await save.run(async () => {
      const data = await api(`/api/files?owner_type=${owner}&owner_id=${id}`, {
        method: 'POST',
        body: file,
        headers: {
          'Content-Type': file.type || 'application/octet-stream',
          'X-File-Name': encodeURIComponent(file.name),
        },
      });

      onUploaded?.(data);
      form.reset();
    });
  }

  async function download(file: Row) {
    await save.run(async () => {
      const r = await request(`/api/files/${file.id}/content`);

      if (!r.ok) throw new Error('Не удалось скачать вложение. Проверьте доступность хранилища.');

      const url = URL.createObjectURL(await r.blob()),
        a = document.createElement('a');

      a.href = url;
      a.download = file.filename;
      a.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    });
  }

  return (
    <section style={{ marginTop: 24 }}>
      <h3>Вложения</h3>
      <Loading q={q} />
      <div className="timeline">
        {q.data?.items.map((f) => (
          <article key={f.id}>
            <div className="actions">
              <button
                className="text-button"
                disabled={f.status !== 'ready'}
                onClick={() => download(f)}
              >
                {f.filename}
              </button>

              <Badge value={f.status} />
            </div>

            <small>{Math.ceil(f.size_bytes / 1024)} КБ</small>
          </article>
        ))}
      </div>

      <ArchivePages query={q} label="Страницы вложений" />
      <form onSubmit={upload} style={{ marginTop: 12 }}>
        <label>
          Добавить файл (до 20 МБ)
          <input name="file" type="file" required />
        </label>

        <ErrorMessage error={save.error} />
        <button disabled={save.pending}>{save.pending ? 'Загрузка…' : 'Загрузить файл'}</button>
      </form>
    </section>
  );
}
