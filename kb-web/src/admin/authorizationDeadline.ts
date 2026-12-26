import { ApiError } from '../api';

export interface DeadlineOptions { expiresAt: string | null; reviewCycleDays?: number }

export function deadlineFromForm(data: FormData): DeadlineOptions | undefined {
  const raw = String(data.get('expiresAt') ?? '').trim();
  if (!raw) return undefined;
  const date = new Date(raw);
  if (Number.isNaN(date.valueOf())) throw new ApiError(400);
  const cycle = Number(data.get('reviewCycleDays') ?? 365);
  if (![90, 180, 365].includes(cycle)) throw new ApiError(400);
  return { expiresAt: date.toISOString(), reviewCycleDays: cycle };
}

export function deadlineBody(options?: DeadlineOptions): Record<string, unknown> {
  if (!options) return {};
  return { expiresAt: options.expiresAt, ...(options.reviewCycleDays === undefined ? {} : { reviewCycleDays: options.reviewCycleDays }) };
}
