import { expect, it, vi } from 'vitest'
import { IdentityScope } from '../../app/scope'
import { ApiClient, ApiProblem } from '../../shared/api/client'
import { TransportFailure } from '../../shared/api/problems'
import type { Self } from '../../shared/api/contracts'
import { BrowserIdentity } from './session'

const patient: Self = { id: '11111111-1111-4111-8111-111111111111', kind: 'PATIENT',
  email: 'patient@example.test', displayName: 'Sample', memberships: [] }
const anonymous = new ApiProblem(401, 'AUTH_REQUIRED', null)
function fixture() {
  const api = new ApiClient(() => { throw new Error('Unexpected fetch') })
  const me = vi.spyOn(api, 'me').mockRejectedValue(anonymous)
  const scope = new IdentityScope()
  const notify = vi.fn()
  return { api, me, scope, notify, session: new BrowserIdentity(api, scope, notify) }
}
function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>(done => { resolve = done })
  return { promise, resolve }
}

it('uses the latest authoritative read and rejects delayed private results', async () => {
  const { me, session } = fixture()
  const slow = deferred<Self>()
  me.mockReturnValueOnce(slow.promise)
  const first = session.refresh()
  await session.refresh()
  slow.resolve(patient)
  await first
  expect(session.snapshot().state).toBe('anonymous')
})
it('locks writes synchronously and reconciles an interrupted login without replay', async () => {
  const { api, me, scope, session, notify } = fixture()
  await session.refresh()
  const old = scope.current()
  const pending = deferred<Self>()
  const login = vi.spyOn(api, 'login').mockImplementation(async () => {
    await pending.promise
    throw new TransportFailure(true)
  })
  const register = vi.spyOn(api, 'register')
  const first = session.login(patient.email, 'synthetic')
  await session.login(patient.email, 'synthetic')
  await session.register({email:patient.email,displayName:'Sample',password:'synthetic',phone:'+919876543210',address:'Example',gender:'Unspecified',birthDate:'1990-01-01'})
  expect(login).toHaveBeenCalledTimes(1)
  expect(register).not.toHaveBeenCalled()
  expect(session.snapshot().state).toBe('checking')
  expect(scope.isCurrent(old.generation)).toBe(false)
  me.mockResolvedValue(patient)
  pending.resolve(patient)
  await first
  expect(session.snapshot()).toMatchObject({ state: 'member', self: patient, notice: expect.stringContaining('may have completed') })
  expect(notify).toHaveBeenCalledTimes(1)
})
it('clears private cache and denies the layout after a revoked profile write', async () => {
  const { api, me, scope, session } = fixture()
  me.mockResolvedValueOnce(patient)
  await session.refresh()
  const old = scope.current().client
  old.setQueryData(['profile'], patient)
  vi.spyOn(api, 'updateProfile').mockRejectedValue(anonymous)
  await session.rename('Change')
  expect(old.getQueryData(['profile'])).toBeUndefined()
  expect(session.snapshot().state).toBe('anonymous')
})
it('fails closed on unreadable identity and permits a read-only retry', async () => {
  const { me, session } = fixture()
  me.mockRejectedValueOnce(new TransportFailure(false))
  await session.refresh()
  expect(session.snapshot().state).toBe('unavailable')
  await session.refresh()
  expect(session.snapshot().state).toBe('anonymous')
})
it('makes a fresh identity read when peer invalidation races reconciliation', async () => {
  const { api, me, session } = fixture()
  await session.refresh()
  vi.spyOn(api, 'login').mockResolvedValue(patient)
  const slow = deferred<Self>()
  me.mockReturnValueOnce(slow.promise)
  const login = session.login(patient.email, 'synthetic')
  await vi.waitFor(() => expect(me).toHaveBeenCalledTimes(2))
  await session.refresh()
  slow.resolve(patient)
  await login
  expect(session.snapshot().state).toBe('anonymous')
  expect(me).toHaveBeenCalledTimes(3)
})
it('sends the activity header only for explicit confirmation', async () => {
  const seen: Headers[] = []
  const api = new ApiClient(async (_path, options) => {
    seen.push(new Headers(options?.headers))
    return Response.json(patient)
  })
  const session = new BrowserIdentity(api, new IdentityScope(), vi.fn())
  await session.refresh()
  await session.confirmActivity()
  expect(seen.map(h => h.get('X-MedQueue-Activity'))).toEqual([null, 'user'])
})
