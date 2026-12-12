import { useLayoutEffect, useState } from 'react'
import { Link, Navigate, useOutletContext, useParams, useSearchParams } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { useServices } from '../../app/providers'
import { ApiProblem } from '../../shared/api/client'
import { roles, type Role, type Self, type SubordinateRole } from '../../shared/api/contracts'
import type { AccountContext } from '../identity/IdentityPages'
import { Button, Feedback, Panel } from '../../shared/ui/Primitives'
import { DirectorySearch } from './Discovery'
import { GrantForm, PlatformForms, ConfirmCommand } from './Commands'
import { usePrivateDraft } from '../identity/usePrivateDraft'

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
      {' — '}{self.memberships.filter(m => m.hospitalId === h).map(m => roleName[m.role]).join(', ')}</li>)}</ul>
  </nav>
}

function Paging({ page, total, select }: { page: number; total: number; select: (page: number) => void }) {
  return <nav aria-label="Results pages"><Button variant="secondary" disabled={!page} onClick={() => select(page - 1)}>Previous</Button>
    {' '}Page {page + 1}{' '}<Button variant="secondary" disabled={(page + 1) * 20 >= total} onClick={() => select(page + 1)}>Next</Button></nav>
}

export function Hospitals() {
  const [params] = useSearchParams()
  const search = params.get('q') ?? ''
  return <HospitalResults key={search} search={search}/>
}

function HospitalResults({search}: {search: string}) {
  const { api } = useServices()
  const [page, select] = useState(0)
  const result = useQuery({ queryKey: ['hospitals', page, search], staleTime: 30_000, refetchOnMount: 'always', queryFn: ({ signal }) => api.hospitals(page, 20, { signal }, search) })
  return <Panel className="mq-public-enter"><div className="mq-section-heading"><div><p className="eyebrow">Care directory</p><h1>Find Hospitals</h1></div><Button variant="secondary" disabled={result.isFetching} onClick={() => void result.refetch()}>Refresh directory</Button></div>
    <DirectorySearch target="/hospitals" initial={search}/>
    {result.isPending ? <Feedback tone="loading">Loading hospitals…</Feedback> : result.isError
      ? <><Feedback tone="error">Hospital directory unavailable.</Feedback><Button onClick={() => void result.refetch()}>Retry directory</Button></>
      : <>{!result.data.items.length && <p>No active hospitals on this page.</p>}
        <ul className="mq-record-grid">{result.data.items.map(h => <li key={h.id}><h2>{h.name}</h2><p>{h.location ?? 'Location not listed'}</p><details><summary>Hospital reference</summary>{h.id}</details><p><Link to={`/hospitals/${h.id}/doctors`}>Doctors and availability</Link></p></li>)}</ul>
        <Paging page={page} total={result.data.total} select={select} /></>}
  </Panel>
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
    <p><Link to={`/h/${hospitalId}/schedule`}>Consultation scheduling</Link></p><Link to="/profile">Your profile</Link></>
}

function Roster({ hospital }: { hospital: string }) {
  const { api, identity } = useServices()
  const draft = usePrivateDraft(`roster:${hospital}`)
  const [page, setPage] = useState(() => { const value = Number(draft.read('page', '0')); return Number.isSafeInteger(value) && value >= 0 && value <= 2147483647 ? value : 0 })
  const [role, setRole] = useState<Role | undefined>(() => { const value = draft.read('filter'); return roles.find(r => r === value) })
  const select = (value: number) => { draft.write('page', String(value)); setPage(value) }
  const result = useQuery({ queryKey: ['roster', hospital, page, role ?? 'all'],
    queryFn: ({ signal }) => api.roster(hospital, page, 20, role, { signal }) })
  // A server denial or unreadable roster must not leave an eligible draft behind.
  useLayoutEffect(() => { if (result.isError) identity.clearDrafts() }, [identity, result.isError])
  if (result.error instanceof ApiProblem && result.error.status === 401) return <><Feedback tone="error">Your session needs verification.</Feedback>
    <Button onClick={identity.refresh}>Check session again</Button></>
  if (result.isError) return <><Feedback tone="error">{result.error instanceof ApiProblem ? result.error.message : 'Roster unavailable.'}</Feedback>
    <Button onClick={() => void result.refetch()}>Retry roster</Button></>
  return <><h3>Staff roster</h3><label>Filter by role <select value={role ?? ''} onChange={e => {
    draft.write('filter', e.target.value); setRole(e.target.value as Role || undefined); select(0)
  }}><option value="">All roles</option>{roles.map(r => <option key={r} value={r}>{roleName[r]}</option>)}</select></label>
    {result.isPending ? <Feedback tone="loading">Loading roster…</Feedback> : <>
      {!result.data.items.length && <p>No matching staff on this page.</p>}
      <ul className="mq-roster-list">{result.data.items.map(m => <li key={m.userId + m.role}>{m.displayName} · {roleName[m.role]} · {m.active ? 'Active' : 'Inactive'}
        {m.active && m.role !== 'HOSPITAL_ADMIN' && <ConfirmCommand hospital={hospital} label={`Revoke ${roleName[m.role]} for ${m.displayName} (${m.userId})`}
          action={() => api.revokeStaff(hospital, m.userId, m.role as SubordinateRole)} />}
      </li>)}</ul><Paging page={page} total={result.data.total} select={select} />
      <GrantForm hospital={hospital} /></>}
  </>
}
