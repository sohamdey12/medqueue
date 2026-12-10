import { Component, type ReactNode } from 'react'
// Do not render exception messages or component state in the fallback.
export class ErrorBoundary extends Component<{children: ReactNode}, {failed: boolean}> {
  state = {failed:false}
  static getDerivedStateFromError() { return {failed:true} }
  render() {
    if (this.state.failed) return <main><h1>MedQueue is unavailable</h1><p role="alert">The page could not be displayed. Reload to try again.</p><button onClick={()=>window.location.reload()}>Reload page</button></main>
    return this.props.children
  }
}
