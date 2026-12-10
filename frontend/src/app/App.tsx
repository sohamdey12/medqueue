import { Link, NavLink, Outlet, Route, Routes } from 'react-router-dom'
import { SystemStatus } from './SystemStatus'
function Shell() {
  return <><a className="skip" href="#content">Skip to content</a><header className="shell-header"><Link className="brand" to="/">MedQueue</Link><nav aria-label="Main navigation"><NavLink to="/" end>Home</NavLink><NavLink to="/system-status">System status</NavLink></nav></header><main id="content" tabIndex={-1}><Outlet /></main></>
}
function Home() { return <section aria-labelledby="home-title"><p className="eyebrow">Hospital access portal</p><h1 id="home-title">MedQueue</h1><p>The browser foundation is being connected to the verified hospital identity service. Account and administration screens are not available in this increment.</p><Link to="/system-status">View system status</Link></section> }
function NotFound() { return <section><h1>Page not found</h1><p>This page is not available.</p><Link to="/">Return home</Link></section> }
export function App() { return <Routes><Route element={<Shell />}><Route index element={<Home />} /><Route path="system-status" element={<SystemStatus />} /><Route path="*" element={<NotFound />} /></Route></Routes> }
