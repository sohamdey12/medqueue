import { test, expect } from '@playwright/test';
import { admin, synthetic, login, platform, request, createHospital, staffBody, origin, focusRecheck } from './support.mjs';

const operationConfirmation = page => page.getByLabel('I confirm the selected operation and target.');
const grantConfirmation = page => page.getByLabel('I confirm this hospital and grant.');
const roster = h => `/hospitals/${h}/staff`;
const workspace = h => `/h/${h}/workspace`;
const grantForm = page => page.locator('form').filter({ has: page.getByRole('button', { name: 'Grant access', exact: true }) });
const operationForm = (page, button) => page.locator('form').filter({ has: page.getByRole('button', { name: button, exact: true }) });

async function operate(page, operation, h, name) {
  const labels = { create: 'Create hospital', rename: 'Rename hospital', retire: 'Deactivate hospital', activate: 'Activate hospital' };
  await page.getByRole('combobox', { name: 'Operation', exact: true }).selectOption(operation);
  const form = operationForm(page, labels[operation]);
  if (h) await form.getByLabel('Hospital ID').fill(h);
  if (name) await form.getByLabel('Hospital name').fill(name);
  if (operation === 'create') { await form.getByLabel('IANA time zone').fill('Asia/Kolkata'); await form.getByLabel('Hospital location').fill('Synthetic Road, Kolkata'); }
  await operationConfirmation(page).check();
  const result = page.waitForResponse(r => /\/api\/v1\/platform\/hospitals(?:\/[^/]+)?$/.test(new URL(r.url()).pathname) &&
    r.request().method() === (operation === 'create' ? 'POST' : 'PATCH'));
  await form.getByRole('button', { name: labels[operation], exact: true }).click();
  const response = await result;
  expect(response.status()).toBe(operation === 'create' ? 201 : 200);
  const value = await response.json();
  await expect(page.getByText(operation === 'create' ? 'Hospital created. Hospital ID: ' + value.id : 'Change saved.', { exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Platform administration' })).toBeVisible();
  return value;
}

test('platform facility lifecycle and public directory visibility through packaged UI', async ({ page, context, browser }) => {
  await login(page, admin());
  await platform(page);
  const original = synthetic('hospital').displayName;
  const renamed = synthetic('renamed').displayName;
  const h = await operate(page, 'create', undefined, original);
  const publicContext = await browser.newContext({ baseURL: origin() });
  try {
    const publicPage = await publicContext.newPage();
    await publicPage.goto('/hospitals');
    await expect(publicPage.getByText(original, { exact: true })).toBeVisible();
    await expect(publicPage.getByText('Synthetic Road, Kolkata',{exact:true}).first()).toBeVisible();
    await operate(page, 'rename', h.id, renamed);
    await publicPage.reload();
    await expect(publicPage.getByText(renamed, { exact: true })).toBeVisible();
    await expect(publicPage.getByText(original, { exact: true })).toHaveCount(0);
    await operate(page, 'retire', h.id);
    await publicPage.reload();
    await expect(publicPage.getByRole('navigation', { name: 'Results pages' })).toBeVisible();
    await expect(publicPage.getByText(renamed, { exact: true })).toHaveCount(0);
    await operate(page, 'activate', h.id);
    await publicPage.reload();
    await expect(publicPage.getByText(renamed, { exact: true })).toBeVisible();
    expect((await request(context, 'POST', '/platform/hospitals', 409, { name: renamed, zoneId: 'Asia/Kolkata' })).code).toBe('NAME_IN_USE');
  } finally { await publicContext.close(); }
});

test('platform drafts restore non-secret fields only and require fresh confirmation', async ({ page, context }) => {
  await login(page, admin());
  await platform(page);
  const h = await createHospital(context, synthetic('draft-facility').displayName);
  const user = synthetic('draft-staff');
  await page.getByLabel('Hospital name').fill('Unsubmitted facility');
  await page.getByLabel('IANA time zone').fill('Asia/Kolkata');
  await operationConfirmation(page).check();
  const form = grantForm(page);
  await form.getByLabel('Hospital ID').fill(h.id);
  await form.getByLabel('Account source').selectOption('new');
  await form.getByLabel('Staff display name').fill(user.displayName);
  await form.getByLabel('Staff email').fill(user.email);
  await form.getByLabel('Initial password').fill(user.password);
  await grantConfirmation(page).check();
  expect((await focusRecheck(page)).status()).toBe(200);
  await expect(page.getByLabel('Hospital name')).toHaveValue('Unsubmitted facility');
  await expect(form.getByLabel('Hospital ID')).toHaveValue(h.id);
  await expect(form.getByLabel('Account source')).toHaveValue('new');
  await expect(form.getByLabel('Staff email')).toHaveValue(user.email);
  await expect(form.getByLabel('Staff display name')).toHaveValue(user.displayName);
  await expect(form.getByLabel('Initial password')).toHaveValue('');
  await expect(grantConfirmation(page)).not.toBeChecked();
  await expect(operationConfirmation(page)).not.toBeChecked();
  expect(await page.evaluate(() => [...Object.values(localStorage), ...Object.values(sessionStorage)]
    .some(v => v.includes('Unsubmitted facility')))).toBe(false);
  // Client-side route exit must discard the in-memory vault, not just a reload.
  await page.getByRole('link', { name: 'My account' }).click();
  await expect(page.getByRole('heading', { name: 'Your profile' })).toBeVisible();
  await page.getByRole('link', { name: 'Platform administration' }).click();
  await expect(page.getByLabel('Hospital name')).toHaveValue('');
  await expect(grantForm(page).getByLabel('Account source')).toHaveValue('existing');
});

test('multi-role tenant authorization, roster filtering, duplicate and cancelled/confirmed revocation', async ({ page, context, browser }) => {
  test.setTimeout(180_000);
  await login(page, admin());
  const a = await createHospital(context, synthetic('tenant-a').displayName);
  const b = await createHospital(context, synthetic('tenant-b').displayName);
  const localA = synthetic('admin-a'), localB = synthetic('admin-b'), staff = synthetic('mixed-staff');
  await request(context, 'POST', `/platform/hospitals/${a.id}/admins`, 201, staffBody(localA));
  await request(context, 'POST', `/platform/hospitals/${b.id}/admins`, 201, staffBody(localB));
  const ca = await browser.newContext({ baseURL: origin() });
  const cb = await browser.newContext({ baseURL: origin() });
  const cs = await browser.newContext({ baseURL: origin() });
  try {
    const pa = await ca.newPage(), pb = await cb.newPage(), ps = await cs.newPage();
    await login(pa, localA); await login(pb, localB);
    await pa.goto(workspace(a.id));
    await expect(pa.getByRole('heading', { name: 'Staff roster' })).toBeVisible();
    const form = grantForm(pa);
    await form.getByLabel('Staff role').selectOption('DOCTOR');
    await form.getByLabel('Account source').selectOption('new');
    await form.getByLabel('Staff display name').fill(staff.displayName);
    await form.getByLabel('Staff email').fill(staff.email);
    await form.getByLabel('Initial password').fill(staff.password);
    await grantConfirmation(pa).check();
    const receipt = pa.waitForResponse(r => new URL(r.url()).pathname === '/api/v1' + roster(a.id) && r.request().method() === 'POST');
    await form.getByRole('button', { name: 'Grant access' }).click();
    const response = await receipt;
    expect(response.status()).toBe(201);
    const { userId } = await response.json();
    await expect(pa.getByText('Grant saved. Staff ID: ' + userId, { exact: true })).toBeVisible();
    await expect(pa.getByRole('button', { name: `Revoke Doctor for ${staff.displayName} (${userId})` })).toBeVisible();
    await request(cb, 'POST', roster(b.id), 201, { staffUserId: userId, role: 'RECEPTIONIST' });
    expect((await request(ca, 'POST', roster(a.id), 409, { staffUserId: userId, role: 'DOCTOR' })).code).toBe('GRANT_EXISTS');
    expect((await request(ca, 'GET', roster(b.id), 404)).code).toBe('NOT_FOUND');
    expect((await request(ca, 'POST', roster(b.id), 404, { staffUserId: userId, role: 'CLINICAL_STAFF' })).code).toBe('NOT_FOUND');
    expect((await request(cb, 'GET', roster(a.id), 404)).code).toBe('NOT_FOUND');
    expect((await request(context, 'GET', roster(a.id), 403)).code).toBe('FORBIDDEN');
    await pa.goto(workspace(b.id));
    await expect(pa.getByRole('heading', { name: 'Access unavailable' })).toBeVisible();
    await expect(pa.getByRole('heading', { name: 'Staff roster' })).toHaveCount(0);
    await pa.goto(workspace(a.id));
    await pa.getByLabel('Filter by role').selectOption('DOCTOR');
    const revoke = pa.getByRole('button', { name: `Revoke Doctor for ${staff.displayName} (${userId})` });
    await expect(revoke).toBeVisible();
    await expect(pa.getByRole('listitem').filter({ hasText: localA.displayName })).toHaveCount(0);
    await login(ps, staff);
    await ps.goto(workspace(a.id));
    await expect(ps.getByRole('heading', { name: 'Doctor', exact: true })).toBeVisible();
    await expect(ps.getByRole('heading', { name: 'Receptionist', exact: true })).toHaveCount(0);
    await ps.goto(workspace(b.id));
    await expect(ps.getByRole('heading', { name: 'Receptionist', exact: true })).toBeVisible();
    await expect(ps.getByRole('heading', { name: 'Doctor', exact: true })).toHaveCount(0);
    await expect(ps.getByRole('heading', { name: 'Staff roster' })).toHaveCount(0);
    await ps.goto(`/h/${b.id}/schedule`);
    await expect(ps.getByRole('heading',{name:'Receptionist booking'})).toBeVisible();
    await expect(ps.getByRole('button',{name:'Check in patient'})).toBeVisible();
    expect((await request(cs, 'GET', roster(b.id), 403)).code).toBe('FORBIDDEN');
    await revoke.click();
    await pa.getByRole('button', { name: 'Cancel', exact: true }).click();
    expect((await request(ca, 'GET', roster(a.id), 200)).items.some(x => x.userId === userId && x.active)).toBe(true);
    await revoke.click();
    await pa.getByRole('button', { name: 'Confirm change' }).click();
    await expect(pa.getByText('Change saved.', { exact: true })).toBeVisible();
    expect((await request(cs, 'GET', '/me', 401)).code).toBe('AUTH_REQUIRED');
    // Explicit navigation forces a real authoritative read after server revocation.
    await ps.goto(workspace(a.id));
    await expect(ps.getByRole('heading', { name: 'Sign in' })).toBeVisible();
    await login(ps, staff);
    await ps.goto(workspace(a.id));
    await expect(ps.getByRole('heading', { name: 'Access unavailable' })).toBeVisible();
    await ps.goto(workspace(b.id));
    await expect(ps.getByRole('heading', { name: 'Receptionist', exact: true })).toBeVisible();
  } finally { await Promise.all([ca.close(), cb.close(), cs.close()]); }
});

test('last administrator protection, role revocation discards private drafts, account deactivation rejects old sessions', async ({ page, context, browser }) => {
  test.setTimeout(180_000);
  await login(page, admin());
  const h = await createHospital(context, synthetic('protected').displayName);
  const local = synthetic('old-admin'), replacement = synthetic('replacement');
  const { userId } = await request(context, 'POST', `/platform/hospitals/${h.id}/admins`, 201, staffBody(local));
  expect((await request(context, 'DELETE', `/platform/hospitals/${h.id}/admins/${userId}`, 409)).code).toBe('LAST_ADMIN');
  const self = await request(context, 'GET', '/me', 200);
  expect((await request(context, 'PATCH', `/platform/accounts/${self.id}`, 409, { active: false })).code).toBe('LAST_ADMIN');
  expect((await request(context, 'PATCH', `/platform/accounts/${userId}`, 409, { active: false })).code).toBe('LAST_ADMIN');
  const localContext = await browser.newContext({ baseURL: origin() });
  try {
    const localPage = await localContext.newPage();
    await login(localPage, local);
    await localPage.goto(workspace(h.id));
    await localPage.bringToFront();
    const form = grantForm(localPage);
    await form.getByLabel('Account source').selectOption('new');
    await form.getByLabel('Staff display name').fill('Private revoked draft');
    await request(context, 'POST', `/platform/hospitals/${h.id}/admins`, 201, staffBody(replacement));
    await request(context, 'DELETE', `/platform/hospitals/${h.id}/admins/${userId}`, 204);
    expect((await focusRecheck(localPage)).status()).toBe(401);
    await expect(localPage.getByRole('heading', { name: 'Sign in' })).toBeVisible();
    await expect(localPage.getByRole('heading', { name: 'Staff roster' })).toHaveCount(0);
    await login(localPage, local);
    await localPage.goto(workspace(h.id));
    await expect(localPage.getByRole('heading', { name: 'Access unavailable' })).toBeVisible();
    await request(context, 'POST', `/platform/hospitals/${h.id}/admins`, 201, { staffUserId: userId });
    await login(localPage, local); // Old session invalidated by grant-set change; fresh login required.
    await localPage.goto(workspace(h.id));
    await expect(grantForm(localPage).getByLabel('Account source')).toHaveValue('existing');
    await request(context, 'PATCH', `/platform/accounts/${userId}`, 200, { active: false });
    expect((await focusRecheck(localPage)).status()).toBe(401);
    await expect(localPage.getByRole('heading', { name: 'Sign in' })).toBeVisible();
    expect((await request(localContext, 'POST', '/auth/login', 401, { email: local.email, password: local.password })).code).toBe('BAD_CREDENTIALS');
  } finally { await localContext.close(); }
});
