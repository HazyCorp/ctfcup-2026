import { useState } from 'react';
import { Modal } from '../../ui';
import { type Row } from '../shared/types';
import { Form } from '../shared/Form';
import { useOperation } from '../shared/useOperation';
import { actionNames } from '../shared/labels';

export function PlanAction({
  plan,
  action,
  close,
}: {
  plan: Row;
  action: string;
  close: () => void;
}) {
  const operation = useOperation();

  const [version] = useState(plan.version);

  const descriptions: Record<string, string> = {
    submit:
      'Состав работ зафиксируется на согласование. Ресурсы будут повторно проверены перед решением старшего диспетчера.',
    approve: 'Материалы и временные интервалы бригад и техники закрепятся за этим планом.',
    reject: 'План вернётся в черновик. Укажите, что необходимо исправить.',
    reopen:
      'Материалы освободятся, согласование будет снято. После изменений план потребуется согласовать заново.',
    start: 'Бригады смогут начинать готовые работы после подтверждения допуска.',
    complete:
      'Итоговый отчёт сохранится, план закроется. Связанную аварию диспетчер закрывает отдельно.',
    cancel:
      'Неначатые работы отменятся, неиспользованные резервы освободятся. Начатые работы должны быть приняты.',
  };

  return (
    <Modal title={actionNames[action]} close={close}>
      <Form
        operation={operation}
        button={actionNames[action]}
        submit={async (v) => {
          if (
            await operation.run('/plans/' + plan.id + '/actions', {
              action,
              version,
              comment: v.comment,
            })
          )
            close();
        }}
      >
        <p className="muted">{descriptions[action]}</p>
        <label>
          {action === 'complete' ? 'Итог восстановления' : 'Комментарий к решению'}
          <textarea
            name="comment"
            maxLength={10000}
            required={['reject', 'reopen', 'complete', 'cancel'].includes(action)}
          />
        </label>
      </Form>
    </Modal>
  );
}
