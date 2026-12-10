import type { Self } from '../../shared/api/contracts'

// Only explicitly selected non-credential fields can enter this tab-local vault.
// No storage, peer messages, confirmation state, or automatic write replay.
export type DraftKey = 'profile' | 'platform' | `grant:${string}`
export type DraftField = 'displayName' | 'operation' | 'hospital' | 'name' | 'zone' | 'account' | 'source' | 'role' | 'userId' | 'email'
const fields: Record<'profile' | 'platform' | 'grant', readonly DraftField[]> = {
  profile: ['displayName'],
  platform: ['operation', 'hospital', 'name', 'zone', 'account'],
  grant: ['hospital', 'source', 'role', 'userId', 'displayName', 'email'],
}
const authorization = (self: Self) => JSON.stringify([self.id, self.kind, self.email,
  self.memberships.map(m => JSON.stringify([m.hospitalId, m.role])).sort()])
function permitted(self: Self, key: DraftKey, field: DraftField) {
  if (key === 'profile') return fields.profile.includes(field)
  if (key === 'platform') return self.kind === 'SUPER_ADMIN' && fields.platform.includes(field)
  if (!key.startsWith('grant:') || !fields.grant.includes(field)) return false
  const hospital = key.slice('grant:'.length)
  return hospital === 'platform' ? self.kind === 'SUPER_ADMIN'
    : self.kind === 'STAFF' && self.memberships.some(m => m.hospitalId === hospital && m.role === 'HOSPITAL_ADMIN')
}

export class PrivateDrafts {
  private owner?: string
  private values = new Map<DraftKey, Map<DraftField, string>>()
  clear() { this.values.clear() }
  invalidate() { this.clear(); this.owner = undefined }
  reconcile(self?: Self) {
    const next = self && authorization(self)
    if (!next || next !== this.owner) this.clear()
    this.owner = next
  }
  read(self: Self, key: DraftKey, field: DraftField) {
    if (this.owner !== authorization(self) || !permitted(self, key, field)) return undefined
    return this.values.get(key)?.get(field)
  }
  write(self: Self, key: DraftKey, field: DraftField, value: string) {
    if (this.owner !== authorization(self) || !permitted(self, key, field)) return
    // Bound memory for invalid/oversized input. Do not truncate a draft into a different command.
    if (value.length > 1024) { this.values.get(key)?.delete(field); return }
    const form = this.values.get(key) ?? new Map<DraftField, string>()
    form.set(field, value); this.values.set(key, form)
  }
  forget(key: DraftKey, fields: readonly DraftField[]) {
    if (!fields.length) this.values.delete(key)
    else fields.forEach(field => this.values.get(key)?.delete(field))
  }
}
