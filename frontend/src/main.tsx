import { createRoot } from 'react-dom/client'
import { BrowserRouter } from 'react-router-dom'
import { ErrorBoundary } from './app/ErrorBoundary'
import { App } from './app/App'
import { AppProviders } from './app/providers'
import './style.css'

createRoot(document.getElementById('root')!).render(<ErrorBoundary><AppProviders><BrowserRouter><App /></BrowserRouter></AppProviders></ErrorBoundary>)
