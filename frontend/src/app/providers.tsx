import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from 'react'
import { QueryClientProvider } from '@tanstack/react-query'
import { ApiClient } from '../shared/api/client'
import { IdentityScope, createQueryClient } from './scope'
import { BrowserIdentity } from '../features/identity/session'
const Context = createContext<{api: ApiClient; scope: IdentityScope; identity: BrowserIdentity} | null>(null)
export function AppProviders({ children }: {children: ReactNode}) {
  const peers = useRef<BroadcastChannel | null>(null)
  const [services] = useState(() => {
    const api = new ApiClient()
    const scope = new IdentityScope()
    const identity = new BrowserIdentity(api, scope, () => peers.current?.postMessage('session-changed'))
    return { api, scope, identity }
  })
  useEffect(() => {
    if (typeof BroadcastChannel === 'undefined') return
    const channel = new BroadcastChannel('medqueue-session')
    peers.current = channel
    channel.onmessage = event => {
      if (event.data === 'session-changed') void services.identity.refresh()
    }
    return () => { peers.current = null; channel.close() }
  }, [services])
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
