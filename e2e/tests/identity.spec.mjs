import { test, expect } from '@playwright/test';
import { synthetic, register, login, request, focusRecheck } from './support.mjs';

test('patient registration, independent login, profile mutation and cross-tab logout', async ({ page, context }) => {
  const user = synthetic('patient');
  await page.goto('/register');
  await page.getByLabel('Email').fill(user.email);
  await page.getByLabel('Display name').fill(user.displayName);
  await page.getByLabel('Password').fill(user.password);
  const phone='+919'+String(Math.floor(Math.random()*1e9)).padStart(9,'0');
  await page.getByLabel('Phone number with country code').fill(phone);
  await page.getByLabel('Date of birth').fill('1990-01-01');
  await page.getByLabel('Home address').fill('Synthetic address');
  await page.getByLabel('Gender').selectOption('Prefer not to say');
  await page.getByRole('button', { name: 'Register as a patient' }).click();
  await page.getByLabel('Send verification code by').selectOption('sms');
  await page.getByRole('button',{name:'Send code'}).click();
  await page.getByLabel('Verification code',{exact:true}).fill('000000');
  await page.getByRole('button',{name:'Verify code'}).click();
  await expect(page.getByRole('alert')).toContainText('Incorrect or expired');
  await page.getByLabel('Verification code',{exact:true}).fill('382701');
  await page.getByRole('button',{name:'Verify code'}).click();
  await expect(page.getByText('Account verified. Sign in to continue.')).toBeVisible();
  await page.goto('/forgot-password');
  await page.getByLabel('Phone number with country code').fill(phone);
  await page.getByRole('button',{name:'Send code'}).click();
  await page.getByLabel('Verification code',{exact:true}).fill('382701');
  await page.getByRole('button',{name:'Verify code'}).click();
  user.password = synthetic('reset').password;
  await page.getByLabel('New password').fill(user.password);
  await page.getByRole('button',{name:'Change password'}).click();
  await expect(page.getByRole('heading',{name:'Password changed'})).toBeVisible();
  expect((await request(context, 'GET', '/me', 401)).code).toBe('AUTH_REQUIRED');
  await login(page, user);
  await expect(page.getByText('Account type: PATIENT')).toBeVisible();
  await expect(page.getByRole('link', { name: 'Platform administration' })).toHaveCount(0);
  await page.getByLabel('Display name').fill('Updated synthetic patient');
  await page.getByRole('button', { name: 'Save display name' }).click();
  await expect(page.getByText('Display name saved.')).toBeVisible();
  expect((await request(context, 'GET', '/me', 200)).displayName).toBe('Updated synthetic patient');
  const activity = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/me' && r.request().headers()['x-medqueue-activity'] === 'user');
  await page.getByRole('button', { name: 'Confirm session activity' }).click();
  expect((await activity).status()).toBe(200);
  await expect(page.getByRole('heading', { name: 'Your profile' })).toBeVisible();
  await page.goto('/platform');
  await expect(page.getByRole('heading', { name: 'Access unavailable' })).toBeVisible();
  expect((await request(context, 'POST', '/platform/hospitals', 403, { name: 'Forbidden facility', zoneId: 'UTC' })).code).toBe('FORBIDDEN');
  await page.goto('/profile');
  await expect(page.getByRole('heading', { name: 'Your profile' })).toBeVisible();
  const peer = await context.newPage();
  await peer.goto('/profile');
  await expect(peer.getByRole('heading', { name: 'Your profile' })).toBeVisible();
  await peer.getByLabel('Display name').fill('Discard this peer draft');
  await peer.getByRole('button', { name: 'Sign out' }).click();
  await expect(peer.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  // No reload or explicit focus: the real BroadcastChannel invalidation must update the peer.
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  expect((await request(context, 'GET', '/me', 401)).code).toBe('AUTH_REQUIRED');
});

test('cookie rotation, HttpOnly, origin policy, CSRF rejection and server session invalidation', async ({ page, context, browser }) => {
  const user = synthetic('cookie');
  await register(context, user);
  const anonymousCsrf = await request(context, 'GET', '/auth/csrf', 200);
  const before = (await context.cookies()).find(c => c.name === 'MEDQUEUE_LOCAL_SESSION');
  expect(Boolean(before)).toBe(true);
  await login(page, user);
  const after = (await context.cookies()).find(c => c.name === 'MEDQUEUE_LOCAL_SESSION');
  expect(Boolean(after)).toBe(true);
  expect(after.value !== before.value).toBe(true);
  expect(after.httpOnly).toBe(true);
  expect(after.sameSite).toBe('Lax');
  expect(after.path).toBe('/');
  expect(after.secure).toBe(false); // Explicit isolated HTTP profile only.
  expect(await page.evaluate(() => document.cookie.includes('MEDQUEUE_LOCAL_SESSION'))).toBe(false);
  expect((await request(context, 'PATCH', '/me', 403, { displayName: 'Blocked' }, { csrf: false })).code).toBe('CSRF_INVALID');
  expect((await request(context, 'PATCH', '/me', 403, { displayName: 'Blocked' }, { token: 'invalid' })).code).toBe('CSRF_INVALID');
  expect((await request(context, 'PATCH', '/me', 403, { displayName: 'Blocked' }, { token: anonymousCsrf.token })).code).toBe('CSRF_INVALID');
  expect((await request(context, 'PATCH', '/me', 403, { displayName: 'Blocked' }, { origin: 'https://untrusted.example' })).code).toBe('FORBIDDEN');
  expect((await request(context, 'GET', '/me', 200)).displayName).toBe(user.displayName);
  const independent = await browser.newContext();
  try {
    await independent.addCookies([before]);
    expect((await request(independent, 'GET', '/me', 401)).code).toBe('AUTH_REQUIRED');
    await independent.addCookies([after]); // Replay only a synthetic session in this isolated test.
    await page.getByRole('button', { name: 'Sign out' }).click();
    await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
    expect((await request(independent, 'GET', '/me', 401)).code).toBe('AUTH_REQUIRED');
  } finally { await independent.close(); }
});

test('focus refresh preserves profile draft; verification failure discards it and hides private data', async ({ page, context }) => {
  const user = synthetic('draft');
  await register(context, user);
  await login(page, user);
  await page.getByLabel('Display name').fill('Temporary profile draft');
  let release;
  const paused = new Promise(done => { release = done; });
  await page.route('**/api/v1/me', async route => { await paused; await route.continue(); });
  const checked = focusRecheck(page);
  try {
    await expect(page.locator('section[aria-busy=true]')).toBeVisible();
    await expect(page.getByText(user.email, { exact: true })).toHaveCount(0);
    await expect(page.getByLabel('Display name')).toHaveCount(0);
  } finally { release(); }
  const response = await checked;
  expect(response.status()).toBe(200);
  expect(response.request().headers()['x-medqueue-activity']).toBeUndefined();
  await page.unroute('**/api/v1/me');
  await expect(page.getByLabel('Display name')).toHaveValue('Temporary profile draft');
  await page.route('**/api/v1/me', route => route.abort('failed'));
  await page.evaluate(() => window.dispatchEvent(new Event('focus')));
  await expect(page.getByRole('heading', { name: 'Account unavailable' })).toBeVisible();
  await expect(page.getByText(user.email, { exact: true })).toHaveCount(0);
  await page.unroute('**/api/v1/me');
  await page.getByRole('button', { name: 'Check session again' }).click();
  await expect(page.getByLabel('Display name')).toHaveValue(user.displayName);
});

test('uncertain profile mutation is never automatically replayed', async ({ page, context }) => {
  const user = synthetic('uncertain');
  await register(context, user);
  await login(page, user);
  let writes = 0;
  await page.route('**/api/v1/me', async route => {
    if (route.request().method() !== 'PATCH') return route.continue();
    writes++;
    const response = await route.fetch({ maxRetries: 0, maxRedirects: 0 });
    expect(response.status()).toBe(200);
    await route.abort('failed'); // Server committed; browser did not receive a usable reply.
  });
  await page.getByLabel('Display name').fill('Committed once');
  await page.getByRole('button', { name: 'Save display name' }).click();
  await expect(page.getByText('The request may have completed. Check the current account before trying again.')).toBeVisible();
  await expect(page.getByLabel('Display name')).toHaveValue('Committed once');
  expect((await focusRecheck(page)).status()).toBe(200);
  await expect(page.getByLabel('Display name')).toHaveValue('Committed once');
  expect(writes).toBe(1);
});

test('keyboard navigation, form labels, narrow viewport and packaged security headers', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 812 });
  const response = await page.goto('/login');
  expect(response.status()).toBe(200);
  expect(response.headers()['content-security-policy']).toContain("frame-ancestors 'none'");
  expect(response.headers()['x-frame-options']).toBe('DENY');
  expect(response.headers()['x-content-type-options']).toBe('nosniff');
  expect(response.headers()['referrer-policy']).toBe('no-referrer');
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Skip to content' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('main')).toBeFocused();
  await expect(page.getByLabel('Email')).toBeVisible();
  await expect(page.getByLabel('Password')).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  expect((await page.request.get('/actuator/health')).status()).toBe(404);
});

test('same-browser identity replacement discards previous profile draft and isolates private state', async ({ page, context }) => {
  const first = synthetic('first');
  const second = synthetic('second');
  await register(context, first);
  await register(context, second);
  await login(page, first);
  await page.getByLabel('Display name').fill('First identity private draft');
  const peer = await context.newPage();
  await peer.goto('/profile');
  await expect(peer.getByText(first.email, { exact: true })).toBeVisible();
  await peer.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  await login(peer, second);
  await expect(page.getByText(second.email, { exact: true })).toBeVisible();
  await expect(page.getByLabel('Display name')).toHaveValue(second.displayName);
  await expect(page.getByText(first.email, { exact: true })).toHaveCount(0);
  expect(await page.evaluate(() => [...Object.values(localStorage), ...Object.values(sessionStorage)]
    .some(v => v.includes('First identity private draft')))).toBe(false);
});

test('public directory and readiness recover after a browser transport failure', async ({ page }) => {
  await page.route('**/api/v1/hospitals?*', route => route.abort('failed'));
  await page.goto('/hospitals');
  await expect(page.getByText('Hospital directory unavailable.')).toBeVisible();
  await page.unroute('**/api/v1/hospitals?*');
  await page.getByRole('button', { name: 'Retry directory' }).click();
  await expect(page.getByRole('navigation', { name: 'Results pages' })).toBeVisible();
  await page.route('**/status', route => route.abort('failed'));
  await page.goto('/system-status');
  await expect(page.getByText('The service is unavailable. Check again after the stack starts.')).toBeVisible();
  await page.unroute('**/status');
  await page.getByRole('button', { name: 'Check connection' }).click();
  await expect(page.getByText('The application and database are ready.')).toBeVisible();
});

test('invalid credentials, forbidden registration role injection and anonymous protected navigation', async ({ page, context }) => {
  const user = synthetic('negative');
  await page.goto('/profile');
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  expect((await request(context, 'POST', '/auth/register', 400, { ...user, kind: 'SUPER_ADMIN' })).code).toBe('VALIDATION_FAILED');
  await register(context, user);
  await page.getByLabel('Email').fill(user.email);
  await page.getByLabel('Password').fill('incorrect synthetic password');
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByText('Invalid credentials.', { exact: true })).toBeVisible();
  expect((await request(context, 'GET', '/me', 401)).code).toBe('AUTH_REQUIRED');
  await login(page, user);
  // Actual same-origin browser fetch, deliberately bypassing the UI client, with no CSRF header.
  const missing = await page.evaluate(async () => {
    const result = await fetch('/api/v1/me', { method: 'PATCH', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ displayName: 'Must not commit' }) });
    return { status: result.status, code: (await result.json()).code };
  });
  expect(missing).toEqual({ status: 403, code: 'CSRF_INVALID' });
  expect((await request(context, 'GET', '/me', 200)).displayName).toBe(user.displayName);
});
