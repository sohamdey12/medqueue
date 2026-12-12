import { writeFileSync } from 'node:fs';

// Never emit request bodies, assertion actual values, cookies, page screenshots or stacks.
export default class SafeReporter {
  cases = [];
  printsToStdio() { return true; }
  onStdOut() {}
  onStdErr() {}
  onBegin(_config, suite) {
    this.total = suite.allTests().length;
    console.log(`Browser cases discovered: ${this.total}`);
    for (const test of suite.allTests()) console.log(`CASE ${test.title}`);
  }
  onTestEnd(test, result) {
    this.cases.push({ title: test.title, status: result.status });
    console.log(`${result.status.toUpperCase()} ${test.title}`);
    if (result.status !== 'passed') console.log('Failure details withheld; reproduce with synthetic data in a private environment.');
  }
  onError() { console.log('Browser runner error (details withheld).'); }
  onEnd(result) {
    const listing = process.argv.includes('--list');
    const passed = this.cases.filter(c => c.status === 'passed').length;
    const status = !listing && (this.total !== 14 || passed !== 14 || this.cases.length !== 14) ? 'failed' : result.status;
    console.log(`Browser suite: ${status}; discovered: ${this.total ?? 0}; passed: ${passed}`);
    const output = process.env.MQ_E2E_REPORT_PATH;
    if (!listing && output) writeFileSync(output, JSON.stringify({ status, discovered: this.total, passed, cases: this.cases }, null, 2) + '\n', { flag: 'wx' });
    return { status };
  }
}
