// Do not retain raw error bodies: proxy responses and unexpected errors may contain private details.
const messages: Record<string, string> = {
  INVALID_CODE:'Incorrect or expired verification code.', BAD_CREDENTIALS: 'Invalid credentials.', AUTH_REQUIRED: 'Sign in to continue.',
  FORBIDDEN: 'Access denied.', CSRF_INVALID: 'Request verification expired. Try again explicitly.',
  NOT_FOUND: 'The requested resource is unavailable.', VALIDATION_FAILED: 'Check the submitted values.',
  LAST_ADMIN: 'This change would remove a required administrator.', GRANT_EXISTS: 'This role is already assigned.',
  ACCOUNT_UNAVAILABLE: 'The account could not be created.', NAME_IN_USE: 'That name is unavailable.',
  SLOT_TAKEN: 'That time was booked by another request. Refresh availability.', SLOT_BLOCKED: 'That time is no longer available.', SLOT_IN_USE: 'A confirmed appointment uses this slot.', KEY_REUSED: 'This request key belongs to a different booking.', BOOKING_WINDOW: 'Choose an available future time within 30 days.', CUTOFF_PASSED: 'This appointment has already started.',
  SESSION_OVERLAP: 'The doctor already has a session during that time.', ASSIGNMENT_EXISTS: 'That doctor already has an assignment.', INVALID_STATE: 'That session is no longer editable.',
  UNRESOLVED_VISITS: 'Resolve existing commitments before this change.', RATE_LIMITED: 'Too many requests. Try again later.',
  TEMPORARILY_UNAVAILABLE: 'The service is temporarily unavailable.', UNSUPPORTED_MEDIA_TYPE: 'Unsupported request format.',
}
export class ApiProblem extends Error {
  constructor(readonly status: number, readonly code: string, readonly retryAfter: string | null, readonly correlationId?: string) {
    super(messages[code] ?? 'The request could not be completed.'); this.name = 'ApiProblem'
  }
}
export async function readProblem(response: Response): Promise<ApiProblem> {
  let code = 'HTTP_ERROR'; let correlationId: string | undefined
  if (response.headers.get('content-type')?.split(';')[0].trim().toLowerCase() === 'application/problem+json') {
    try {
      const v: unknown = await response.json()
      if (v && typeof v === 'object') {
        const o = v as Record<string, unknown>
        if (o.status === response.status && typeof o.code === 'string' && Object.hasOwn(messages, o.code)) code = o.code
        if (typeof o.correlationId === 'string' && /^[0-9a-f-]{36}$/i.test(o.correlationId)) correlationId = o.correlationId
      }
    } catch { /* generic error for malformed bodies */ }
  }
  return new ApiProblem(response.status, code, response.headers.get('Retry-After'), correlationId)
}
export class TransportFailure extends Error {
  constructor(readonly mutationOutcomeUnknown: boolean) { super(mutationOutcomeUnknown ? 'Connection interrupted. The change may have completed.' : 'Connection unavailable.'); this.name = 'TransportFailure' }
}
