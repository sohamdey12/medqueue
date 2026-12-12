import { test, expect } from '@playwright/test';
import { admin, synthetic, request, login, register, createHospital, staffBody, origin } from './support.mjs';

test('published consultation capacity is booked and released through the patient UI', async ({browser,page,context}) => {
  test.setTimeout(180_000);
  await login(page,admin());
  const hospital=await createHospital(context,synthetic('Scheduling').displayName);
  const manager=synthetic('scheduler'), doctor=synthetic('doctor'), patient=synthetic('patient');
  await request(context,'POST',`/platform/hospitals/${hospital.id}/admins`,201,staffBody(manager));
  const staffContext=await browser.newContext({baseURL:origin()}), patientContext=await browser.newContext({baseURL:origin()});
  try {
    const staffPage=await staffContext.newPage();await login(staffPage,manager);
    const clinical=synthetic('clinical');
    await request(staffContext,'POST',`/hospitals/${hospital.id}/staff`,201,{...staffBody(clinical),role:'CLINICAL_STAFF'});
    const clinicalContext=await browser.newContext({baseURL:origin()});
    try {
      const clinician=await clinicalContext.newPage();
      await login(clinician,clinical);
      await clinician.goto(`/h/${hospital.id}/schedule`);
      await expect(clinician.getByRole('heading',{name:'Daily sessions'})).toBeVisible();
      await expect(clinician.getByRole('button',{name:'Publish session'})).toHaveCount(0);
    } finally {await clinicalContext.close();}
    const grant=await request(staffContext,'POST',`/hospitals/${hospital.id}/staff`,201,{...staffBody(doctor),role:'DOCTOR'});
    await staffPage.goto(`/h/${hospital.id}/schedule`);
    await expect(staffPage.getByRole('heading',{name:'Consultation scheduling'})).toBeVisible();
    await staffPage.getByLabel('Department name',{exact:true}).fill('General medicine');
    await staffPage.getByRole('button',{name:'Create department',exact:true}).click();
    await expect(staffPage.getByText(/Department created\. ID:/)).toBeVisible();
    const departments=await request(staffContext,'GET',`/hospitals/${hospital.id}/departments`,200);
    await request(staffContext,'PUT',`/hospitals/${hospital.id}/doctors/${grant.userId}`,201,{departmentId:departments.items[0].id,specialty:'General medicine',qualifications:'MBBS, MD',defaultMinutes:15});
    const parts=new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Kolkata',year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(new Date(Date.now()+3*86400000));
    const day=['year','month','day'].map(k=>parts.find(p=>p.type===k).value).join('-');
    const session=await request(staffContext,'POST',`/hospitals/${hospital.id}/sessions`,201,{doctorId:grant.userId,startsAt:`${day}T09:00:00+05:30`,endsAt:`${day}T10:00:00+05:30`,slotMinutes:15});
    const publicPath=`/hospitals/${hospital.id}/doctors/${grant.userId}/slots?from=${day}&to=${day}`;
    expect((await request(staffContext,'GET',publicPath,200)).total).toBe(4);
    await register(patientContext,patient);const patientPage=await patientContext.newPage();await login(patientPage,patient);
    await patientPage.goto(`/hospitals/${hospital.id}/doctors/${grant.userId}`);
    await expect(patientPage.getByText('MBBS, MD',{exact:true})).toBeVisible();
    await patientPage.getByLabel('Consultation date',{exact:true}).fill(day);
    await patientPage.getByRole('link',{name:'Continue to book an appointment'}).click();
    await expect(patientPage.getByRole('heading',{name:'Book a consultation'})).toBeVisible();
    await patientPage.getByRole('button',{name:'Select time',exact:true}).first().click();
    await patientPage.getByRole('button',{name:'Confirm appointment',exact:true}).click();
    await expect(patientPage.getByText(/Appointment confirmed\. Reference:/)).toBeVisible();
    expect((await request(staffContext,'GET',publicPath,200)).total).toBe(3);
    await expect(patientPage.getByRole('heading',{name:'My appointments',exact:true})).toBeVisible();
    await patientPage.getByRole('button',{name:'Cancel appointment',exact:true}).click();
    await patientPage.getByRole('button',{name:'Confirm cancellation',exact:true}).click();
    await expect(patientPage.getByText('Appointment cancelled.',{exact:true})).toBeVisible();
    expect((await request(staffContext,'GET',publicPath,200)).total).toBe(4);
    await patientPage.getByRole('combobox').and(patientPage.getByLabel(/^Appointment view/)).selectOption('history',{timeout:15000});
    await expect(patientPage.getByText('CANCELLED · Asia/Kolkata',{exact:true})).toBeVisible();
    const desk=synthetic('reception');
    await request(staffContext,'POST',`/hospitals/${hospital.id}/staff`,201,{...staffBody(desk),role:'RECEPTIONIST'});
    const deskContext=await browser.newContext({baseURL:origin()});
    try {
      const deskPage=await deskContext.newPage();
      await login(deskPage,desk);
      await deskPage.goto(`/h/${hospital.id}/schedule`);
      const me=await request(patientContext,'GET','/me',200);
      await deskPage.getByLabel('Patient account ID',{exact:true}).fill(me.id);
      await deskPage.getByLabel('Consultation session ID',{exact:true}).fill(session.id);
      await deskPage.getByLabel('Slot number',{exact:true}).fill('2');
      await deskPage.getByLabel('Confirm patient and appointment details.').check();
      await deskPage.getByRole('button',{name:'Book for patient'}).click();
      await expect(deskPage.getByText(/Appointment confirmed\. Reference:/)).toBeVisible();
      await patientPage.goto('/appointments');
      await patientPage.getByRole('button',{name:'Cancel appointment',exact:true}).click();
      await patientPage.getByRole('button',{name:'Confirm cancellation',exact:true}).click();
      await expect(patientPage.getByText('Appointment cancelled.',{exact:true})).toBeVisible();
    } finally {await deskContext.close();}
    await request(staffContext,'POST',`/sessions/${session.id}/retire`,204);
    expect((await request(staffContext,'GET',publicPath,200)).total).toBe(0);
  } finally { await patientContext.close();await staffContext.close(); }
});
