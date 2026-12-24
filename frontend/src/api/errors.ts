import { AxiosError } from 'axios';

/**
 * The backend's standard error body (`com.taskboard.exception.ErrorResponse`).
 *
 * Every handler in `GlobalExceptionHandler` returns this shape, so the frontend can rely on
 * `message` instead of falling back to Axios' generic "Request failed with status code N".
 */
export interface ApiErrorResponse {
  timestamp: string;
  status: number;
  error: string;
  message: string;
  path: string;
  /** Present only on 400s raised by bean validation; keyed by field name. */
  validationErrors?: Record<string, string> | null;
}

const isApiErrorResponse = (data: unknown): data is ApiErrorResponse =>
  typeof data === 'object' &&
  data !== null &&
  typeof (data as ApiErrorResponse).message === 'string' &&
  typeof (data as ApiErrorResponse).status === 'number';

/**
 * The HTTP status of a failed request, or `undefined` if it never reached the server
 * (network error, timeout, CORS).
 */
export const statusOf = (error: unknown): number | undefined =>
  error instanceof AxiosError ? error.response?.status : undefined;

/**
 * A 409 means the write lost a race: either JPA optimistic locking rejected a stale row
 * (`OptimisticLockingFailureException`) or a unique constraint tripped
 * (`DataIntegrityViolationException`). Both are recoverable by re-reading and retrying.
 */
export const isConflict = (error: unknown): boolean => statusOf(error) === 409;

/**
 * A 503 from `PessimisticLockingFailureException` — a row lock timed out. Transient by
 * definition, so the same request is worth retrying as-is.
 */
export const isRetryable = (error: unknown): boolean => statusOf(error) === 503;

/**
 * Per-field validation messages from a 400, or an empty object when the error carries none.
 * Lets forms highlight the offending input rather than showing one banner.
 */
export const validationErrorsOf = (error: unknown): Record<string, string> => {
  const data = error instanceof AxiosError ? error.response?.data : undefined;
  return isApiErrorResponse(data) && data.validationErrors ? data.validationErrors : {};
};

/**
 * The most useful human-readable message available, preferring the server's own wording.
 *
 * Order: the backend's `message`, then per-field validation detail, then the Axios/JS message,
 * then the caller's fallback. Without this the stores surfaced "Request failed with status
 * code 409" instead of "This item was changed by someone else. Reload and try again."
 */
export const errorMessage = (error: unknown, fallback = 'Something went wrong'): string => {
  const data = error instanceof AxiosError ? error.response?.data : undefined;

  if (isApiErrorResponse(data)) {
    const fieldErrors = Object.entries(data.validationErrors ?? {});
    if (fieldErrors.length > 0) {
      return fieldErrors.map(([field, message]) => `${field}: ${message}`).join('; ');
    }
    return data.message;
  }

  if (error instanceof AxiosError && error.code === 'ERR_NETWORK') {
    return 'Cannot reach the server. Check your connection and try again.';
  }

  return error instanceof Error ? error.message : fallback;
};
