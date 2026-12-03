import { useState } from 'react';
import { Modal } from '../../ui';
import { type Row } from '../shared/types';
import { Form } from '../shared/Form';
import { useOperation } from '../shared/useOperation';

export function DeleteTask({ plan, task, close }: { plan: Row; task: Row; close: () => void }) {
  const operation = useOperation();

  const [version] = useState(plan.version);

  return (
    <Modal title="Удалить работу" close={close}>
      <Form
        operation={operation}
        button="Удалить работу"
        submit={async () => {
          if (await operation.run('/plans/' + plan.id + '/tasks/' + task.id, { version }, 'DELETE'))
            close();
        }}
      >
        <p>
          Удалить «{task.title}» из черновика? Работу с зависимыми работами или складской историей
          удалить нельзя.
        </p>
      </Form>
    </Modal>
  );
}
