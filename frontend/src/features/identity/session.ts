import { ApiClient, ApiProblem } from '../../shared/api/client'
import { InvalidResponse, type Self } from '../../shared/api/contracts'
import { TransportFailure } from '../../shared/api/problems'
import { IdentityScope } from '../../app/scope'
import { PrivateDrafts, type DraftField, type DraftKey } from './drafts'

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
  private readonly drafts = new PrivateDrafts()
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
  clearDrafts = () => this.drafts.clear()
  readDraft(generation: number, key: DraftKey, field: DraftField) {
    if (this.scope.isCurrent(generation) && this.view.state === 'member')
      return this.drafts.read(this.view.self, key, field)
  }
  writeDraft(generation: number, key: DraftKey, field: DraftField, value: string) {
    if (this.scope.isCurrent(generation) && this.view.state === 'member')
      this.drafts.write(this.view.self, key, field, value)
  }
  forgetDraft(generation: number, key: DraftKey, fields: readonly DraftField[]) {
    if (this.scope.isCurrent(generation) && this.view.state === 'member') this.drafts.forget(key, fields)
  }
  private rotate(preserveDrafts = false) {
    if (!preserveDrafts) this.drafts.invalidate()
    this.api.clearSession()
    const { generation } = this.scope.rotate()
    this.publish({ state: 'checking', notice: '' })
    return generation
  }
  private async resolve(generation: number, notice: string, userActivity = false, noticeOwner?: string) {
    let next: View
    try {
      const self = await (userActivity ? this.api.confirmActivity() : this.api.me())
      next = { state: 'member', self, notice: noticeOwner && self.id !== noticeOwner ? '' : notice }
    } catch (error) {
      next = error instanceof ApiProblem && error.status === 401
        ? { state: 'anonymous', notice: noticeOwner ? '' : notice }
        : { state: 'unavailable', notice: (!noticeOwner && notice) || 'Your session could not be checked.' }
    }
    if (this.scope.isCurrent(generation) && !this.invalidated) {
      this.drafts.reconcile(next.state === 'member' ? next.self : undefined)
      this.publish(next)
    }
  }
  refresh = async () => {
    this.drafts.invalidate()
    if (this.writing) { this.invalidated = true; return }
    await this.resolve(this.rotate(), '')
  }
  // Only ordinary focus rechecks retain drafts. Explicit retry, peer invalidation,
  // activity confirmation and all mutations use the original discard path.
  refreshOnFocus = async () => {
    if (this.writing) { this.invalidated = true; return }
    await this.resolve(this.rotate(true), '')
  }
  confirmActivity = async () => {
    if (this.writing || this.view.state !== 'member') return
    await this.resolve(this.rotate(), '', true)
  }
  private async change(required: 'member' | 'anonymous', command: () => Promise<unknown>, success: string | (() => string), broadcast = false, noticeOwner?: string, uncertainMessage?: string) {
    if (this.writing || this.view.state !== required) return
    this.writing = true
    this.rotate()
    try {
      let notice: string
      let committed = false
      try { await command(); notice = typeof success === 'function' ? success() : success; committed = true }
      catch (error) {
        const uncertain = ((error instanceof TransportFailure || error instanceof InvalidResponse) && error.mutationOutcomeUnknown)
          || (error instanceof ApiProblem && error.status >= 500)
        notice = noticeOwner && uncertain
          ? (uncertainMessage ?? 'The change may have completed. Verify the hospital or staff record before submitting again.')
          : failureMessage(error)
      }
      if (broadcast) this.notifyPeers()
      do {
        this.invalidated = false
        await this.resolve(this.rotate(), notice, false, noticeOwner)
      } while (this.invalidated)
      return committed && this.view.state === 'member' && this.view.self.id === noticeOwner
    } finally { this.writing = false }
  }
  login(email: string, password: string) {
    return this.change('anonymous', () => this.api.login(email, password), '', true)
  }
  register(body: import('../../shared/api/contracts').Registration) {
    return this.change('anonymous', () => this.api.register(body), 'Patient account created. Sign in to continue.')
  }
  rename(displayName: string) {
    return this.change('member', () => this.api.updateProfile(displayName), 'Display name saved.')
  }
  administer(hospital: string | undefined, command: () => Promise<string>) {
    if (this.view.state !== 'member') return
    const self = this.view.self
    const permitted = hospital === undefined ? self.kind === 'SUPER_ADMIN'
      : self.kind === 'STAFF' && self.memberships.some(m => m.hospitalId === hospital && m.role === 'HOSPITAL_ADMIN')
    if (!permitted) return
    let receipt = ''
    return this.change('member', async () => { receipt = await command() }, () => receipt, true, self.id)
  }
  schedule(hospital: string, doctor: string, command: () => Promise<unknown>, success: string) {
    if (this.view.state !== 'member') return
    const self = this.view.self
    if (self.kind !== 'STAFF' || !self.memberships.some(m => m.hospitalId === hospital && (m.role === 'HOSPITAL_ADMIN' || (m.role === 'DOCTOR' && self.id === doctor)))) return
    return this.change('member', command, success, false, self.id, 'The change may have completed. Verify the session or slot before submitting again.')
  }
  receptionistCommand(hospital:string,command:()=>Promise<string>) {
    if(this.view.state!=='member')return
    const self=this.view.self
    if(self.kind!=='STAFF'||!self.memberships.some(m=>m.hospitalId===hospital&&m.role==='RECEPTIONIST'))return
    let receipt=''
    return this.change('member',async()=>{receipt=await command()},()=>receipt,false,self.id,'The change may have completed. Verify the appointment before submitting again.')
  }
  patientCommand(command: () => Promise<string>) {
    if (this.view.state !== 'member' || this.view.self.kind !== 'PATIENT') return
    const self = this.view.self
    let receipt = ''
    return this.change('member', async () => { receipt = await command() }, () => receipt, false, self.id,
      'The appointment change may have completed. Check My appointments before making another request.')
  }
  logout() { return this.change('member', () => this.api.logout(), '', true) }
}
