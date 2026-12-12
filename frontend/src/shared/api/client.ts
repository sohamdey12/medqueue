import * as c from './contracts'
import { CsrfState, type Fetcher } from './csrf'
import { ApiProblem, readProblem, TransportFailure } from './problems'
type Method = 'GET' | 'POST' | 'PATCH' | 'DELETE' | 'PUT'
type Options = { signal?: AbortSignal }
const pathId = (id: string) => {
  if (typeof id !== 'string' || !c.uuidPattern.test(id)) throw new RangeError('Invalid identifier')
  return encodeURIComponent(id)
}
const paging = (page: number, size: number, role?: c.Role) => {
  if (!Number.isInteger(page) || page < 0 || page > 2147483647 || !Number.isInteger(size) || size < 1 || size > 100 || (role !== undefined && !c.roles.includes(role))) throw new RangeError('Invalid directory request')
  return '?' + new URLSearchParams({ page: String(page), size: String(size), ...(role ? { role } : {}) })
}
export class ApiClient {
  private readonly csrf: CsrfState
  private generation = 0
  constructor(private readonly fetcher: Fetcher = (...args) => fetch(...args)) { this.csrf = new CsrfState(fetcher) }
  clearSession() { this.generation++; this.csrf.clear() }
  private async request<T>(method: Method, path: string, expected: number, decode: c.Decoder<T>, body?: unknown, options: Options = {}, userActivity = false, idempotencyKey?: string): Promise<T> {
    const unsafe = method !== 'GET'
    const generation = this.generation
    const assertCurrent = () => { if (generation !== this.generation) throw new DOMException('Obsolete session', 'AbortError') }
    const signal = AbortSignal.any([AbortSignal.timeout(15000), ...(options.signal ? [options.signal] : [])])
    signal.throwIfAborted()
    const headers = new Headers({ Accept: 'application/json, application/problem+json' })
    if (userActivity) headers.set('X-MedQueue-Activity', 'user')
    if (idempotencyKey !== undefined) { pathId(idempotencyKey); headers.set('Idempotency-Key', idempotencyKey) }
    if (unsafe) { const { headerName, token } = await this.csrf.get(); headers.set(headerName, token) }
    if (body !== undefined) headers.set('Content-Type', 'application/json')
    assertCurrent()
    signal.throwIfAborted()
    let response: Response
    try { response = await this.fetcher('/api/v1' + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), credentials: 'same-origin', mode: 'same-origin', redirect: 'error', cache: 'no-store', signal }) }
    catch { assertCurrent(); if (unsafe) this.clearSession(); throw new TransportFailure(unsafe) }
    assertCurrent()
    if (!response.ok) {
      const error = await readProblem(response)
      assertCurrent()
      if (error.code === 'CSRF_INVALID' || error.code === 'AUTH_REQUIRED') this.clearSession()
      throw error
    }
    if (response.status !== expected) throw new c.InvalidResponse(unsafe)
    if (expected === 204) return decode(undefined)
    if (response.headers.get('content-type')?.split(';')[0].trim().toLowerCase() !== 'application/json') throw new c.InvalidResponse(unsafe)
    let value: unknown
    try { value = await response.json() } catch { assertCurrent(); throw new c.InvalidResponse(unsafe) }
    assertCurrent()
    if (signal.aborted && unsafe) throw new TransportFailure(true)
    signal.throwIfAborted()
    try { return decode(value) } catch (error) {
      if (error instanceof c.InvalidResponse) throw new c.InvalidResponse(unsafe)
      throw error
    }
  }
  // Login/logout may rotate or destroy the cookie even if the response cannot be decoded.
  async login(email: string, password: string) { const generation = this.generation; try { return await this.request('POST', '/auth/login', 200, c.self, { email, password }) } finally { if (generation === this.generation) this.clearSession() } }
  async logout() { const generation = this.generation; try { await this.request('POST', '/auth/logout', 204, () => undefined) } finally { if (generation === this.generation) this.clearSession() } }
  me(options?: Options) { return this.request('GET', '/me', 200, c.self, undefined, options) }
  confirmActivity() { return this.request('GET', '/me', 200, c.self, undefined, {}, true) }
  verify(purpose:'register'|'recover'|'phone',channel:'email'|'sms',destination:string) {
    return this.request('POST','/auth/verification',204,()=>undefined,{purpose,channel,destination})
  }
  checkCode(code:string) { return this.request('POST','/auth/verification/check',204,()=>undefined,{code}) }
  resetPassword(password:string) { return this.request('POST','/auth/reset',204,()=>undefined,{password}) }
  enrollContact(body: Omit<c.Registration,'email'|'displayName'>) { return this.request('POST','/me/contact',204,()=>undefined,body) }
  contact(options?: Options) { return this.request('GET','/me/contact',200,c.contact,undefined,options) }
  register(body: c.Registration) { return this.request('POST', '/auth/register', 201, c.profile, body) }
  updateProfile(displayName: string) { return this.request('PATCH', '/me', 200, c.self, { displayName }) }
  hospitals(page = 0, size = 20, options?: Options, search = '') { return this.request('GET', '/hospitals' + paging(page, size) + (search ? '&q=' + encodeURIComponent(search) : ''), 200, c.page(c.directoryItem), undefined, options) }
  roster(h: string, page = 0, size = 20, role?: c.Role, options?: Options) { return this.request('GET', `/hospitals/${pathId(h)}/staff` + paging(page, size, role), 200, c.page(c.staff), undefined, options) }
  createHospital(name: string, zoneId: string, location?: string) { return this.request('POST', '/platform/hospitals', 201, c.hospital, { name, zoneId, ...(location ? {location} : {}) }) }
  setLocation(h: string, location:string) {return this.request('PATCH',`/platform/hospitals/${pathId(h)}`,204,()=>undefined,{location})}
  setQualifications(h:string,d:string,qualifications:string) {return this.request('PUT',`/hospitals/${pathId(h)}/doctors/${pathId(d)}/qualifications`,200,c.doctor,{qualifications})}
  updateHospital(h: string, body: c.HospitalChange) { return this.request('PATCH', `/platform/hospitals/${pathId(h)}`, 200, c.hospital, body) }
  grantAdmin(h: string, body: c.StaffReference) { return this.request('POST', `/platform/hospitals/${pathId(h)}/admins`, 201, c.grant, body) }
  revokeAdmin(h: string, u: string) { return this.request('DELETE', `/platform/hospitals/${pathId(h)}/admins/${pathId(u)}`, 204, () => undefined) }
  grantStaff(h: string, body: c.StaffReference & {role: c.SubordinateRole}) { return this.request('POST', `/hospitals/${pathId(h)}/staff`, 201, c.grant, body) }
  revokeStaff(h: string, u: string, role: c.SubordinateRole) { if (!c.roles.includes(role) || (role as c.Role) === 'HOSPITAL_ADMIN') throw new RangeError('Invalid subordinate role'); return this.request('DELETE', `/hospitals/${pathId(h)}/staff/${pathId(u)}/roles/${role}`, 204, () => undefined) }
  deactivateAccount(u: string) { return this.request('PATCH', `/platform/accounts/${pathId(u)}`, 200, c.accountState, { active: false }) }
  departments(h: string, page = 0, options?: Options) { return this.request('GET', `/hospitals/${pathId(h)}/departments` + paging(page, 20), 200, c.page(c.department), undefined, options) }
  findDoctors(search: string, page: number, options?: Options, doctorId?: string) {
    return this.request('GET', '/doctors' + paging(page, 20) + '&q=' + encodeURIComponent(search) + (doctorId ? '&doctorId=' + pathId(doctorId) : ''), 200, c.page(c.directoryDoctor), undefined, options)
  }
  doctor(h: string, d: string, options?: Options) {
    return this.request('GET', `/hospitals/${pathId(h)}/doctors/${pathId(d)}`, 200, c.doctor, undefined, options)
  }
  doctors(h: string, page = 0, departmentId?: string, options?: Options) { return this.request('GET', `/hospitals/${pathId(h)}/doctors` + paging(page, 20) + (departmentId ? '&departmentId=' + pathId(departmentId) : ''), 200, c.page(c.doctor), undefined, options) }
  slots(h: string, d: string, from: string, to: string, page = 0, options?: Options) { return this.request('GET', `/hospitals/${pathId(h)}/doctors/${pathId(d)}/slots` + paging(page, 20) + '&' + new URLSearchParams({ from, to }), 200, c.page(c.availableSlot), undefined, options) }
  sessions(h: string, date: string, page = 0, options?: Options) { return this.request('GET', `/hospitals/${pathId(h)}/sessions` + paging(page, 20) + '&' + new URLSearchParams({ date }), 200, c.page(c.consultationSession), undefined, options) }
  createDepartment(h: string, name: string) { return this.request('POST', `/hospitals/${pathId(h)}/departments`, 201, c.department, { name }) }
  assignDoctor(h: string, d: string, departmentId: string, specialty: string, defaultMinutes: number, qualifications?: string) { return this.request('PUT', `/hospitals/${pathId(h)}/doctors/${pathId(d)}`, 201, c.doctor, { departmentId, specialty, defaultMinutes,...(qualifications ? {qualifications} : {}) }) }
  publishSession(h: string, doctorId: string, startsAt: string, endsAt: string, slotMinutes: number) { return this.request('POST', `/hospitals/${pathId(h)}/sessions`, 201, c.consultationSession, { doctorId, startsAt, endsAt, slotMinutes }) }
  retireSession(s: string) { return this.request('POST', `/sessions/${pathId(s)}/retire`, 204, () => undefined) }
  setSlotBlocked(s: string, n: number, blocked: boolean) { if (!Number.isInteger(n) || n < 1 || n > 288) throw new RangeError('Invalid slot'); return this.request('PUT', `/sessions/${pathId(s)}/slots/${n}/block`, 200, c.slotState, { blocked }) }

  bookAppointment(sessionId: string, slotNo: number, key: string) { pathId(sessionId); if (!Number.isInteger(slotNo) || slotNo < 1 || slotNo > 288) throw new RangeError('Invalid slot'); return this.request('POST', '/appointments', 201, c.appointment, { sessionId, slotNo }, {}, false, key) }
  myAppointments(view: 'upcoming' | 'history', page = 0, options?: Options) { return this.request('GET', '/appointments/me' + paging(page, 20) + '&view=' + view, 200, c.page(c.appointment), undefined, options) }
  appointment(id: string, options?: Options) { return this.request('GET', `/appointments/${pathId(id)}`, 200, c.appointment, undefined, options) }
  rescheduleAppointment(id:string,sessionId:string,slotNo:number,key:string) { pathId(sessionId); if(!Number.isInteger(slotNo)||slotNo<1||slotNo>288) throw new RangeError('Invalid slot'); return this.request('POST',`/appointments/${pathId(id)}/reschedule`,201,c.appointment,{sessionId,slotNo},{},false,key) }
  deskBook(h:string,patientId:string,sessionId:string,slotNo:number,key:string) {pathId(patientId);pathId(sessionId);if(!Number.isInteger(slotNo)||slotNo<1||slotNo>288) throw new RangeError('Invalid slot');return this.request('POST',`/hospitals/${pathId(h)}/appointments`,201,c.appointment,{patientId,sessionId,slotNo},{},false,key)}
  ownQueue(id:string,options?:Options) {return this.request('GET',`/appointments/${pathId(id)}/queue`,200,c.queueView,undefined,options)}
  staffQueue(s:string,options?:Options) {return this.request('GET',`/sessions/${pathId(s)}/queue`,200,c.queueView,undefined,options)}
  checkIn(id:string) {return this.request('POST',`/appointments/${pathId(id)}/check-in`,200,c.queueEntry)}
  markAbsent(s:string,id:string) {return this.request('POST',`/sessions/${pathId(s)}/queue/${pathId(id)}`,204,()=>undefined,{action:'absent'})}
  queueAdvance(s:string,id:string,action:'call'|'start'|'complete'|'no-show') {return this.request('POST',`/sessions/${pathId(s)}/queue/${pathId(id)}`,200,c.queueEntry,{action})}
  cancelAppointment(id: string) { return this.request('POST', `/appointments/${pathId(id)}/cancel`, 200, c.appointment) }

}
export { ApiProblem }
