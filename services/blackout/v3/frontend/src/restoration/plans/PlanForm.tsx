import { useState } from 'react';
import { DirectoryChoices } from '../shared/presentation';
import { Modal } from '../../ui';
import { type Directory, type Row } from '../shared/types';
import { Form } from '../shared/Form';
import { Select, NumberField, TimeField } from '../shared/fields';
import { useOperation } from '../shared/useOperation';
import { iso, after } from '../shared/format';

export function PlanForm({
  directory,
  plan,
  template,
  userId,
  close,
  saved,
}: {
  directory: Directory;
  plan?: Row;
  template?: Row;
  userId: string;
  close: () => void;
  saved: (plan: Row) => void;
}) {
  const operation = useOperation();

  const [version] = useState(plan?.version);
  const [districtId, setDistrictId] = useState(
    plan?.district_id || template?.district_id || directory.districts[0]?.id || '',
  );

  const members = directory.members.filter(
    (m) =>
      m.enabled !== false &&
      ['engineer', 'dispatcher', 'senior_dispatcher'].some((r) => m.roles?.includes(r)) &&
      (m.all_districts || m.district_ids?.includes(districtId)),
  );
  const incidents = directory.incidents.filter((i) => i.district_id === districtId);

  async function save(v: Row) {
    const path = template
      ? '/templates/' + template.id + '/instantiate'
      : '/plans' + (plan ? '/' + plan.id : '');
    const result = await operation.run(
      path,
      {
        ...v,
        district_id: districtId,
        version,
        starts_at: iso(v.starts_at),
        deadline: iso(v.deadline),
        budget: Number(v.budget),
      },
      plan ? 'PUT' : 'POST',
    );

    if (result) saved(result);
  }

  return (
    <Modal
      title={
        plan ? 'Условия восстановления' : template ? 'План по шаблону' : 'Новый план восстановления'
      }
      close={close}
    >
      <Form
        submit={save}
        operation={operation}
        button={plan ? 'Сохранить условия' : 'Создать план'}
      >
        <DirectoryChoices directory={directory} kinds={['districts', 'members', 'incidents']} />
        {template && (
          <p className="notice">
            Будут перенесены работы, зависимости и потребность в материалах. Бригады и технику
            назначьте заново.
          </p>
        )}

        <label>
          Название плана
          <input
            name="title"
            required
            maxLength={200}
            defaultValue={plan?.title || template?.name}
          />
        </label>

        <Select
          label="Район плана"
          name="district_id"
          items={directory.districts}
          value={districtId}
          onChange={setDistrictId}
          disabled={!!plan || !!template}
        />

        <Select
          label="Координатор"
          name="coordinator_id"
          items={members}
          value={plan?.coordinator_id || userId}
        />

        <Select
          key={districtId}
          label="Связанная авария"
          name="incident_id"
          items={incidents}
          value={plan?.incident_id}
          optional
        />

        <label>
          Цель восстановления
          <textarea
            name="objective"
            defaultValue={plan?.objective || template?.description}
            maxLength={10000}
            placeholder="Какое оборудование и каких потребителей нужно вернуть в работу"
          />
        </label>

        <div className="form-grid">
          <TimeField label="Начало плана" name="starts_at" value={plan?.starts_at || after(0)} />
          <TimeField
            label="Срок восстановления"
            name="deadline"
            value={plan?.deadline || after(1440)}
          />
        </div>

        <div className="form-grid">
          <NumberField
            label="Бюджет материалов, ₽"
            name="budget"
            value={plan?.budget || 0}
            max={1000000000}
            step={0.01}
          />

          <label>
            Приоритет
            <select name="priority" defaultValue={plan?.priority || 'normal'}>
              <option value="low">Низкий</option>
              <option value="normal">Обычный</option>
              <option value="high">Высокий</option>
              <option value="critical">Критический</option>
            </select>
          </label>
        </div>
      </Form>
    </Modal>
  );
}
