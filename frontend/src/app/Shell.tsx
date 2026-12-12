import { Link, NavLink, Outlet, useLocation } from 'react-router-dom'
import type { ReactNode } from 'react'
import type { Self } from '../shared/api/contracts'
import { Icon, Panel } from '../shared/ui/Primitives'

const navigation = [
  { to: '/', title: 'Home', icon: 'home' },
  { to: '/doctors', title: 'Doctors', icon: 'pulse' },
  { to: '/about', title: 'About', icon: 'brand' },
  { to: '/hospitals', title: 'Hospitals', icon: 'hospital' },
  { to: '/profile', title: 'My account', icon: 'account' },
] as const

export function Shell() {
  const { pathname } = useLocation()
  const auth = pathname === '/login' || pathname === '/register'
  const workspace = pathname === '/profile' || pathname === '/platform' || pathname === '/appointments' || /^\/hospitals\/[^/]+\/doctors\/[^/]+\/book\/?$/.test(pathname) || /^\/h\/[^/]+\/(?:workspace|schedule)\/?$/.test(pathname)
  return <div className="mq-app">
    <a className="skip" href="#content">Skip to content</a>
    <header className="shell-header">
      <div className="mq-header-inner">
        <Link className="brand" to="/" aria-label="MedQueue"><span className="mq-brand-mark"><Icon name="brand" /></span><span>MedQueue<small>Connected care</small></span></Link>
        <nav className="mq-main-nav" aria-label="Main navigation">
          {navigation.map(({ to, title, icon }) => <NavLink key={to} to={to} end={to === '/'}><Icon name={icon}/><span>{title}</span></NavLink>)}
        </nav>
      </div>
      <div className="mq-route-track" aria-hidden="true"><span key={pathname}/></div>
    </header>
    <main id="content" tabIndex={-1} className={`mq-main ${auth ? 'mq-main--auth' : workspace ? 'mq-main--workspace' : 'mq-main--public'}`}>
      <Outlet />
    </main>
    <footer className="mq-footer"><span><Icon name="brand"/> MedQueue</span><span>Healthcare access &amp; operations</span></footer>
  </div>
}

// Render only within the verified private query boundary. No private state is cached here.
export function WorkspaceFrame({ self, children }: { self: Self; children: ReactNode }) {
  const { pathname } = useLocation()
  const title = self.kind === 'SUPER_ADMIN' ? 'Platform administrator' : self.kind === 'STAFF' ? 'Hospital staff' : 'Patient account'
  return <div className="mq-workspace">
    <aside className="mq-workspace-rail">
      <span className="mq-workspace-mark"><Icon name={self.kind === 'PATIENT' ? 'account' : 'shield'}/></span>
      <p className="eyebrow">Verified workspace</p><strong>{title}</strong>
      <nav aria-label="Account workspace navigation">
        <NavLink to="/profile" end><Icon name="account"/>Account overview</NavLink>
        {self.kind === 'PATIENT' && <NavLink to="/appointments"><Icon name="pulse"/>Appointments</NavLink>}
        {self.kind === 'SUPER_ADMIN' && pathname !== '/profile' && <NavLink to="/platform"><Icon name="hospital"/>Facility administration</NavLink>}
      </nav>
    </aside>
    <Panel className="mq-workspace-content">{children}</Panel>
  </div>
}
