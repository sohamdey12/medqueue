export const roles = ['HOSPITAL_ADMIN', 'DOCTOR', 'RECEPTIONIST', 'CLINICAL_STAFF'] as const
export type Role = typeof roles[number]
export type SubordinateRole = Exclude<Role, 'HOSPITAL_ADMIN'>
export type Membership = { hospitalId: string; role: Role }
export type Registration = {email:string; displayName:string; password:string; phone:string; address:string; gender:string; birthDate:string}
export const contact = (v:unknown) => {
  const details=record(v).details
  if (details === null) return null
  const d=record(details)
  return {phone:text(d.phone),address:text(d.address),gender:text(d.gender),birthDate:text(d.birthDate),phoneVerified:bool(d.phoneVerified)}
}
export type Profile = { id: string; displayName: string }
export type Self = Profile & { email: string; kind: 'PATIENT' | 'STAFF' | 'SUPER_ADMIN'; memberships: Membership[] }
export type HospitalDirectoryItem = { location?: string; id: string; name: string; zoneId: string }
export type Hospital = HospitalDirectoryItem & { active: boolean }
export type Staff = { userId: string; displayName: string; role: Role; active: boolean }
export type Grant = { hospitalId: string; userId: string; role: Role; active: true }
export type AccountState = { id: string; active: false }
export type Page<T> = { items: T[]; page: number; size: number; total: number }
export type StaffReference = { staffUserId: string; email?: never; displayName?: never; initialPassword?: never } | { staffUserId?: never; email: string; displayName: string; initialPassword: string }
export type HospitalChange = {name: string; active?: never} | {name?: never; active: boolean}
export type Decoder<T> = (value: unknown) => T
export class InvalidResponse extends Error {
  constructor(readonly mutationOutcomeUnknown = false) {
    super(mutationOutcomeUnknown ? 'Unexpected service response. The change may have completed.' : 'Unexpected service response')
    this.name = 'InvalidResponse'
  }
}
const fail = (): never => { throw new InvalidResponse() }
export const record = (v: unknown): Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v) ? v as Record<string, unknown> : fail()
export const text = (v: unknown): string => typeof v === 'string' ? v : fail()
const bool = (v: unknown): boolean => typeof v === 'boolean' ? v : fail()
const integer = (v: unknown): number => typeof v === 'number' && Number.isSafeInteger(v) && v >= 0 ? v : fail()
export const uuidPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
export const uuid = (v: unknown): string => typeof v === 'string' && uuidPattern.test(v) ? v : fail()
const role = (v: unknown): Role => roles.includes(v as Role) ? v as Role : fail()
const array = <T>(v: unknown, decode: Decoder<T>): T[] => Array.isArray(v) ? v.map(decode) : fail()
export const profile: Decoder<Profile> = v => { const o = record(v); return { id: uuid(o.id), displayName: text(o.displayName) } }
export const self: Decoder<Self> = v => {
  const o = record(v); const kind = o.kind
  if (kind !== 'PATIENT' && kind !== 'STAFF' && kind !== 'SUPER_ADMIN') return fail()
  const memberships = array(o.memberships, m => { const r = record(m); return { hospitalId: uuid(r.hospitalId), role: role(r.role) } })
  if (kind !== 'STAFF' && memberships.length) return fail()
  return { ...profile(o), email: text(o.email), kind, memberships }
}
export const directoryItem: Decoder<HospitalDirectoryItem> = v => { const o = record(v); return { id: uuid(o.id), name: text(o.name), zoneId: text(o.zoneId), ...(o.location ? {location:text(o.location)} : {}) } }
export const hospital: Decoder<Hospital> = v => { const o = record(v); return { ...directoryItem(o), active: bool(o.active) } }
export const staff: Decoder<Staff> = v => { const o = record(v); return { userId: uuid(o.userId), displayName: text(o.displayName), role: role(o.role), active: bool(o.active) } }
export const grant: Decoder<Grant> = v => { const o = record(v); if (o.active !== true) return fail(); return { hospitalId: uuid(o.hospitalId), userId: uuid(o.userId), role: role(o.role), active: true } }
export const accountState: Decoder<AccountState> = v => { const o = record(v); if (o.active !== false) return fail(); return { id: uuid(o.id), active: false } }
export const page = <T>(decode: Decoder<T>): Decoder<Page<T>> => v => {
  const o = record(v); const size = integer(o.size); const items = array(o.items, decode); const total = integer(o.total)
  if (size < 1 || size > 100 || items.length > size || items.length > total) return fail()
  return { items, page: integer(o.page), size, total }
}

export type Department = { id: string; name: string }
export const directoryDoctor = (v: unknown) => {
  const o = record(v)
  return { doctorId: uuid(o.doctorId), hospitalId: uuid(o.hospitalId), displayName: text(o.displayName),
    qualifications: o.qualifications ? text(o.qualifications) : undefined, specialty: text(o.specialty), hospitalName: text(o.hospitalName), departmentName: text(o.departmentName),
    nextSession: o.startsAt == null && o.endsAt == null ? null : timeRange(o) }
}
export type Doctor = { qualifications?: string; doctorId: string; hospitalId: string; departmentId: string; displayName: string; specialty: string; defaultMinutes: number }
export type ConsultationSession = { id: string; doctorId: string; startsAt: string; endsAt: string; slotMinutes: number; queueState: 'OPEN' | 'CLOSED'; zoneId: string }
export type AvailableSlot = { sessionId: string; slotNo: number; startsAt: string; endsAt: string; zoneId: string }
export type SlotState = { sessionId: string; slotNo: number; blocked: boolean }
const slotLength = (v: unknown) => { const n = integer(v); return n >= 5 && n <= 120 ? n : fail() }
const slotNumber = (v: unknown) => { const n = integer(v); return n >= 1 && n <= 288 ? n : fail() }
const instant = (v: unknown) => { const s = text(v); return /T.*(?:Z|[+-]\d\d:\d\d)$/.test(s) && Number.isFinite(Date.parse(s)) ? s : fail() }
const timeRange = (o: Record<string, unknown>) => { const startsAt = instant(o.startsAt), endsAt = instant(o.endsAt); if (Date.parse(endsAt) <= Date.parse(startsAt)) return fail(); return { startsAt, endsAt, zoneId: text(o.zoneId) } }
export const department: Decoder<Department> = v => { const o = record(v); return { id: uuid(o.id), name: text(o.name) } }
export const doctor: Decoder<Doctor> = v => { const o = record(v); return { doctorId: uuid(o.doctorId), hospitalId: uuid(o.hospitalId), departmentId: uuid(o.departmentId), displayName: text(o.displayName), qualifications: o.qualifications ? text(o.qualifications) : undefined, specialty: text(o.specialty), defaultMinutes: slotLength(o.defaultMinutes) } }
export const consultationSession: Decoder<ConsultationSession> = v => { const o = record(v); if (o.queueState !== 'OPEN' && o.queueState !== 'CLOSED') return fail(); return { id: uuid(o.id), doctorId: uuid(o.doctorId), ...timeRange(o), slotMinutes: slotLength(o.slotMinutes), queueState: o.queueState } }
export const availableSlot: Decoder<AvailableSlot> = v => { const o = record(v); return { sessionId: uuid(o.sessionId), slotNo: slotNumber(o.slotNo), ...timeRange(o) } }
export const slotState: Decoder<SlotState> = v => { const o = record(v); return { sessionId: uuid(o.sessionId), slotNo: slotNumber(o.slotNo), blocked: bool(o.blocked) } }

export type Appointment = { id: string; sessionId: string; slotNo: number; hospitalId: string; doctorId: string; startsAt: string; zoneId: string; status: 'CONFIRMED' | 'CANCELLED' | 'COMPLETED' | 'NO_SHOW'; previousId?: string; createdAt: string }
export const appointment: Decoder<Appointment> = v => {
  const o = record(v); if (o.status !== 'CONFIRMED' && o.status !== 'CANCELLED' && o.status !== 'COMPLETED' && o.status !== 'NO_SHOW') return fail()
  return { id: uuid(o.id), sessionId: uuid(o.sessionId), slotNo: slotNumber(o.slotNo), hospitalId: uuid(o.hospitalId), doctorId: uuid(o.doctorId), startsAt: instant(o.startsAt), zoneId: text(o.zoneId), status: o.status, previousId: o.previousId == null ? undefined : uuid(o.previousId), createdAt: instant(o.createdAt) }
}

export type QueueEntry = { appointmentId: string; token: number; state: 'WAITING'|'CALLED'|'CONSULTING'|'COMPLETED'|'NO_SHOW'; ahead: number; estimatedMinutes: number }
export const queueEntry: Decoder<QueueEntry> = v => {
  const o=record(v), state=o.state
  if(state!=='WAITING'&&state!=='CALLED'&&state!=='CONSULTING'&&state!=='COMPLETED'&&state!=='NO_SHOW') return fail()
  const token=integer(o.token), ahead=integer(o.ahead), estimatedMinutes=integer(o.estimatedMinutes)
  if(token<1||token>288||ahead>287||estimatedMinutes>34440) return fail()
  return {appointmentId:uuid(o.appointmentId),token,state,ahead,estimatedMinutes}
}
export const queueView: Decoder<{sessionId:string;entries:QueueEntry[];uncheckedIn:string[];appointmentStatus:Appointment['status']|null}> = v => {const o=record(v);return {sessionId:uuid(o.sessionId),entries:array(o.entries,queueEntry),uncheckedIn:array(o.uncheckedIn,uuid),appointmentStatus:o.appointmentStatus===null?null:(['CONFIRMED','CANCELLED','COMPLETED','NO_SHOW'] as const).find(x=>x===o.appointmentStatus)??fail()}}
