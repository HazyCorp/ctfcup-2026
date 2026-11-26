import { date } from '../../ui';
import { type Row } from '../shared/types';
import { units } from '../shared/labels';
import { quantity, money } from '../shared/format';

export function Readiness({
  analysis,
  selectTask,
}: {
  analysis: Row;
  selectTask: (id: string) => void;
}) {
  return (
    <section className="restore-readiness" aria-label="Проверка готовности">
      <div className={'restore-readiness-head ' + (analysis.ready ? 'is-ready' : 'has-issues')}>
        <span className="restore-signal" aria-hidden="true" />
        <div>
          <h3>{analysis.ready ? 'План готов к согласованию' : 'Нужно устранить замечания'}</h3>
          <p>
            {analysis.ready
              ? 'Бригады, техника, зависимости и запасы проверены.'
              : `Проверка нашла замечаний: ${analysis.issues.length}.`}
          </p>
        </div>
      </div>

      {analysis.issues.length > 0 && (
        <ul className="restore-issues">
          {analysis?.issues.map((issue: Row, index: number) => (
            <li key={index}>
              {issue.task_id && (
                <button className="text-button" onClick={() => selectTask(issue.task_id)}>
                  {issue.task_title}
                </button>
              )}

              <span>{issue.message}</span>
              {issue.shortage != null && <strong>Дефицит: {quantity(issue.shortage)}</strong>}
            </li>
          ))}
        </ul>
      )}

      <dl className="restore-facts">
        <div>
          <dt>Материалы по плану</dt>
          <dd>{money(analysis.planned_cost)}</dd>
        </div>
        <div>
          <dt>Бюджет</dt>
          <dd>{money(analysis.budget)}</dd>
        </div>
        <div>
          <dt>Остаток бюджета</dt>
          <dd className={analysis.budget_remaining < 0 ? 'restore-shortage' : ''}>
            {money(analysis.budget_remaining)}
          </dd>
        </div>
        <div>
          <dt>Расчётное окончание цепочки</dt>
          <dd>{date(analysis.estimated_finish)}</dd>
        </div>
      </dl>

      {analysis.materials.length > 0 && (
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Материал / склад</th>
                <th>Нужно</th>
                <th>Свободно</th>
                <th>Резерв плана</th>
                <th>Дефицит</th>
              </tr>
            </thead>

            <tbody>
              {analysis.materials.map((m: Row) => (
                <tr key={m.warehouse_id + m.material_id}>
                  <td>
                    {m.material_name}
                    <small className="restore-cell-note">
                      {m.warehouse_name} · {units[m.unit]}
                    </small>
                  </td>
                  <td>{quantity(m.required)}</td>
                  <td>{quantity(m.available)}</td>
                  <td>{quantity(m.own_reserved)}</td>
                  <td className={m.shortage > 0 ? 'restore-shortage' : ''}>
                    {quantity(m.shortage)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
