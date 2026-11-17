import { useCallback, useState, type FormEvent } from 'react';
import { api, organizationId } from '../api';
import { District } from '../components/forms';
import { heading, Loading } from '../components/page';
import { Table } from '../components/table';
import { assetTypes } from '../constants';
import { useRows, useSave } from '../hooks/queries';
import { type Row } from '../types';
import { ErrorMessage, Modal } from '../ui';
import { AssetDetail } from './asset-detail';

export function Assets({ can }: { can: (role: string) => boolean }) {
  const [search, setSearch] = useState('');
  const q = useRows('assets?q=' + encodeURIComponent(search));
  const districts = useRows('districts');
  const [editing, setEditing] = useState<Row | null>();
  const [selected, setSelected] = useState<Row>();
  const save = useSave();
  const close = useCallback(() => setEditing(undefined), []);

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const f = new FormData(e.currentTarget);
    const body = {
      district_id: f.get('district_id'),
      designation: f.get('designation'),
      type: f.get('type'),
      restrictions: f.get('restrictions'),
      parameters: { ...(editing?.parameters || {}), voltage_kv: Number(f.get('voltage_kv')) },
      ...(editing ? { version: editing.version } : {}),
    };

    await save.run(
      () =>
        api(`/api/assets${editing ? '/' + editing.id : ''}`, {
          method: editing ? 'PUT' : 'POST',
          body: JSON.stringify(body),
        }),
      close,
    );
  }

  return (
    <>
      {heading(
        'Оборудование',
        can('engineer') && (
          <button className="primary" onClick={() => setEditing(null)}>
            Добавить оборудование
          </button>
        ),
      )}
      <div className="toolbar">
        <input
          aria-label="Поиск оборудования"
          placeholder="Найти по обозначению"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
        />
        <button
          disabled={save.pending}
          onClick={() =>
            save.run(async () => {
              const response = await fetch('/api/assets/export?q=' + encodeURIComponent(search), {
                headers: { 'X-Organization-Id': organizationId },
                credentials: 'same-origin',
              });

              if (!response.ok) throw new Error('Не удалось выгрузить оборудование.');

              const url = URL.createObjectURL(await response.blob());
              const link = document.createElement('a');

              link.href = url;
              link.download = 'equipment.csv';
              link.click();
              setTimeout(() => URL.revokeObjectURL(url), 1000);
            })
          }
        >
          Выгрузить CSV
        </button>
      </div>
      <ErrorMessage error={save.error} />
      <Loading q={q} />
      <Table
        rows={(q.data?.items || []).filter((a) =>
          a.designation.toLowerCase().includes(search.toLowerCase()),
        )}
        columns={[
          ['designation', 'Обозначение'],
          ['type', 'Тип', (r) => assetTypes[r.type] || r.type],
          [
            'district_id',
            'Район',
            (r) => districts.data?.items.find((d) => d.id === r.district_id)?.name || '—',
          ],
          ['version', 'Версия'],
        ]}
        onSelect={setSelected}
      />
      {selected && (
        <AssetDetail
          id={selected.id}
          close={() => setSelected(undefined)}
          edit={
            can('engineer')
              ? (r) => {
                  setSelected(undefined);
                  setEditing(r);
                }
              : undefined
          }
        />
      )}{' '}
      {editing !== undefined && (
        <Modal title={editing ? 'Редактирование оборудования' : 'Новое оборудование'} close={close}>
          <form onSubmit={submit}>
            <div className="form-grid">
              <label>
                Обозначение
                <input name="designation" required defaultValue={editing?.designation} />
              </label>
              <label>
                Тип
                <select name="type" defaultValue={editing?.type || 'switch'}>
                  {Object.entries(assetTypes).map(([k, v]) => (
                    <option key={k} value={k}>
                      {v}
                    </option>
                  ))}
                </select>
              </label>
              <District districts={districts.data?.items || []} initial={editing?.district_id} />
              <label>
                Номинальное напряжение, кВ
                <input
                  name="voltage_kv"
                  type="number"
                  step="any"
                  min="0"
                  defaultValue={editing?.parameters?.voltage_kv || 10}
                />
              </label>
              <label className="wide">
                Ограничения
                <textarea name="restrictions" defaultValue={editing?.restrictions} />
              </label>
            </div>
            <ErrorMessage error={save.error} />
            <button className="primary" disabled={save.pending}>
              {save.pending ? 'Сохранение…' : 'Сохранить оборудование'}
            </button>
          </form>
        </Modal>
      )}
    </>
  );
}
