import { Modal } from '../../ui';
import { type Row } from '../shared/types';
import { Form } from '../shared/Form';
import { useOperation } from '../shared/useOperation';

export function SaveTemplate({ plan, close }: { plan: Row; close: () => void }) {
  const operation = useOperation();

  return (
    <Modal title="Сохранить шаблон работ" close={close}>
      <Form
        operation={operation}
        button="Сохранить шаблон"
        submit={async (v) => {
          if (await operation.run('/templates', { ...v, plan_id: plan.id })) close();
        }}
      >
        <label>
          Название шаблона
          <input name="name" defaultValue={plan.title} required maxLength={160} />
        </label>
        <label>
          Когда применять
          <textarea name="description" maxLength={4000} />
        </label>

        <p className="muted">
          Шаблон сохраняет инструкции, длительности, зависимости, проверки допуска и материалы.
          Назначения бригад и техники не переносятся.
        </p>
      </Form>
    </Modal>
  );
}
