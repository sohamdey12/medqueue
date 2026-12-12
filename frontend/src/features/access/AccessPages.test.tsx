// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { MemoryRouter } from 'react-router-dom'
import { App } from '../../app/App'
import { AppProviders } from '../../app/providers'
import type { Role, Self } from '../../shared/api/contracts'

const a = '11111111-1111-4111-8111-111111111111'
const b = '22222222-2222-4222-8222-222222222222'
const u = '33333333-3333-4333-8333-333333333333'
const patient: Self = { id: u, email: 'synthetic@example.test', kind: 'PATIENT', displayName: 'Sample', memberships: [] }
const platform: Self = { ...patient, kind: 'SUPER_ADMIN' }
const staff = (role: Role): Self => ({ ...patient, kind: 'STAFF', memberships: [{ hospitalId: a, role }, { hospitalId: b, role: 'DOCTOR' }] })
const url = (h: string) => '/h/' + h + '/workspace'
const page = (items: unknown[], total = items.length, index = 0) => Response.json({ page: index, size: 20, items, total })
const err = (status: number, code: string) => Response.json({ status, code, detail: 'private diagnostic' },
  { status, headers: { 'Content-Type': 'application/problem+json' } })
function open(path: string, self: Self | null, handle: (path: string, req?: RequestInit) => Response = () => err(404, 'NOT_FOUND')) {
  const fetcher = vi.fn(async (path: string, req?: RequestInit) => {
    if (path.endsWith('/me')) return self ? Response.json(self) : err(401, 'AUTH_REQUIRED')
    if (path.endsWith('/csrf')) return Response.json({ headerName: 'X-CSRF-TOKEN', token: 'synthetic' })
    return handle(path, req)
  })
  vi.stubGlobal('fetch', fetcher)
  render(<AppProviders><MemoryRouter initialEntries={[path]}><App /></MemoryRouter></AppProviders>)
  return fetcher
}
afterEach(() => { cleanup(); vi.unstubAllGlobals() })

it('pages the anonymous directory without resolving identity', async () => {
  const requests = open('/hospitals', null, path => path.includes('page=1') ? page([], 21, 1)
    : page([{ id: a, name: 'North', zoneId: 'UTC' }], 21))
  await screen.findByText('North')
  fireEvent.click(screen.getByRole('button', { name: 'Next' }))
  await screen.findByText('No active hospitals on this page.')
  expect(requests.mock.calls.every(([path]) => path.startsWith('/api/v1/hospitals?'))).toBe(true)
})
it('recovers from directory failure with an explicit retry', async () => {
  let down = true
  open('/hospitals', null, () => down ? err(503, 'TEMPORARILY_UNAVAILABLE') : page([]))
  await screen.findByRole('alert'); down = false
  fireEvent.click(screen.getByText('Retry directory'))
  await screen.findByText('No active hospitals on this page.')
})
it.each(['DOCTOR', 'RECEPTIONIST', 'CLINICAL_STAFF'] as const)('shows scoped %s workspace without administration data', async role => {
  const req = open(url(a), staff(role))
  await screen.findByRole('heading', { name: 'Hospital workspace' })
  expect(screen.queryByText('Staff roster')).toBeNull()
  expect(req.mock.calls.every(([path]) => path.endsWith('/me'))).toBe(true)
})
it.each([[patient, url(a)], [platform, url(a)], [staff('HOSPITAL_ADMIN'), '/platform'], [staff('DOCTOR'), url(u)]] as const)(
  'denies an unauthorized route before fetching tenant data', async (self, path) => {
    const req = open(path, self)
    await screen.findByText('Access unavailable')
    expect(req.mock.calls.every(([path]) => path.endsWith('/me'))).toBe(true)
  })
it('limits the local admin role to its own hospital', async () => {
  const req = open(url(b), staff('HOSPITAL_ADMIN'))
  await screen.findByRole('heading', { name: 'Doctor' })
  expect(req.mock.calls.some(([path]) => path.includes('/staff'))).toBe(false)
})
it('filters the scoped roster, confirms revocation, and never offers hospital-admin revocation locally', async () => {
  const writes: string[] = []
  open(url(a), staff('HOSPITAL_ADMIN'), (path, req) => {
    if (req?.method === 'DELETE') { writes.push(path); return new Response(null, { status: 204 }) }
    return page([{ userId: u, role: path.includes('role=DOCTOR') ? 'DOCTOR' : 'HOSPITAL_ADMIN', active: true, displayName: 'Sample' }])
  })
  await screen.findByText('Grant hospital staff access')
  expect(screen.queryByRole('button', { name: /Revoke/ })).toBeNull()
  fireEvent.change(screen.getByLabelText('Filter by role'), { target: { value: 'DOCTOR' } })
  fireEvent.click(await screen.findByRole('button', { name: /Revoke Doctor/ }))
  fireEvent.click(screen.getByText('Cancel'))
  expect(writes).toEqual([])
  fireEvent.click(screen.getByRole('button', { name: /Revoke Doctor/ }))
  fireEvent.click(screen.getByText('Confirm change'))
  await screen.findByText('Change saved.')
  expect(writes).toEqual([`/api/v1/hospitals/${a}/staff/${u}/roles/DOCTOR`])
})
it('blocks roster content and writes after a server denial', async () => {
  open(url(a), staff('HOSPITAL_ADMIN'), () => err(403, 'FORBIDDEN'))
  await screen.findByText('Access denied.')
  expect(screen.queryByText('Grant access')).toBeNull()
})
it.each(['new','existing'])('submits only the selected %s staff reference to the local hospital', async mode => {
  const writes: unknown[] = []
  open(url(a), staff('HOSPITAL_ADMIN'), (path, req) => {
    if (req?.method === 'POST') {
      writes.push([path, JSON.parse(String(req.body))])
      return Response.json({ hospitalId: a, userId: u, role: 'DOCTOR', active: true }, { status: 201 })
    }
    return page([])
  })
  await screen.findByText('Grant hospital staff access')
  const fill = (name: string, value: string) => fireEvent.change(screen.getByLabelText(name), { target: { value } })
  fill('Account source', mode)
  if (mode === 'new') {
    fill('Staff display name','Sample'); fill('Staff email', patient.email); fill('Initial password',' synthetic test ')
  } else fill('Staff account ID', u)
  fireEvent.click(screen.getByRole('checkbox'))
  fireEvent.click(screen.getByRole('button', { name: 'Grant access' }))
  await screen.findByText('Grant saved. Staff ID: ' + u)
  expect(writes).toEqual([[`/api/v1/hospitals/${a}/staff`, mode === 'existing' ? { staffUserId: u, role: 'DOCTOR' } :
    { email: patient.email, displayName: 'Sample', initialPassword: ' synthetic test ', role: 'DOCTOR' }]])
})
it.each(['create','rename','activate','retire','revoke','deactivate'] as const)('maps platform operation %s to one confirmed command', async op => {
  const writes: unknown[] = []
  open('/platform', platform, (path, req) => {
    writes.push([req?.method, path, req?.body ? JSON.parse(String(req.body)) : null])
    if (op === 'revoke') return new Response(null, { status: 204 })
    return Response.json(op === 'deactivate' ? { id: u, active: false } :
      { id: a, name: 'North', zoneId: 'UTC', active: op !== 'retire' }, { status: op === 'create' ? 201 : 200 })
  })
  fireEvent.change(await screen.findByLabelText('Operation'), { target: { value: op } })
  const form = document.querySelector('form')!
  const box = within(form)
  const fill = (name: string, value: string) => fireEvent.change(box.getByLabelText(name), { target: { value } })
  if (op !== 'create' && op !== 'deactivate') fill('Hospital ID', a)
  if (op === 'create' || op === 'rename') fill('Hospital name', 'North')
  if (op === 'create') fill('IANA time zone','UTC')
  if (op === 'deactivate' || op === 'revoke') fill('Account ID', u)
  fireEvent.click(box.getByRole('button'))
  expect(writes).toEqual([])
  fireEvent.click(box.getByRole('checkbox')); fireEvent.click(box.getByRole('button'))
  const base = '/api/v1/platform/hospitals'
  const expected = {
    create: ['POST', base, { name: 'North', zoneId: 'UTC' }],
    rename: ['PATCH', base+'/'+a, { name: 'North' }], activate: ['PATCH', base+'/'+a, { active: true }],
    retire: ['PATCH', base+'/'+a, { active: false }], revoke: ['DELETE', base+'/'+a+'/admins/'+u, null],
    deactivate: ['PATCH', '/api/v1/platform/accounts/'+u, { active: false }],
  }
  await waitFor(() => expect(writes).toEqual([expected[op]]))
  await screen.findByText(op === 'create' ? 'Hospital created. Hospital ID: '+a : 'Change saved.')
})
it('handles platform grant conflicts without replay or raw diagnostics', async () => {
  let writes = 0
  open('/platform', platform, (path, req) => {
    expect(path).toBe('/api/v1/platform/hospitals/'+a+'/admins')
    expect(JSON.parse(String(req?.body))).toEqual({staffUserId:u})
    writes++; return err(409,'GRANT_EXISTS')
  })
  await screen.findByText('Grant hospital administrator access')
  const box = within(screen.getByLabelText('Account source').closest('form')!)
  fireEvent.change(box.getByLabelText('Hospital ID'), { target: { value: a } })
  fireEvent.change(box.getByLabelText('Staff account ID'), { target: { value: u } })
  fireEvent.click(box.getByRole('checkbox')); fireEvent.click(box.getByText('Grant access'))
  await screen.findByText('This role is already assigned.')
  expect(writes).toBe(1); expect(screen.queryByText('private diagnostic')).toBeNull()
})

// These checks exercise the shared write coordinator independently of the router.
it('rejects an overlapping admin command and never displays its receipt to a replacement principal', async () => {
  const { BrowserIdentity } = await import('../identity/session')
  const { ApiClient } = await import('../../shared/api/client')
  const { IdentityScope } = await import('../../app/scope')
  const api = new ApiClient()
  vi.spyOn(api, 'me').mockResolvedValueOnce(platform).mockResolvedValue({ ...patient, id: b })
  const session = new BrowserIdentity(api, new IdentityScope(), vi.fn())
  await session.refresh()
  let finish!: (s: string) => void
  const delayed = new Promise<string>(done => { finish = done })
  const first = session.administer(undefined, () => delayed)
  const duplicate = vi.fn()
  await session.administer(undefined, duplicate)
  expect(duplicate).not.toHaveBeenCalled()
  finish('private operator receipt')
  await first
  expect(session.snapshot()).toMatchObject({ state: 'member', notice: '' })
  await session.administer(undefined, duplicate)
  expect(duplicate).not.toHaveBeenCalled()
})
it('never replays an ambiguous grant and asks the operator to verify its outcome', async () => {
  let writes = 0
  open('/platform', platform, () => { writes++; throw new Error('network') })
  await screen.findByText('Grant hospital administrator access')
  const box = within(screen.getByLabelText('Account source').closest('form')!)
  fireEvent.change(box.getByLabelText('Hospital ID'), { target: { value: a } })
  fireEvent.change(box.getByLabelText('Staff account ID'), { target: { value: u } })
  fireEvent.click(box.getByRole('checkbox')); fireEvent.click(box.getByText('Grant access'))
  await screen.findByText(/The change may have completed/)
  expect(writes).toBe(1)
})

it('submits a hospital search from home and retains the search term', async () => {
  const requests = open('/', null, () => page([{id:a,name:'North Hospital',zoneId:'Asia/Kolkata'}]))
  fireEvent.change(screen.getByRole('searchbox'), {target:{value:'North'}})
  fireEvent.click(screen.getByRole('button',{name:'Find Hospitals'}))
  expect(await screen.findByRole('heading',{name:'North Hospital'})).toBeTruthy()
  expect(requests.mock.calls.some(([url])=>url.endsWith('&q=North'))).toBe(true)
  expect(screen.queryByText('Asia/Kolkata')).toBeNull()
})

it('links a matching doctor to the correct hospital assignment', async () => {
  open('/doctors?q=Medicine', null, url => url.includes('&q=Medicine') ? page([{
    hospitalId:a, doctorId:b, displayName:'Dr Sample', specialty:'Medicine',
    hospitalName:'North Hospital', departmentName:'Outpatient medicine'
  }]) : page([]))
  expect(await screen.findByRole('heading',{name:'Dr Sample'})).toBeTruthy()
  expect(screen.getByRole('link',{name:'View available times'}).getAttribute('href')).toBe('/hospitals/'+a+'/doctors/'+b)
})
