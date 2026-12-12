import test from 'node:test';
import assert from 'node:assert/strict';
import SafeReporter from './safe-reporter.mjs';
delete process.env.MQ_E2E_REPORT_PATH;
function run(count, status) {
  const reporter = new SafeReporter();
  reporter.total = count;
  reporter.cases = Array.from({length: count}, (_, i) => ({title: `Synthetic ${i}`, status: 'passed'}));
  return reporter.onEnd({status}).status;
}
test('accepts the exact 14-case passed inventory', () => assert.equal(run(14, 'passed'), 'passed'));
test('does not accept the old 13-case inventory', () => assert.equal(run(13, 'passed'), 'failed'));
test('does not mask a genuine suite-level failure', () => assert.equal(run(14, 'failed'), 'failed'));
