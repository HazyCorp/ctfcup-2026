import { type FormEvent, type ReactNode } from 'react';
import { ErrorMessage } from '../../ui';
import { type Row } from './types';
import { useOperation } from './useOperation';

export function Form({
  children,
  submit,
  operation,
  button = 'Сохранить',
}: {
  children: ReactNode;
  submit: (values: Row) => Promise<void>;
  operation: ReturnType<typeof useOperation>;
  button?: string;
}) {
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();

    const values = Object.fromEntries(new FormData(event.currentTarget));

    await submit(values);
  }

  return (
    <form onSubmit={onSubmit}>
      <fieldset disabled={operation.pending} className="restore-form-fields">
        {children}
      </fieldset>

      <ErrorMessage error={operation.error} />
      <button className="primary" disabled={operation.pending} type="submit">
        {operation.pending ? 'Сохраняем…' : button}
      </button>
    </form>
  );
}
