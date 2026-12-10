import { QueryClient } from '@tanstack/react-query'
import type { Self, Role } from '../shared/api/contracts'
export const createQueryClient = () => new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: 0, refetchOnWindowFocus: true }, mutations: { retry: false, gcTime: 0 } } })
export const hasRole = (identity: Self | null, hospitalId: string, role: Role) => identity?.kind === 'STAFF' && identity.memberships.some(m => m.hospitalId === hospitalId && m.role === role)
// Replace the entire private QueryClient on identity transitions; late results cannot enter the new cache.
export class IdentityScope {
  private epoch = 0
  private client = createQueryClient()
  current() { return { generation: this.epoch, client: this.client } }
  rotate() {
    const old = this.client; this.epoch++; this.client = createQueryClient()
    void old.cancelQueries(); old.clear()
    return this.current()
  }
  isCurrent(generation: number) { return generation === this.epoch }
}
