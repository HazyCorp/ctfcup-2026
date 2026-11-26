import { useState } from 'react';
import { useApi } from '../../api';
import { date, ErrorMessage } from '../../ui';
import { type Row } from '../shared/types';
import { Status, QueryState } from '../shared/presentation';
import { useData, root } from '../shared/queries';
import { useArchivePage } from '../../portal/shared/queries';
import { ArchivePages } from '../../portal/shared/Loading';
import { quantity, money, download, requirementLabel } from '../shared/format';

function MaterialSources({ planId, materialId }: { planId: string; materialId: string }) {
  const page = useArchivePage('restoration/plans/' + planId + '/report?material_id=' + materialId);
  return (
    <QueryState query={page}>
      <ul>
        {page.data?.items.map((s) => (
          <li key={s.id}>Работа {s.sequence} · {requirementLabel(s)} · расход {quantity(s.consumed)}</li>
        ))}
      </ul>
      <ArchivePages query={page} label="Страницы расхода материала" chronological={false} />
    </QueryState>
  );
}

export function PlanReport({ planId }: { planId: string }) {
  const { request } = useApi();
  const query = useData('/plans/' + planId + '/report');

  const [material, setMaterial] = useState('');
  const [error, setError] = useState<unknown>();

  async function exportFile() {
    try {
      const response = await request(root + '/plans/' + planId + '/export');

      if (!response.ok) throw new Error('Не удалось выгрузить отчёт');

      download(await response.blob(), 'restoration-' + planId + '.csv');
    } catch (e) {
      setError(e);
    }
  }

  const report = query.data;

  return (
    <QueryState query={query}>
      {report && (
        <>
          <div className="restore-subheading">
            <h3>Итоги восстановления</h3>
            <button onClick={exportFile}>Скачать отчёт CSV</button>
          </div>

          <ErrorMessage error={error} />
          <dl className="restore-facts restore-report-facts">
            <div>
              <dt>Принято работ</dt>
              <dd>
                {report.totals.completed_tasks} из {report.totals.total_tasks}
              </dd>
            </div>
            <div>
              <dt>Общая готовность</dt>
              <dd>{report.totals.progress}%</dd>
            </div>
            <div>
              <dt>Плановая стоимость материалов</dt>
              <dd>{money(report.planned_cost)}</dd>
            </div>
            <div>
              <dt>Фактический расход материалов</dt>
              <dd>{money(report.actual_cost)}</dd>
            </div>
            <div>
              <dt>Плановые трудозатраты бригад</dt>
              <dd>{quantity(report.totals.planned_minutes)} мин</dd>
            </div>
            <div>
              <dt>Фактическое время работ</dt>
              <dd>{quantity(report.totals.actual_minutes)} мин</dd>
            </div>
          </dl>

          {report.closure_report && (
            <div className="restore-prose">
              <h3>Итог координатора</h3>
              <p>{report.closure_report}</p>
            </div>
          )}

          <h3>Материалы</h3>
          {report.materials.length ? (
            <div className="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>Материал</th>
                    <th>Запланировано</th>
                    <th>Израсходовано</th>
                    <th>Фактическая стоимость</th>
                  </tr>
                </thead>

                <tbody>
                  {report.materials.map((r: Row) => (
                    <tr key={r.id}>
                      <td>
                        <button type="button" aria-expanded={material === r.id}
                          onClick={() => setMaterial(material === r.id ? '' : r.id)}>
                          {r.name} · {r.sku}
                        </button>
                        {r.labels_from_directory && <small>Включает обозначения из текущего справочника</small>}
                        {material === r.id && <MaterialSources planId={planId} materialId={r.id} />}
                      </td>
                      <td>{quantity(r.planned_quantity)}</td>
                      <td>{quantity(r.consumed_quantity)}</td>
                      <td>{money(r.actual_cost)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : (
            <p className="muted">Материалы не предусмотрены.</p>
          )}

          <h3 className="restore-section">Участие бригад</h3>
          {report.crews.length ? (
            <div className="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>Бригада / руководитель</th>
                    <th>Работ принято</th>
                    <th>План, мин</th>
                    <th>Факт, мин</th>
                  </tr>
                </thead>

                <tbody>
                  {report.crews.map((c: Row) => (
                    <tr key={c.task_ids[0]}>
                      <td>
                        {c.name || 'Бригада ' + c.id}
                        <small className="restore-cell-note">
                          {c.roster_source === 'unrecorded'
                            ? 'Состав на начало работы неизвестен'
                            : c.roster_source === 'cancelled'
                              ? 'Работа отменена до начала'
                              : `${c.roster_source === 'planned' ? 'По плану' : 'На начало работы'} · ${c.leader_name} · ${c.headcount} чел.`}
                        </small>
                      </td>
                      <td>
                        {c.completed} / {c.tasks}
                      </td>
                      <td>{quantity(c.planned_minutes)}</td>
                      <td>{quantity(c.actual_minutes)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : (
            <p className="muted">Бригады не назначены.</p>
          )}

          <h3 className="restore-section">Исполнение сроков</h3>
          <div className="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>Работа</th>
                  <th>Состояние</th>
                    <th>Отчёт передал</th>
                  <th>Принята</th>
                  <th>Опоздание, мин</th>
                </tr>
              </thead>

              <tbody>
                {report.tasks.map((t: Row) => (
                  <tr key={t.id}>
                    <td>
                      {t.sequence}. {t.title}
                    </td>
                    <td>
                      <Status value={t.status} />
                    </td>
                    <td>
                      {t.reported_by_name || '—'}
                      <small className="restore-cell-note">{date(t.finished_at)}</small>
                    </td>
                    <td>
                      {t.accepted_by_name || '—'}
                      <small className="restore-cell-note">{date(t.accepted_at)}</small>
                    </td>
                    <td>{t.delay_minutes == null ? '—' : quantity(t.delay_minutes)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </>
      )}
    </QueryState>
  );
}
