import { z } from 'zod';
import { localDateTimeToUtcIso } from '../../format';

function numericField(min: number, max: number, label: string) {
  return z
    .string()
    .min(1, `${label} is required`)
    .refine((value) => Number.isFinite(Number(value.trim())), `${label} must be a number`)
    .transform((value) => Number(value.trim()))
    .pipe(z.number().min(min, `${label} must be at least ${min}`).max(max, `${label} must be at most ${max}`));
}

export const telemetrySchema = z.object({
  ph: numericField(0, 14, 'pH'),
  turbidity: numericField(0, 100, 'Turbidity'),
  radiation: numericField(0, 10, 'Radiation'),
  temperature: numericField(-50, 100, 'Temperature'),
  comment: z.string().min(1, 'Comment is required').max(512, 'Comment must be at most 512 characters'),
  measuredAt: z
    .string()
    .min(1, 'Measurement time is required')
    .refine((value) => localDateTimeToUtcIso(value) !== null, 'Measurement time must be a valid date'),
});

export type TelemetryFormValues = z.input<typeof telemetrySchema>;
export type TelemetryOutput = z.output<typeof telemetrySchema>;

export function toUtcIso(localValue: string): string {
  const iso = localDateTimeToUtcIso(localValue);
  if (iso === null) {
    throw new Error('Invalid datetime value');
  }
  return iso;
}

export const timeFilterSchema = z
  .object({
    from: z.string(),
    to: z.string(),
    limit: z
      .string()
      .refine((value) => value === '' || /^\d+$/.test(value.trim()), 'Limit must be an integer'),
  })
  .refine(
    (values) => {
      if (!values.from || !values.to) return true;
      const from = localDateTimeToUtcIso(values.from);
      const to = localDateTimeToUtcIso(values.to);
      if (!from || !to) return false;
      return from <= to;
    },
    { path: ['to'], message: 'The "to" time must not be before the "from" time' },
  );

export type TimeFilterValues = z.infer<typeof timeFilterSchema>;
