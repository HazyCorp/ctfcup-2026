import { useState } from 'react';
import { DirectoryChoices } from '../shared/presentation';
import { Modal, date } from '../../ui';
import { type Directory, type Row } from '../shared/types';
import { Form } from '../shared/Form';
import { Select, NumberField, TimeField } from '../shared/fields';
import { useOperation } from '../shared/useOperation';
import { units } from '../shared/labels';
import { lines, iso } from '../shared/format';

export type Requirement = { warehouse_id: string; material_id: string; quantity: number };

export function TaskForm({
  directory,
  plan,
  task,
  close,
}: {
  directory: Directory;
  plan: Row;
  task?: Row;
  close: () => void;
}) {
  const operation = useOperation();

  const [planVersion] = useState(plan.version);
  const [requirements, setRequirements] = useState<Requirement[]>(
    (task?.requirements || []).map((r: Row) => ({
      warehouse_id: r.warehouse_id,
      material_id: r.material_id,
      quantity: Number(r.quantity),
    })),
  );
  const [dependencies, setDependencies] = useState<string[]>(task?.dependencies || []);

  const scoped = (items: Row[]) => items.filter((i) => i.district_id === plan.district_id);
  const materials = scoped(directory.materials).filter((i) => i.active);
  const warehouses = scoped(directory.warehouses).filter((i) => i.active);

  function updateRequirement(index: number, patch: Partial<Requirement>) {
    setRequirements(requirements.map((r, i) => (i === index ? { ...r, ...patch } : r)));
  }

  async function save(v: Row) {
    const result = await operation.run(
      '/plans/' + plan.id + '/tasks' + (task ? '/' + task.id : ''),
      {
        ...v,
        version: planVersion,
        sequence: Number(v.sequence),
        duration_minutes: Number(v.duration_minutes),
        planned_start: iso(v.planned_start),
        required_skills: lines(v.required_skills),
        safety_checklist: lines(v.safety_checklist),
        dependencies,
        requirements,
      },
      task ? 'PUT' : 'POST',
    );

    if (result) close();
  }

  return (
    <Modal title={task ? 'Изменить работу' : 'Добавить работу'} close={close}>
      <Form operation={operation} submit={save} button="Сохранить работу">
        <DirectoryChoices directory={directory} kinds={['assets', 'crews', 'vehicles', 'materials', 'warehouses']} />
        <label>
          Название работы
          <input name="title" defaultValue={task?.title} maxLength={200} required />
        </label>

        <div className="form-grid">
          <NumberField
            label="Порядок в плане"
            name="sequence"
            value={task?.sequence || Math.max(0, ...plan.tasks.map((t: Row) => t.sequence)) + 1}
            min={1}
            max={10000}
          />

          <NumberField
            label="Продолжительность, мин"
            name="duration_minutes"
            value={task?.duration_minutes || 60}
            min={1}
            max={10080}
          />
        </div>

        <TimeField
          label="Начало работы"
          name="planned_start"
          value={task?.planned_start || plan.starts_at}
        />

        <p className="muted">
          Период плана: {date(plan.starts_at)} — {date(plan.deadline)}. Окончание работы
          рассчитывается по продолжительности.
        </p>

        <Select
          label="Объект работ"
          name="asset_id"
          items={scoped(directory.assets)}
          value={task?.asset_id}
          optional
        />

        <Select
          label="Бригада"
          name="crew_id"
          items={scoped(directory.crews)}
          value={task?.crew_id}
          optional
        />

        <Select
          label="Техника"
          name="vehicle_id"
          items={scoped(directory.vehicles)}
          value={task?.vehicle_id}
          optional
        />

        <label>
          Инструкции
          <textarea name="instructions" defaultValue={task?.instructions} maxLength={10000} />
        </label>
        <label>
          Требуемые допуски, по одному в строке
          <textarea
            name="required_skills"
            defaultValue={task?.required_skills?.join('\n')}
            placeholder="10 кВ"
          />
        </label>

        <label>
          Проверки перед началом, по одной в строке
          <textarea
            name="safety_checklist"
            defaultValue={task?.safety_checklist?.join('\n')}
            placeholder={'Проверить отсутствие напряжения\nУстановить заземления'}
          />
        </label>

        <fieldset>
          <legend>Предшествующие работы</legend>
          {plan.tasks
            .filter((t: Row) => t.id !== task?.id)
            .map((t: Row) => (
              <label className="checkbox" key={t.id}>
                <input
                  type="checkbox"
                  checked={dependencies.includes(t.id)}
                  onChange={(e) =>
                    setDependencies(
                      e.target.checked
                        ? [...dependencies, t.id]
                        : dependencies.filter((id) => id !== t.id),
                    )
                  }
                />
                {t.sequence}. {t.title}
              </label>
            ))}

          {plan.tasks.filter((t: Row) => t.id !== task?.id).length === 0 && (
            <p className="muted">Других работ в плане пока нет.</p>
          )}
        </fieldset>

        <fieldset>
          <legend>Материалы</legend>
          {requirements.map((r, i) => (
            <div className="restore-requirement" key={i}>
              <label>
                Склад материала {i + 1}
                <select
                  value={r.warehouse_id}
                  required
                  onChange={(e) => updateRequirement(i, { warehouse_id: e.target.value })}
                >
                  <option value="">Выберите…</option>
                  {r.warehouse_id && !warehouses.some((w) => w.id === r.warehouse_id) && (
                    <option value={r.warehouse_id}>{r.warehouse_id}</option>
                  )}
                  {warehouses.map((w) => (
                    <option value={w.id} key={w.id}>
                      {w.name}
                    </option>
                  ))}
                </select>
              </label>

              <label>
                Материал {i + 1}
                <select
                  value={r.material_id}
                  required
                  onChange={(e) => updateRequirement(i, { material_id: e.target.value })}
                >
                  <option value="">Выберите…</option>
                  {r.material_id && !materials.some((m) => m.id === r.material_id) && (
                    <option value={r.material_id}>{r.material_id}</option>
                  )}
                  {materials.map((m) => (
                    <option value={m.id} key={m.id}>
                      {m.name} · {m.sku} ({units[m.unit]})
                    </option>
                  ))}
                </select>
              </label>

              <label>
                Количество материала {i + 1}
                <input
                  type="number"
                  min={0.001}
                  step={0.001}
                  max={100000000}
                  value={r.quantity}
                  required
                  onChange={(e) => updateRequirement(i, { quantity: Number(e.target.value) })}
                />
              </label>

              <button
                type="button"
                onClick={() => setRequirements(requirements.filter((_, index) => index !== i))}
              >
                Убрать материал {i + 1}
              </button>
            </div>
          ))}

          <button
            type="button"
            disabled={requirements.length >= 50 || !materials.length || !warehouses.length}
            onClick={() =>
              setRequirements([
                ...requirements,
                {
                  warehouse_id: warehouses[0]?.id || '',
                  material_id: materials[0]?.id || '',
                  quantity: 1,
                },
              ])
            }
          >
            Добавить материал
          </button>

          {(!materials.length || !warehouses.length) && (
            <p className="muted">
              Сначала добавьте склад и материал этого района в разделе «Ресурсы».
            </p>
          )}
        </fieldset>
      </Form>
    </Modal>
  );
}
