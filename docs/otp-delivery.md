# Configure and test MedQueue OTP delivery

## Set up the providers

1. Create a Twilio trial account and enable multifactor authentication. In the Console, verify a phone you control as a trial recipient. Confirm the destination country and Verify usage are covered by your trial before sending. Twilio currently describes a 30-day trial with product-specific allowances. [Twilio trial guide](https://www.twilio.com/docs/usage/tutorials/how-to-use-your-free-trial-account)
2. Under **Verify → Services**, create a service named **MedQueue Test**. Enable SMS, use six-digit codes and allow your test destination under **Verify Geo Permissions**. Record the service SID beginning with `VA`. Use a separate service for production. [Verify geographic permissions](https://www.twilio.com/docs/verify/preventing-toll-fraud/verify-geo-permissions)
3. Start a SendGrid **Email API** trial. SendGrid currently lists 60 days and up to 100 emails per day. In **Settings → Sender Authentication → Authenticate Your Domain**, enter a domain you control, publish the DNS records SendGrid supplies, then select **Verify**. Choose a From address on that authenticated domain. Domain setup requires access to its DNS. [SendGrid trial](https://www.twilio.com/docs/sendgrid/ui/account-and-settings/upgrading-your-plan) · [Verify email setup](https://www.twilio.com/docs/verify/email)
4. Under **Email API → Dynamic Templates**, create a template, add a version and activate it. Use a subject such as **Your MedQueue verification code** and include `{{twilio_code}}` in the body. Keep the code out of the subject, URLs and analytics. Copy the template ID beginning with `d-`. [Template instructions](https://www.twilio.com/docs/verify/email)
5. Under **Settings → API Keys**, create a restricted SendGrid key. Grant **Mail Send → Mail Send** full access and **Template Engine** read access. Leave Scheduled Send and other permissions disabled. In Twilio **Verify → Settings → Email Integration**, create an integration with this key, the template ID, your From address and the sender name **MedQueue**. In **Verify → Services → MedQueue Test → Email**, select that integration and save. Store the key in the provider integration and your secret manager. [Integration instructions](https://www.twilio.com/docs/verify/email)

## Connect the backend

In the existing Git-ignored local `.env`, set the three variables below with a private editor. Both Compose files pass them to the backend. A native Java launch needs the same variables in its process environment. For production, inject secrets through your deployment's secret store or restrict filesystem access to the operator's `.env.production`. Keep credentials out of frontend variables, shell history, screenshots and expanded Compose output.

| Backend variable | Value |
| --- | --- |
| `TWILIO_ACCOUNT_SID` | The real Account SID beginning with `AC` for the account that owns the service |
| `TWILIO_AUTH_TOKEN` | That account's live Auth Token from Twilio Console |
| `TWILIO_VERIFY_SERVICE_SID` | The `VA` SID for the service linked to SendGrid |

For a live check, leave `MEDQUEUE_VERIFY_FIXTURE` unset. On a responsive engine, run `docker compose config --quiet` and `docker compose up -d --build --wait` from the repository root for the local stack. Compose applies the new environment when it recreates the backend. Open the loopback URL in the README. The isolated browser runner supplies its own private fixture under the local-browser profile for development and regression testing.

## Verify real receipt and recovery

1. Open **Register**, use synthetic patient details with an inbox and an international-format phone number you control, and choose **Email**. Enter the received code in MedQueue. Expect **Account verified. Sign in to continue.**
2. Sign in and open **My account → Patient details**. Request verification for the recovery phone, enter the SMS code and confirm the phone shows as verified.
3. In a private browser window open **Forgot password?**. Enter that verified phone, submit the new SMS code, change the password and sign in with the new password. Refresh the original session and confirm it requires a new sign-in.
4. Record the channel, time and pass/fail. A passing delivery check requires both receipt at the destination and successful approval in MedQueue. Keep recipient details, codes, credentials and raw provider responses out of shared evidence.

If email fails, check domain verification, template activation, service linkage, SendGrid activity and remaining trial quota. For SMS, check the verified trial recipient, country code and Verify geographic permissions. For both channels, check that the account and service belong together. Use the provider's error number when troubleshooting. [Verify errors](https://www.twilio.com/docs/api/errors)
