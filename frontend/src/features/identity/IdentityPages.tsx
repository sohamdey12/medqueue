import { useEffect, useLayoutEffect, useState, useSyncExternalStore } from 'react'
import { Link, Navigate, Outlet, useLocation, useOutletContext } from 'react-router-dom'
import { PrivateQueryBoundary, useServices } from '../../app/providers'
import type { Self } from '../../shared/api/contracts'
import type { BrowserIdentity } from './session'
import { usePrivateDraft } from './usePrivateDraft'

import { Button, Feedback, Panel } from '../../shared/ui/Primitives'
import { PatientContact } from './Verification'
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
    const onFocus = () => {
      // Returning from an email inbox must preserve the anonymous OTP form.
      if (identity.snapshot().state === 'anonymous' && ['/register','/forgot-password'].includes(window.location.pathname)) return
      if (document.visibilityState !== 'hidden') void identity.refreshOnFocus()
    }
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

export function AccessForm() {
  const {identity,self}=useOutletContext<AccountContext>()
  const {state}=useLocation()
  if (self) return <Navigate to="/profile" replace/>
  return <><h1>Sign in</h1>{state?.verified && <Feedback>Account verified. Sign in to continue.</Feedback>}<form className="account-form" onSubmit={e=>{
    e.preventDefault()
    const form=new FormData(e.currentTarget)
    e.currentTarget.reset()
    void identity.login(String(form.get('email')),String(form.get('password')))
  }}>
    <label>Email<input name="email" type="email" required autoComplete="username"/></label>
    <label>Password<input name="password" type="password" required maxLength={128} autoComplete="current-password"/></label>
    <Button>Sign in</Button></form><p><Link to="/forgot-password">Forgot password?</Link></p>
    <Link to="/register">Create a patient account</Link></>
}

export function Profile() {
  const { identity, self } = useOutletContext<AccountContext>()
  const draft = usePrivateDraft('profile')
  if (!self) return <Navigate to="/login" replace />
  return <><h1>Your profile</h1><p>{self.email}</p><p>Account type: {self.kind}</p><WorkspaceLinks self={self} />{self.kind==='PATIENT' && <PatientContact/>}{self.kind === 'PATIENT' && <p><Link to="/appointments">My appointments</Link></p>}
    <form className="account-form" onSubmit={event => {
      event.preventDefault()
      void identity.rename(String(new FormData(event.currentTarget).get('displayName')))
    }}>
      <label>Display name<input {...draft.field('displayName', self.displayName)} required maxLength={80} pattern=".*\S.*" /></label>
      <Button>Save display name</Button>
    </form><Button variant="secondary" onClick={identity.confirmActivity}>Confirm session activity</Button> <Button variant="secondary" onClick={() => void identity.logout()}>Sign out</Button></>
}
