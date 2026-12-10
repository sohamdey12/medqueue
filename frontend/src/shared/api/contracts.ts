export const roles = ['HOSPITAL_ADMIN', 'DOCTOR', 'RECEPTIONIST', 'CLINICAL_STAFF'] as const
export type Role = typeof roles[number]
export type SubordinateRole = Exclude<Role, 'HOSPITAL_ADMIN'>
export type Membership = { hospitalId: string; role: Role }
export type Profile = { id: string; displayName: string }
export type Self = Profile & { email: string; kind: 'PATIENT' | 'STAFF' | 'SUPER_ADMIN'; memberships: Membership[] }
export type HospitalDirectoryItem = { id: string; name: string; zoneId: string }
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
export const directoryItem: Decoder<HospitalDirectoryItem> = v => { const o = record(v); return { id: uuid(o.id), name: text(o.name), zoneId: text(o.zoneId) } }
export const hospital: Decoder<Hospital> = v => { const o = record(v); return { ...directoryItem(o), active: bool(o.active) } }
export const staff: Decoder<Staff> = v => { const o = record(v); return { userId: uuid(o.userId), displayName: text(o.displayName), role: role(o.role), active: bool(o.active) } }
export const grant: Decoder<Grant> = v => { const o = record(v); if (o.active !== true) return fail(); return { hospitalId: uuid(o.hospitalId), userId: uuid(o.userId), role: role(o.role), active: true } }
export const accountState: Decoder<AccountState> = v => { const o = record(v); if (o.active !== false) return fail(); return { id: uuid(o.id), active: false } }
export const page = <T>(decode: Decoder<T>): Decoder<Page<T>> => v => {
  const o = record(v); const size = integer(o.size); const items = array(o.items, decode); const total = integer(o.total)
  if (size < 1 || size > 100 || items.length > size || items.length > total) return fail()
  return { items, page: integer(o.page), size, total }
}
