// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, within, waitFor } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { MemoryRouter } from 'react-router-dom'
import { App } from '../../app/App'
import { AppProviders } from '../../app/providers'
import { IdentityScope } from '../../app/scope'
import { ApiClient } from '../../shared/api/client'
import type { Self } from '../../shared/api/contracts'
import { BrowserIdentity } from './session'

const a = '11111111-1111-4111-8111-111111111111'
const b = '22222222-2222-4222-8222-222222222222'
const u = '33333333-3333-4333-8333-333333333333'
const patient: Self = { id: u, kind: 'PATIENT', email: 'patient@example.test', displayName: 'Sample', memberships: [] }
const admin: Self = { ...patient, kind: 'SUPER_ADMIN' }
const staff: Self = { ...patient, kind: 'STAFF', memberships: [{ hospitalId: a, role: 'HOSPITAL_ADMIN' }, { hospitalId: b, role: 'DOCTOR' }] }
const unauthorized = () => problem(401, 'AUTH_REQUIRED')
function problem(status: number, code: string) {
  return Response.json({ status, code }, { status, headers: { 'Content-Type': 'application/problem+json' } })
}
function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>(done => { resolve = done })
  return { promise, resolve }
}
let channel: TestChannel | undefined
class TestChannel {
  onmessage?: (event: {data: string}) => void
  constructor() { channel = this }
  postMessage() {}
  close() {}
}
function open(path: string, principal: Self, handle: (path: string, req?: RequestInit) => Response = () => problem(404, 'NOT_FOUND')) {
  let response = (): Response | Promise<Response> => Response.json(principal)
  vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('visible')
  vi.stubGlobal('BroadcastChannel', TestChannel)
  const fetcher = vi.fn(async (path: string, req?: RequestInit) => {
    if (path.endsWith('/csrf')) return Response.json({ headerName: 'X-CSRF-TOKEN', token: 'synthetic' })
    if (path.endsWith('/me') && req?.method === 'GET') return response()
    return handle(path, req)
  })
  vi.stubGlobal('fetch', fetcher)
  render(<AppProviders><MemoryRouter initialEntries={[path]}><App /></MemoryRouter></AppProviders>)
  return { fetcher, respond: (next: () => Response | Promise<Response>) => { response = next } }
}
const fill = (label: string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } })
const value = (label: string) => (screen.getByLabelText(label) as HTMLInputElement | HTMLSelectElement).value
const checked = (node: HTMLElement) => (node as HTMLInputElement).checked
const focus = () => fireEvent.focus(window)
const platform = async () => screen.findByRole('heading', { name: 'Platform administration' })
const profile = async () => screen.findByRole('heading', { name: 'Your profile' })
const commandForm = () => within(screen.getByLabelText('Hospital name').closest('form')!)
const roster = () => Response.json({ page: 0, size: 20, total: 0, items: [] })
afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.restoreAllMocks(); channel = undefined })

it('restores hospital creation fields only after authoritative focus recheck and resets confirmation', async () => {
  const { respond, fetcher } = open('/platform', admin)
  await platform()
  fill('Hospital name', 'Hospital X'); fill('IANA time zone', 'Asia/Kolkata')
  fireEvent.click(commandForm().getByRole('checkbox'))
  const pending = deferred<Response>()
  respond(() => pending.promise); focus()
  expect(screen.queryByLabelText('Hospital name')).toBeNull()
  pending.resolve(Response.json(admin)); await platform()
  expect(value('Hospital name')).toBe('Hospital X')
  expect(value('IANA time zone')).toBe('Asia/Kolkata')
  expect(checked(commandForm().getByRole('checkbox'))).toBe(false)
  expect(fetcher.mock.calls.every(([path, req]) => path.endsWith('/me') && req?.method === 'GET')).toBe(true)
})
it('restores rename operation and target without carrying fields to a different operation', async () => {
  open('/platform', admin); await platform()
  fill('Operation', 'rename')
  const box = commandForm()
  fireEvent.change(box.getByLabelText('Hospital ID'), { target: { value: a } })
  fill('Hospital name', 'New name'); focus(); await platform()
  expect(value('Operation')).toBe('rename')
  expect((commandForm().getByLabelText('Hospital ID') as HTMLInputElement).value).toBe(a)
  expect(value('Hospital name')).toBe('New name')
  fill('Operation', 'create'); focus(); await platform()
  expect(value('Operation')).toBe('create'); expect(value('Hospital name')).toBe('')
})
it('restores an unsaved profile name including an intentionally empty field', async () => {
  open('/profile', patient); await profile()
  fill('Display name', 'Unsaved'); focus(); await profile(); expect(value('Display name')).toBe('Unsaved')
  fill('Display name', ''); focus(); await profile(); expect(value('Display name')).toBe('')
})
it('restores permitted local grant fields but never password or confirmation', async () => {
  open(`/h/${a}/workspace`, staff, () => roster())
  await screen.findByText('Grant hospital staff access')
  fill('Staff role', 'CLINICAL_STAFF'); fill('Account source', 'new')
  fill('Staff display name', 'Draft staff'); fill('Staff email', 'staff@example.test'); fill('Initial password', 'synthetic-password')
  fireEvent.click(screen.getByRole('checkbox')); focus()
  await screen.findByText('Grant hospital staff access')
  expect(value('Staff role')).toBe('CLINICAL_STAFF'); expect(value('Account source')).toBe('new')
  expect(value('Staff display name')).toBe('Draft staff'); expect(value('Staff email')).toBe('staff@example.test')
  expect(value('Initial password')).toBe(''); expect(checked(screen.getByRole('checkbox'))).toBe(false)
  fill('Account source', 'existing'); fill('Staff account ID', u); focus()
  await screen.findByText('Grant hospital staff access'); expect(value('Staff account ID')).toBe(u)
  fill('Account source', 'new'); expect(value('Staff email')).toBe(''); expect(value('Staff display name')).toBe('')
})
it('keeps platform grant target separate from the facility command draft', async () => {
  open('/platform', admin); await platform()
  fill('Hospital name', 'Facility draft'); fill('Hospital ID', a); fill('Staff account ID', u)
  focus(); await platform()
  expect(value('Hospital name')).toBe('Facility draft'); expect(value('Hospital ID')).toBe(a); expect(value('Staff account ID')).toBe(u)
})
it('discards private drafts on principal replacement even with the same account type', async () => {
  const { respond } = open('/platform', admin); await platform(); fill('Hospital name', 'Private draft')
  respond(() => Response.json({ ...admin, id: b })); focus(); await platform()
  expect(value('Hospital name')).toBe('')
  respond(() => Response.json(admin)); focus(); await platform(); expect(value('Hospital name')).toBe('')
})
it('discards drafts when hospital administrator authorization is revoked or restored', async () => {
  const { respond } = open(`/h/${a}/workspace`, staff, () => roster())
  await screen.findByText('Grant hospital staff access'); fill('Staff account ID', u)
  respond(() => Response.json({ ...staff, memberships: [{ hospitalId: a, role: 'DOCTOR' }] })); focus()
  await screen.findByRole('heading', { name: 'Doctor' }); expect(screen.queryByText('Grant hospital staff access')).toBeNull()
  respond(() => Response.json(staff)); focus(); await screen.findByText('Grant hospital staff access')
  expect(value('Staff account ID')).toBe('')
})
it('discards a roster draft after server denial even if identity still has the grant', async () => {
  let allowed = true
  open(`/h/${a}/workspace`, staff, () => allowed ? roster() : problem(403, 'FORBIDDEN'))
  await screen.findByText('Grant hospital staff access'); fill('Staff account ID', u)
  allowed = false; focus(); await screen.findByText('Access denied.'); expect(screen.queryByText('Grant access')).toBeNull()
  allowed = true; fireEvent.click(screen.getByRole('button', { name: 'Retry roster' }))
  await screen.findByText('Grant hospital staff access'); expect(value('Staff account ID')).toBe('')
})
it('discards draft on session failure and does not restore it on retry', async () => {
  const { respond } = open('/profile', patient); await profile(); fill('Display name', 'Private draft')
  respond(() => Response.json({})); focus(); await screen.findByRole('heading', { name: 'Account unavailable' })
  expect(screen.queryByLabelText('Display name')).toBeNull()
  respond(() => Response.json(patient)); fireEvent.click(screen.getByRole('button', { name: 'Check session again' }))
  await profile(); expect(value('Display name')).toBe(patient.displayName)
})
it('discards private draft on session expiry and a later login by the same user', async () => {
  const { respond } = open('/profile', patient, path => {
    if (path.endsWith('/login')) { respond(() => Response.json(patient)); return Response.json(patient) }
    return problem(404, 'NOT_FOUND')
  })
  await profile(); fill('Display name', 'Private draft'); respond(unauthorized); focus()
  await screen.findByRole('heading', { name: 'Sign in' }); expect(screen.queryByLabelText('Display name')).toBeNull()
  fill('Email', patient.email); fill('Password', 'synthetic-password'); fireEvent.click(screen.getByRole('button', { name: 'Sign in' }))
  await profile(); expect(value('Display name')).toBe(patient.displayName)
})
it('discards draft on explicit logout and subsequent login', async () => {
  const { respond } = open('/profile', patient, path => {
    if (path.endsWith('/logout')) { respond(unauthorized); return new Response(null, { status: 204 }) }
    if (path.endsWith('/login')) { respond(() => Response.json(patient)); return Response.json(patient) }
    return problem(404, 'NOT_FOUND')
  })
  await profile(); fill('Display name', 'Private draft'); fireEvent.click(screen.getByRole('button', { name: 'Sign out' }))
  await screen.findByRole('heading', { name: 'Sign in' }); fill('Email', patient.email); fill('Password', 'synthetic-password')
  fireEvent.click(screen.getByRole('button', { name: 'Sign in' })); await profile(); expect(value('Display name')).toBe(patient.displayName)
})
it('discards draft on peer session invalidation even when the principal is unchanged', async () => {
  const { fetcher } = open('/profile', patient); await profile(); fill('Display name', 'Private draft')
  act(() => channel!.onmessage!({ data: 'session-changed' }))
  await waitFor(() => expect(fetcher.mock.calls.filter(([path]) => path.endsWith('/me')).length).toBe(2))
  await waitFor(() => expect(value('Display name')).toBe(patient.displayName))
})
it('discards a draft when leaving its route and returning', async () => {
  open('/profile', admin); await profile(); fill('Display name', 'Private draft')
  fireEvent.click(screen.getByRole('link', { name: 'Platform administration' })); await platform()
  fireEvent.click(screen.getByRole('link', { name: 'My account' })); await profile()
  expect(value('Display name')).toBe(admin.displayName)
})
it('clears submitted and unrelated drafts before a mutation and never replays it on focus', async () => {
  let writes = 0
  open('/platform', admin, (path, req) => {
    expect(path).toBe('/api/v1/platform/hospitals'); expect(req?.method).toBe('POST'); writes++
    return Response.json({ id: a, name: 'Hospital X', zoneId: 'UTC', active: true }, { status: 201 })
  })
  await platform(); fill('Hospital name', 'Hospital X'); fill('IANA time zone', 'UTC'); fill('Staff account ID', u)
  fireEvent.click(commandForm().getByRole('checkbox')); fireEvent.click(commandForm().getByRole('button'))
  await screen.findByText('Hospital created. Hospital ID: ' + a)
  expect(value('Hospital name')).toBe(''); expect(value('Staff account ID')).toBe('')
  focus(); await platform(); expect(writes).toBe(1); expect(value('Hospital name')).toBe('')
})
it('rejects obsolete draft handlers and delayed focus results after peer invalidation', async () => {
  const api = new ApiClient()
  const me = vi.spyOn(api, 'me').mockResolvedValue(admin)
  const scope = new IdentityScope(), session = new BrowserIdentity(api, scope, vi.fn())
  await session.refresh(); const old = scope.current().generation
  session.writeDraft(old, 'platform', 'name', 'Draft')
  const pending = deferred<Self>(); me.mockReturnValueOnce(pending.promise)
  const recheck = session.refreshOnFocus()
  expect(session.readDraft(scope.current().generation, 'platform', 'name')).toBeUndefined()
  await session.refresh(); pending.resolve(admin); await recheck
  session.writeDraft(old, 'platform', 'name', 'Obsolete')
  expect(session.readDraft(scope.current().generation, 'platform', 'name')).toBeUndefined()
})
it('allows drafts only for the current authorized form and rejects credential fields', async () => {
  const api = new ApiClient(); vi.spyOn(api, 'me').mockResolvedValue(staff)
  const scope = new IdentityScope(), session = new BrowserIdentity(api, scope, vi.fn())
  await session.refresh(); const gen = scope.current().generation
  session.writeDraft(gen, `grant:${a}`, 'userId', u)
  session.writeDraft(gen, `grant:${b}`, 'userId', u)
  session.writeDraft(gen, 'platform', 'name', 'Denied')
  // Deliberately bypass the compile-time field type to exercise the runtime allowlist.
  const password = 'password' as Parameters<typeof session.writeDraft>[2]
  session.writeDraft(gen, `grant:${a}`, password, 'synthetic-secret')
  expect(session.readDraft(gen, `grant:${a}`, 'userId')).toBe(u)
  expect(session.readDraft(gen, `grant:${b}`, 'userId')).toBeUndefined()
  expect(session.readDraft(gen, 'platform', 'name')).toBeUndefined()
  expect(session.readDraft(gen, `grant:${a}`, password)).toBeUndefined()
})
it('keeps drafts across overlapping focus reads only for the latest matching authorization', async () => {
  const api = new ApiClient(); const me = vi.spyOn(api, 'me').mockResolvedValue(staff)
  const scope = new IdentityScope(), session = new BrowserIdentity(api, scope, vi.fn())
  await session.refresh(); session.writeDraft(scope.current().generation, `grant:${a}`, 'userId', u)
  const slow = deferred<Self>(); me.mockReturnValueOnce(slow.promise)
  const first = session.refreshOnFocus()
  me.mockResolvedValueOnce({ ...staff, memberships: [...staff.memberships].reverse() })
  await session.refreshOnFocus()
  slow.resolve({ ...staff, memberships: [] }); await first
  expect(session.readDraft(scope.current().generation, `grant:${a}`, 'userId')).toBe(u)
})
it('discards private fields when a peer logout reaches the tab before focus', async () => {
  const { respond } = open('/profile', patient); await profile(); fill('Display name', 'Private draft')
  respond(unauthorized); act(() => channel!.onmessage!({ data: 'session-changed' }))
  await screen.findByRole('heading', { name: 'Sign in' })
  expect(screen.queryByDisplayValue('Private draft')).toBeNull()
  respond(() => Response.json(patient)); focus(); await profile()
  expect(value('Display name')).toBe(patient.displayName)
})
it('requires fresh roster revocation confirmation after focus', async () => {
  open(`/h/${a}/workspace`, staff, () => Response.json({ page: 0, size: 20, total: 1,
    items: [{ userId: u, displayName: 'Review Doctor', role: 'DOCTOR', active: true }] }))
  const button = await screen.findByRole('button', { name: /Revoke Doctor/ }); fireEvent.click(button)
  expect(screen.getByRole('button', { name: 'Confirm change' })).toBeTruthy()
  focus(); await screen.findByRole('button', { name: /Revoke Doctor/ })
  expect(screen.queryByRole('button', { name: 'Confirm change' })).toBeNull()
})
