import { useLayoutEffect, useState } from 'react'
import { Link, Navigate, useOutletContext, useParams } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { useServices } from '../../app/providers'
import { ApiProblem } from '../../shared/api/client'
import { roles, type Role, type Self, type SubordinateRole } from '../../shared/api/contracts'
import type { AccountContext } from '../identity/IdentityPages'
import { GrantForm, PlatformForms, ConfirmCommand } from './Commands'

export const roleName: Record<Role, string> = {
  DOCTOR: 'Doctor', CLINICAL_STAFF: 'Clinical staff', RECEPTIONIST: 'Receptionist', HOSPITAL_ADMIN: 'Hospital administrator',
}

export function WorkspaceLinks({ self }: { self: Self }) {
  if (self.kind === 'SUPER_ADMIN') return <p><Link to="/platform">Platform administration</Link></p>
  if (self.kind !== 'STAFF') return null
  const hospitals = [...new Set(self.memberships.map(m => m.hospitalId))]
  return <nav aria-label="Hospital workspaces"><h2>Your hospitals</h2>
    {hospitals.length === 0 && <p>No active hospital memberships.</p>}
    <ul>{hospitals.map(h => <li key={h}><Link to={`/h/${h}/workspace`}>Hospital {h}</Link>
      {' â€” '}{self.memberships.filter(m => m.hospitalId === h).map(m => roleName[m.role]).join(', ')}</li>)}</ul>
  </nav>
}

function Paging({ page, total, select }: { page: number; total: number; select: (page: number) => void }) {
  return <nav aria-label="Results pages"><button disabled={!page} onClick={() => select(page - 1)}>Previous</button>
    {' '}Page {page + 1}{' '}<button disabled={(page + 1) * 20 >= total} onClick={() => select(page + 1)}>Next</button></nav>
}

export function Hospitals() {
  const { api } = useServices()
  const [page, select] = useState(0)
  const result = useQuery({ queryKey: ['hospitals', page], queryFn: ({ signal }) => api.hospitals(page, 20, { signal }) })
  return <section><h1>Active hospitals</h1>
    {result.isPending ? <p role="status">Loading hospitalsâ€¦</p> : result.isError
      ? <><p role="alert">Hospital directory unavailable.</p><button onClick={() => void result.refetch()}>Retry directory</button></>
      : <>{!result.data.items.length && <p>No active hospitals on this page.</p>}
        <ul>{result.data.items.map(h => <li key={h.id}><strong>{h.name}</strong> Â· {h.zoneId}<br/>Hospital ID: {h.id}</li>)}</ul>
        <Paging page={page} total={result.data.total} select={select} /></>}
  </section>
}

export function Platform() {
  const { self } = useOutletContext<AccountContext>()
  if (!self) return <Navigate to="/login" replace />
  return self.kind === 'SUPER_ADMIN' ? <><h1>Platform administration</h1><Link to="/hospitals">Find a hospital ID</Link><PlatformForms /></> : <Denied />
}

function Denied() { return <><h1>Access unavailable</h1><Link to="/profile">Return to profile</Link></> }

export function HospitalWorkspace() {
  const { hospitalId = '' } = useParams()
  const { self } = useOutletContext<AccountContext>()
  if (!self) return <Navigate to="/login" replace />
  const grants = self.kind === 'STAFF' ? self.memberships.filter(m => m.hospitalId === hospitalId) : []
  if (!grants.length) return <Denied />
  return <><h1>Hospital workspace</h1><p>Hospital ID: {hospitalId}</p>
    {grants.map(m => <h2 key={m.role}>{roleName[m.role]}</h2>)}
    {grants.some(m => m.role === 'HOSPITAL_ADMIN') && <Roster key={hospitalId} hospital={hospitalId} />}
    <Link to="/profile">Your profile</Link></>
}

function Roster({ hospital }: { hospital: string }) {
  const { api, identity } = useServices()
  const [page, select] = useState(0)
  const [role, setRole] = useState<Role>()
  const result = useQuery({ queryKey: ['roster', hospital, page, role ?? 'all'],
    queryFn: ({ signal }) => api.roster(hospital, page, 20, role, { signal }) })
  // A server denial or unreadable roster must not leave an eligible draft behind.
  useLayoutEffect(() => { if (result.isError) identity.clearDrafts() }, [identity, result.isError])
  if (result.error instanceof ApiProblem && result.error.status === 401) return <><p role="alert">Your session needs verification.</p>
    <button onClick={identity.refresh}>Check session again</button></>
  if (result.isError) return <><p role="alert">{result.error instanceof ApiProblem ? result.error.message : 'Roster unavailable.'}</p>
    <button onClick={() => void result.refetch()}>Retry roster</button></>
  return <><h3>Staff roster</h3><label>Filter by role <select value={role ?? ''} onChange={e => {
    setRole(e.target.value as Role || undefined); select(0)
  }}><option value="">All roles</option>{roles.map(r => <option key={r} value={r}>{roleName[r]}</option>)}</select></label>
    {result.isPending ? <p role="status">Loading rosterâ€¦</p> : <>
      {!result.data.items.length && <p>No matching staff on this page.</p>}
      <ul>{result.data.items.map(m => <li key={m.userId + m.role}>{m.displayName} Â· {roleName[m.role]} Â· {m.active ? 'Active' : 'Inactive'}
        {m.active && m.role !== 'HOSPITAL_ADMIN' && <ConfirmCommand hospital={hospital} label={`Revoke ${roleName[m.role]} for ${m.displayName} (${m.userId})`}
          action={() => api.revokeStaff(hospital, m.userId, m.role as SubordinateRole)} />}
      </li>)}</ul><Paging page={page} total={result.data.total} select={select} />
      <GrantForm hospital={hospital} /></>}
  </>
}
