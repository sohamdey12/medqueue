import { randomBytes } from 'node:crypto';
import { expect } from '@playwright/test';
export const origin = () => process.env.MQ_E2E_ORIGIN;
export const admin = () => ({ email: 'admin@medqueue.example', password: process.env.MQ_E2E_ADMIN_PASSWORD });
export function synthetic(prefix) {
  const suffix = randomBytes(8).toString('hex');
  return { email: `${prefix}-${suffix}@medqueue.example`, displayName: `${prefix}-${suffix}`, password: `Mq!${randomBytes(18).toString('hex')}` };
}
export async function request(context, method, path, status, body, options = {}) {
  const headers = { Accept: 'application/json, application/problem+json' };
  if (method !== 'GET') {
    headers.Origin = options.origin ?? origin();
    if (options.csrf !== false) {
      const tokenResponse = await context.request.get(`${origin()}/api/v1/auth/csrf`, { maxRedirects: 0 });
      expect(tokenResponse.status()).toBe(200);
      const { headerName, token } = await tokenResponse.json();
      headers[headerName] = options.token ?? token;
    }
  }
  const response = await context.request.fetch(`${origin()}/api/v1${path}`, {
    method, headers, ...(body === undefined ? {} : { data: body }), maxRedirects: 0, maxRetries: 0,
  });
  expect(response.status(), `${method} ${path.replace(/[0-9a-f-]{36}/g, ':id')}`).toBe(status);
  expect(response.headers()['cache-control']).toContain('no-store');
  return status === 204 ? undefined : response.json();
}
export async function register(context, user) {
  await request(context,'POST','/auth/verification',204,{purpose:'register',channel:'email',destination:user.email});
  await request(context,'POST','/auth/verification/check',204,{code:'382701'});
  return request(context, 'POST', '/auth/register', 201, {...user,phone:'+919876543210',address:'Synthetic address',gender:'Unspecified',birthDate:'1990-01-01'});
}
export async function login(page, user) {
  await page.goto('/login');
  await expect(page.getByRole('heading', { name: 'Sign in', exact: true })).toBeVisible();
  await page.getByLabel('Email', { exact: true }).fill(user.email);
  await page.getByLabel('Password', { exact: true }).fill(user.password);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Your profile' })).toBeVisible();
  await expect(page.getByText(user.email, { exact: true })).toBeVisible();
}
export async function focusRecheck(page) {
  const checked = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/me' && r.request().method() === 'GET');
  // Deterministic DOM focus signal; not an OS window-switching test.
  await page.evaluate(() => window.dispatchEvent(new Event('focus')));
  return checked;
}
export async function platform(page) {
  await page.goto('/platform');
  await expect(page.getByRole('heading', { name: 'Platform administration' })).toBeVisible();
}
export async function createHospital(context, name) {
  return request(context, 'POST', '/platform/hospitals', 201, { name, zoneId: 'Asia/Kolkata' });
}
export function staffBody(user) {
  return { email: user.email, displayName: user.displayName, initialPassword: user.password };
}
