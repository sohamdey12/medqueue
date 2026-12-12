// Private, synthetic Verify contract fixture mounted only by the isolated browser runner.
import {createServer} from 'node:http';
import {randomBytes} from 'node:crypto';
const pending = new Set();
createServer(async (req,res) => {
  let body = '';
  for await (const chunk of req) body += chunk;
  const fields = new URLSearchParams(body);
  let sid, status, httpStatus;
  if (req.method === 'POST' && req.url.endsWith('/Verifications')) {
    sid = 'VE' + randomBytes(16).toString('hex');
    pending.add(sid); status = 'pending'; httpStatus = 201;
  } else if (req.method === 'POST' && req.url.endsWith('/VerificationCheck')) {
    sid = fields.get('VerificationSid');
    if (!pending.has(sid)) httpStatus = 404;
    else {
      status = fields.get('Code') === '382701' ? 'approved' : 'pending';
      if (status === 'approved') pending.delete(sid);
      httpStatus = 200;
    }
  } else httpStatus = 404;
  res.writeHead(httpStatus,{'Content-Type':'application/json'});
  res.end(JSON.stringify({sid,status}));
}).listen(8099);
