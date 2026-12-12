import { Link, Route, Routes } from 'react-router-dom'
import { AccessForm, IdentityLayout, Profile } from '../features/identity/IdentityPages'
import { SystemStatus } from './SystemStatus'
import { Shell } from './Shell'
import { Icon, Panel } from '../shared/ui/Primitives'

import { PublicSchedule, PublicSlots, SchedulingWorkspace, BookAppointment, MyAppointments } from '../features/scheduling/SchedulePages'
import { HospitalWorkspace, Hospitals, Platform } from '../features/access/AccessPages'

function Home() {
  return <div className="mq-home-stack"><Panel className="mq-public-enter mq-hero" aria-labelledby="home-title"><div className="mq-hero-copy"><p className="eyebrow">Healthcare access, simplified</p><h1 id="home-title">MedQueue</h1><p className="mq-hero-lead">A clearer path to connected care.</p>
    <p>Explore active hospitals and manage your account in one secure workspace.</p>
    <div className="mq-hero-actions"><Link className="mq-action-link" to="/hospitals">Explore hospitals <Icon name="arrow"/></Link><Link className="mq-action-link mq-action-link--outline" to="/login">Sign in</Link></div>
    <p className="mq-hero-account">New here? <Link to="/register">create a patient account</Link>.</p></div>
    <div className="mq-hero-art" aria-hidden="true"><div className="mq-art-orbit"/><div className="mq-art-tile mq-art-main"><Icon name="hospital"/></div><div className="mq-art-tile mq-art-top"><Icon name="pulse"/></div><div className="mq-art-tile mq-art-bottom"><Icon name="shield"/></div></div>
  </Panel><div className="mq-home-cards"><Panel className="mq-stagger"><Icon name="hospital"/><h2>Find a facility</h2><p>Browse participating hospitals.</p><Link to="/hospitals">Hospital directory <Icon name="arrow"/></Link></Panel><Panel className="mq-stagger"><Icon name="account"/><h2>Your account</h2><p>Manage your profile and authorized access.</p><Link to="/profile">Account overview <Icon name="arrow"/></Link></Panel><Panel className="mq-stagger"><Icon name="pulse"/><h2>Service availability</h2><p>Check application and database readiness.</p><Link to="/system-status">View system status</Link></Panel></div></div>
}

function NotFound() {
  return <Panel className="mq-public-enter"><h1>Page not found</h1><p>This page is not available.</p><Link to="/">Return home</Link></Panel>
}

export function App() {
  return <Routes><Route element={<Shell />}>
    <Route index element={<Home />} />
    <Route path="system-status" element={<SystemStatus />} />
    <Route path="hospitals" element={<Hospitals />} />
    <Route path="hospitals/:hospitalId/doctors" element={<PublicSchedule />} />
    <Route path="hospitals/:hospitalId/doctors/:doctorId" element={<PublicSlots />} />
    <Route element={<IdentityLayout />}>
      <Route path="platform" element={<Platform />} />
      <Route path="h/:hospitalId/workspace" element={<HospitalWorkspace />} />
      <Route path="h/:hospitalId/schedule" element={<SchedulingWorkspace />} />
      <Route path="login" element={<AccessForm />} />
      <Route path="register" element={<AccessForm registration />} />
      <Route path="profile" element={<Profile />} />
      <Route path="appointments" element={<MyAppointments />} />
      <Route path="hospitals/:hospitalId/doctors/:doctorId/book" element={<BookAppointment />} />
    </Route>
    <Route path="*" element={<NotFound />} />
  </Route></Routes>
}
