import { useEffect, useLayoutEffect, useState, useSyncExternalStore, type FormEvent } from 'react'
import { Link, Navigate, Outlet, useLocation, useOutletContext } from 'react-router-dom'
import { PrivateQueryBoundary, useServices } from '../../app/providers'
import type { Self } from '../../shared/api/contracts'
import type { BrowserIdentity } from './session'
import { usePrivateDraft } from './usePrivateDraft'

import { Button, Feedback, Panel } from '../../shared/ui/Primitives'
import { WorkspaceFrame } from '../../app/Shell'
import { WorkspaceLinks } from '../access/AccessPages'

export type AccountContext = { identity: BrowserIdentity; self?: Self }
export function IdentityLayout() {
  const { identity } = useServices()
  const view = useSyncExternalStore(identity.subscribe, identity.snapshot)
  const [entered, setEntered] = useState(false)
  const { pathname } = useLocation()
  // The layout survives focus rechecks; leaving a route discards its drafts.
  useLayoutEffect(() => () => identity.clearDrafts(), [identity, pathname])
  useEffect(() => {
    void identity.refresh()
    setEntered(true)
    const onFocus = () => { if (document.visibilityState !== 'hidden') void identity.refreshOnFocus() }
    window.addEventListener('focus', onFocus)
    return () => window.removeEventListener('focus', onFocus)
  }, [identity])
  if (!entered || view.state === 'checking') {
    const workspace = pathname === '/profile' || pathname === '/platform' || pathname === '/appointments' || /^\/hospitals\/[^/]+\/doctors\/[^/]+\/book\/?$/.test(pathname) || /^\/h\/[^/]+\/(?:workspace|schedule)\/?$/.test(pathname)
    return <div className={workspace ? 'mq-workspace mq-checking' : 'mq-checking'}>
      {workspace && <div className="mq-neutral-rail" aria-hidden="true"><span/><span/><span/></div>}
      <Panel aria-busy="true" className={workspace ? 'mq-workspace-content mq-neutral-content' : 'mq-session-panel mq-neutral-content'}><Feedback tone="loading">Checking your session…</Feedback><div className="mq-skeleton" aria-hidden="true"><span/><span/><span/></div></Panel>
    </div>
  }
  if (view.state === 'unavailable') return <Panel className="mq-session-panel"><h1>Account unavailable</h1><Feedback tone="error">{view.notice}</Feedback><Button onClick={identity.refresh}>Check session again</Button></Panel>
  const body = <>{view.notice && <Feedback>{view.notice}</Feedback>}<Outlet context={{ identity, self: view.state === 'member' ? view.self : undefined }} /></>
  return view.state === 'member'
    ? <PrivateQueryBoundary snapshot={identity.scope.current()}><WorkspaceFrame self={view.self}>{body}</WorkspaceFrame></PrivateQueryBoundary>
    : <Panel className="mq-auth-panel">{body}</Panel>
}

export function AccessForm({ registration = false }: { registration?: boolean }) {
  const { identity, self } = useOutletContext<AccountContext>()
  if (self) return <Navigate to="/profile" replace />
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    const fields = new FormData(form)
    const email = String(fields.get('email'))
    const password = String(fields.get('password'))
    form.reset()
    if (registration) void identity.register(email, String(fields.get('displayName')), password)
    else void identity.login(email, password)
  }
  return <><h1>{registration ? 'Create a patient account' : 'Sign in'}</h1>
    <form className="account-form" onSubmit={submit} key={String(registration)}>
      <label>Email<input type="email" name="email" autoComplete="username" required maxLength={254} /></label>
      {registration && <label>Display name<input name="displayName" autoComplete="name" required maxLength={80} pattern=".*\S.*" /></label>}
      <label>Password<input name="password" type="password" autoComplete={registration ? 'new-password' : 'current-password'}
        minLength={registration ? 12 : 1} maxLength={128} required /></label>
      {registration && <small>Use 12 to 128 characters.</small>}
      <Button>{registration ? 'Register as a patient' : 'Sign in'}</Button>
    </form>
    <Link to={registration ? '/login' : '/register'}>{registration ? 'Sign in' : 'Create a patient account'}</Link></>
}

export function Profile() {
  const { identity, self } = useOutletContext<AccountContext>()
  const draft = usePrivateDraft('profile')
  if (!self) return <Navigate to="/login" replace />
  return <><h1>Your profile</h1><p>{self.email}</p><p>Account type: {self.kind}</p><WorkspaceLinks self={self} />{self.kind === 'PATIENT' && <p><Link to="/appointments">My appointments</Link></p>}
    <form className="account-form" onSubmit={event => {
      event.preventDefault()
      void identity.rename(String(new FormData(event.currentTarget).get('displayName')))
    }}>
      <label>Display name<input {...draft.field('displayName', self.displayName)} required maxLength={80} pattern=".*\S.*" /></label>
      <Button>Save display name</Button>
    </form><Button variant="secondary" onClick={identity.confirmActivity}>Confirm session activity</Button> <Button variant="secondary" onClick={() => void identity.logout()}>Sign out</Button></>
}
