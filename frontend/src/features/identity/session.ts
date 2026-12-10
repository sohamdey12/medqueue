import { ApiClient, ApiProblem } from '../../shared/api/client'
import { InvalidResponse, type Self } from '../../shared/api/contracts'
import { TransportFailure } from '../../shared/api/problems'
import { IdentityScope } from '../../app/scope'

type View = { state: 'checking' | 'anonymous' | 'unavailable'; notice: string }
          | { state: 'member'; self: Self; notice: string }

function failureMessage(error: unknown) {
  if (error instanceof ApiProblem) {
    if (error.status === 429 && error.retryAfter && /^\d{1,5}$/.test(error.retryAfter))
      return `Too many requests. Try again in ${error.retryAfter} seconds.`
    return error.message
  }
  if ((error instanceof TransportFailure || error instanceof InvalidResponse) && error.mutationOutcomeUnknown)
    return 'The request may have completed. Check the current account before trying again.'
  return 'The request could not be confirmed. Try again when connected.'
}

// One instance per browser app. Reject overlapping writes instead of replaying
// a queued form against a different session. Only GET /me authorizes rendering.
export class BrowserIdentity {
  private view: View = { state: 'checking', notice: '' }
  private listeners = new Set<() => void>()
  private writing = false
  private invalidated = false
  constructor(private api: ApiClient, readonly scope: IdentityScope, private notifyPeers: () => void) {}
  snapshot = () => this.view
  subscribe = (listener: () => void) => {
    this.listeners.add(listener)
    return () => { this.listeners.delete(listener) }
  }
  private publish(view: View) {
    this.view = view
    this.listeners.forEach(listener => listener())
  }
  private rotate() {
    this.api.clearSession()
    const { generation } = this.scope.rotate()
    this.publish({ state: 'checking', notice: '' })
    return generation
  }
  private async resolve(generation: number, notice: string, userActivity = false) {
    let next: View
    try {
      const self = await (userActivity ? this.api.confirmActivity() : this.api.me())
      next = { state: 'member', self, notice }
    } catch (error) {
      next = error instanceof ApiProblem && error.status === 401
        ? { state: 'anonymous', notice }
        : { state: 'unavailable', notice: notice || 'Your session could not be checked.' }
    }
    if (this.scope.isCurrent(generation) && !this.invalidated) this.publish(next)
  }
  refresh = async () => {
    if (this.writing) { this.invalidated = true; return }
    await this.resolve(this.rotate(), '')
  }
  confirmActivity = async () => {
    if (this.writing || this.view.state !== 'member') return
    await this.resolve(this.rotate(), '', true)
  }
  private async change(required: 'member' | 'anonymous', command: () => Promise<unknown>, success: string, broadcast = false) {
    if (this.writing || this.view.state !== required) return
    this.writing = true
    this.rotate()
    try {
      let notice: string
      try { await command(); notice = success }
      catch (error) { notice = failureMessage(error) }
      if (broadcast) this.notifyPeers()
      do {
        this.invalidated = false
        await this.resolve(this.rotate(), notice)
      } while (this.invalidated)
    } finally { this.writing = false }
  }
  login(email: string, password: string) {
    return this.change('anonymous', () => this.api.login(email, password), '', true)
  }
  register(email: string, displayName: string, password: string) {
    return this.change('anonymous', () => this.api.register({ email, displayName, password }), 'Patient account created. Sign in to continue.')
  }
  rename(displayName: string) {
    return this.change('member', () => this.api.updateProfile(displayName), 'Display name saved.')
  }
  logout() { return this.change('member', () => this.api.logout(), '', true) }
}
