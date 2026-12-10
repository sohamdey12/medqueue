import { Link, NavLink, Outlet, Route, Routes } from 'react-router-dom'
import { AccessForm, IdentityLayout, Profile } from '../features/identity/IdentityPages'
import { SystemStatus } from './SystemStatus'

import { HospitalWorkspace, Hospitals, Platform } from '../features/access/AccessPages'

function Shell() {
  return <>
    <a className="skip" href="#content">Skip to content</a>
    <header className="shell-header"><Link className="brand" to="/">MedQueue</Link>
      <nav aria-label="Main navigation">
        <NavLink to="/" end>Home</NavLink>
        <NavLink to="/system-status">System status</NavLink>
        <NavLink to="/hospitals">Hospitals</NavLink>
        <NavLink to="/profile">My account</NavLink>
      </nav>
    </header>
    <main id="content" tabIndex={-1}><Outlet /></main>
  </>
}

function Home() {
  return <section aria-labelledby="home-title"><h1 id="home-title">MedQueue</h1>
    <p><Link to="/login">Sign in</Link> to view your profile or <Link to="/register">create a patient account</Link>.</p>
    <Link to="/system-status">View system status</Link>
  </section>
}

function NotFound() {
  return <section><h1>Page not found</h1><p>This page is not available.</p><Link to="/">Return home</Link></section>
}

export function App() {
  return <Routes><Route element={<Shell />}>
    <Route index element={<Home />} />
    <Route path="system-status" element={<SystemStatus />} />
    <Route path="hospitals" element={<Hospitals />} />
    <Route element={<IdentityLayout />}>
      <Route path="platform" element={<Platform />} />
      <Route path="h/:hospitalId/workspace" element={<HospitalWorkspace />} />
      <Route path="login" element={<AccessForm />} />
      <Route path="register" element={<AccessForm registration />} />
      <Route path="profile" element={<Profile />} />
    </Route>
    <Route path="*" element={<NotFound />} />
  </Route></Routes>
}
