import { test, expect } from '@playwright/test';
import { admin, synthetic, request, login, register, createHospital, staffBody, origin } from './support.mjs';

test('patient checks in and observes live doctor consultation transitions', async ({browser,page,context}) => {
  test.setTimeout(240_000);
  await login(page,admin());
  const hospital=await createHospital(context,synthetic('Clinical').displayName);
  const manager=synthetic('manager'), doctor=synthetic('doctor'), patient=synthetic('patient');
  await request(context,'POST',`/platform/hospitals/${hospital.id}/admins`,201,staffBody(manager));
  const mc=await browser.newContext({baseURL:origin()}), dc=await browser.newContext({baseURL:origin()}), pc=await browser.newContext({baseURL:origin()});
  try {
    await login(await mc.newPage(),manager);
    const grant=await request(mc,'POST',`/hospitals/${hospital.id}/staff`,201,{...staffBody(doctor),role:'DOCTOR'});
    const dep=await request(mc,'POST',`/hospitals/${hospital.id}/departments`,201,{name:'Medicine'});
    await request(mc,'PUT',`/hospitals/${hospital.id}/doctors/${grant.userId}`,201,{departmentId:dep.id,specialty:'Medicine',defaultMinutes:5});
    const dp=await dc.newPage(); await login(dp,doctor);
    await register(pc,patient); const pp=await pc.newPage(); await login(pp,patient);
    // Real future minute boundary; no database writes or test-only server clock override.
    const start=Math.ceil((Date.now()+60_000)/60_000)*60_000, end=start+5*60_000;
    const localDay=t=>new Date(t+330*60_000).toISOString().slice(0,10);
    const day=localDay(start);
    expect(localDay(end),'Run away from hospital-local midnight').toBe(day);
    const session=await request(mc,'POST',`/hospitals/${hospital.id}/sessions`,201,{doctorId:grant.userId,startsAt:new Date(start).toISOString(),endsAt:new Date(end).toISOString(),slotMinutes:5});
    await pp.goto(`/hospitals/${hospital.id}/doctors/${grant.userId}/book?date=${day}`);
    await pp.getByRole('button',{name:'Select time',exact:true}).first().click();
    await pp.getByRole('button',{name:'Confirm appointment',exact:true}).click();
    await expect(pp.getByText(/Appointment confirmed\. Reference:/)).toBeVisible();
    await pp.goto('/appointments');
    await pp.getByRole('button',{name:'Track queue',exact:true}).click();
    await pp.getByRole('button',{name:'Check in',exact:true}).click();
    await expect(pp.getByText('Checked in. Queue token 1',{exact:true})).toBeVisible();
    // Mutation reconciliation remounts private content; reopen explicitly.
    await pp.getByRole('button',{name:'Track queue',exact:true}).click();
    await expect(pp.getByText('Token 1 · WAITING',{exact:true})).toBeVisible();
    const id=(await request(dc,'GET',`/sessions/${session.id}/queue`,200)).entries[0].appointmentId;
    await dp.goto(`/h/${hospital.id}/schedule`);
    await dp.getByLabel(/^Hospital-local date/).fill(day);
    await dp.getByRole('button',{name:'Manage consultation queue',exact:true}).click();
    await expect(dp.getByText('Token 1 · WAITING',{exact:true})).toBeVisible();
    // Wait for actual session start; server rejects early call-next.
    await expect.poll(()=>Date.now(),{timeout:130_000,intervals:[1000]}).toBeGreaterThanOrEqual(start+1000);
    await dp.getByRole('button',{name:'Call next',exact:true}).click();
    await dp.getByRole('button',{name:'Confirm queue action',exact:true}).click();
    await expect(dp.getByText('Queue updated.',{exact:true})).toBeVisible();
    // Keep patient page in the foreground; read only through normal polling.
    await expect(pp.getByText('Token 1 · CALLED',{exact:true})).toBeVisible({timeout:20_000});
    for (const [action,state] of [['Start consultation','CONSULTING'],['Complete consultation','COMPLETED']]) {
      await dp.getByLabel(/^Hospital-local date/).fill(day);
      await dp.getByRole('button',{name:'Manage consultation queue',exact:true}).click();
      await dp.getByRole('button',{name:action,exact:true}).click();
      await dp.getByRole('button',{name:'Confirm queue action',exact:true}).click();
      await expect(dp.getByText('Queue updated.',{exact:true})).toBeVisible();
      await expect(pp.getByText(`Token 1 · ${state}`,{exact:true})).toBeVisible({timeout:20_000});
    }
    expect((await request(pc,'GET',`/appointments/${id}`,200)).status).toBe('COMPLETED');
    // Exercise both authenticated queue layouts at narrow mobile widths.
    for (const width of [320, 375]) {
      for (const current of [pp, dp]) {
        await current.setViewportSize({width, height: 812});
        await expect.poll(()=>current.evaluate(()=>document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
      }
    }
  } finally { await pc.close(); await dc.close(); await mc.close(); }
});
