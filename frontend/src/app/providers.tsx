import { createContext, useContext, useState, type ReactNode } from 'react'
import { QueryClientProvider } from '@tanstack/react-query'
import { ApiClient } from '../shared/api/client'
import { IdentityScope, createQueryClient } from './scope'
const Context = createContext<{api: ApiClient; scope: IdentityScope} | null>(null)
export function AppProviders({ children }: {children: ReactNode}) {
  const [services] = useState(() => ({ api: new ApiClient(), scope: new IdentityScope() }))
  // Public responses never share the private identity cache.
  const [publicClient] = useState(createQueryClient)
  return <Context.Provider value={services}><QueryClientProvider client={publicClient}>{children}</QueryClientProvider></Context.Provider>
}
export function useServices() { const services = useContext(Context); if (!services) throw new Error('Missing AppProviders'); return services }
// 4B will mount this boundary only after authoritative identity resolution and
// remount it with the newly rotated scope snapshot on every session transition.
export function PrivateQueryBoundary({ snapshot, children }: {snapshot: ReturnType<IdentityScope['current']>; children: ReactNode}) {
  return <QueryClientProvider key={snapshot.generation} client={snapshot.client}>{children}</QueryClientProvider>
}
