import { Link, Route, Routes } from 'react-router-dom'
import { AccessForm, IdentityLayout, Profile } from '../features/identity/IdentityPages'
import { SystemStatus } from './SystemStatus'
import { Shell } from './Shell'
import { Icon, Panel } from '../shared/ui/Primitives'

import { PublicSchedule, PublicSlots, SchedulingWorkspace, BookAppointment, MyAppointments } from '../features/scheduling/SchedulePages'
import { VerificationForm } from '../features/identity/Verification'
import { DirectorySearch, Doctors } from '../features/access/Discovery'
import { HospitalWorkspace, Hospitals, Platform } from '../features/access/AccessPages'

function Home() {
  return <div className="mq-home-stack">
    <Panel className="mq-hero mq-public-enter" aria-labelledby="home-title">
      <div><h1 id="home-title">Find care near you</h1>
        <p className="mq-hero-lead">Search participating hospitals and book a consultation.</p>
        <DirectorySearch target="/hospitals" />
        <Link className="mq-doctor-link" to="/doctors">Find Doctors <Icon name="arrow"/></Link>
      </div>
      <div className="mq-hero-art" aria-hidden="true"><div className="mq-art-orbit"/><span className="mq-art-tile mq-art-main"><Icon name="hospital"/></span></div>
    </Panel>
    <div className="mq-home-cards">
      <Panel><Icon name="pulse"/><h2>Your appointments</h2><p>Review your booking, check in, or track your queue token.</p><Link to="/appointments">My appointments <Icon name="arrow"/></Link></Panel>
      <Panel><Icon name="account"/><h2>Patient account</h2><p>Sign in to manage your visits or register before your first booking.</p><Link to="/login">Sign in</Link> · <Link to="/register">Create a patient account</Link></Panel>
    </div>
  </div>
}

function About() {
  return <Panel className="mq-public-enter"><h1>About MedQueue</h1>
    <p>MedQueue connects patients with doctors at participating hospitals. You can explore departments, choose a consultation time, and follow your place in the queue. Hospital teams use the same platform to coordinate schedules and keep visit information up to date.</p>
    <Link to="/hospitals">Find Hospitals</Link></Panel>
}

function NotFound() {
  return <Panel className="mq-public-enter"><h1>Page not found</h1><p>This page is not available.</p><Link to="/">Return home</Link></Panel>
}

export function App() {
  return <Routes><Route element={<Shell />}>
    <Route index element={<Home />} />
    <Route path="about" element={<About />} />
    <Route path="doctors" element={<Doctors />} />
    <Route path="system-status" element={<SystemStatus />} />
    <Route path="hospitals" element={<Hospitals />} />
    <Route path="hospitals/:hospitalId/doctors" element={<PublicSchedule />} />
    <Route path="hospitals/:hospitalId/doctors/:doctorId" element={<PublicSlots />} />
    <Route element={<IdentityLayout />}>
      <Route path="platform" element={<Platform />} />
      <Route path="h/:hospitalId/workspace" element={<HospitalWorkspace />} />
      <Route path="h/:hospitalId/schedule" element={<SchedulingWorkspace />} />
      <Route path="login" element={<AccessForm />} />
      <Route path="register" element={<VerificationForm key="register" purpose="register" />} />
      <Route path="forgot-password" element={<VerificationForm key="recover" purpose="recover"/>}/>
      <Route path="profile" element={<Profile />} />
      <Route path="appointments" element={<MyAppointments />} />
      <Route path="hospitals/:hospitalId/doctors/:doctorId/book" element={<BookAppointment />} />
    </Route>
    <Route path="*" element={<NotFound />} />
  </Route></Routes>
}
