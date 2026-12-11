import type { ButtonHTMLAttributes, HTMLAttributes, ReactNode } from 'react'

type IconName = 'home' | 'hospital' | 'pulse' | 'account' | 'shield' | 'arrow' | 'check' | 'alert' | 'brand'
export function Icon({ name }: { name: IconName }) {
  const paths: Record<IconName, ReactNode> = {
    home: <><path d="m3 10 9-7 9 7"/><path d="M5 9v12h14V9M10 21v-7h4v7"/></>,
    hospital: <><rect x="4" y="3" width="16" height="18" rx="2"/><path d="M12 6v6m-3-3h6M9 21v-5h6v5"/></>,
    pulse: <path d="M2 12h5l3-7 4 14 3-7h5"/>,
    account: <><circle cx="12" cy="8" r="4"/><path d="M4 21v-2a8 8 0 0 1 16 0v2"/></>,
    shield: <><path d="m12 3 8 3v6c0 5-4 8-8 10-4-2-8-5-8-10V6z"/><path d="m9 12 2 2 4-4"/></>,
    arrow: <path d="M4 12h15m-6-6 6 6-6 6"/>,
    check: <path d="m5 12 4 4L19 6"/>,
    alert: <><circle cx="12" cy="12" r="9"/><path d="M12 7v6m0 4h.01"/></>,
    brand: <><path d="M3 12h5l3-6 3 12 3-6h4"/><path d="M12 2v2m0 16v2"/></>,
  }
  return <svg className="mq-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">{paths[name]}</svg>
}

type ButtonProps = ButtonHTMLAttributes<HTMLButtonElement> & { variant?: 'primary' | 'secondary' | 'danger' }
export function Button({ variant = 'primary', className = '', ...props }: ButtonProps) {
  // Retain native button semantics, including the default submit behavior inside forms.
  return <button {...props} className={`mq-button mq-button--${variant} ${className}`.trim()} />
}

export function Panel({ className = '', ...props }: HTMLAttributes<HTMLElement>) {
  return <section {...props} className={`mq-panel ${className}`.trim()} />
}

export function Feedback({ tone = 'info', children }: { tone?: 'info' | 'error' | 'loading' | 'success'; children: ReactNode }) {
  return <p className={`mq-feedback mq-feedback--${tone}`} role={tone === 'error' ? 'alert' : 'status'}>
    {tone === 'loading' ? <span className="mq-spinner" aria-hidden="true" /> : <Icon name={tone === 'success' ? 'check' : tone === 'error' ? 'alert' : 'pulse'} />}
    <span>{children}</span>
  </p>
}
