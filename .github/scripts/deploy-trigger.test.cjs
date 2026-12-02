const { test } = require('node:test');
const assert = require('node:assert/strict');
const { spawnSync } = require('node:child_process');
const { mkdtempSync, writeFileSync } = require('node:fs');
const { tmpdir } = require('node:os');
const { join } = require('node:path');
const { summarize } = require('./deploy-trigger.cjs');

const sensitive = '/home/account/eventi/storage SQLSTATE[HY000] password=hunter2 token-abc';
const failedOutput = [
    '→ allinea il commit verificato', '→ dipendenze PHP', '→ prepara gli asset', '→ installa gli asset', '→ migrate',
    '«migrate» è fallito:', `  ${sensitive}`,
].join('\n');

test('a successful trigger reports the last step', () => {
    const result = summarize('200', JSON.stringify({ stato: 'rilasciato', output: '→ optimize\n→ deploy:verify\nRilasciato abc1234 messaggio' }));
    assert.equal(result.level, 'notice');
    assert.match(result.message, /ultimo passo «deploy:verify»/);
    assert.doesNotMatch(result.message, /abc1234/);
});

test('a failed release names the failed step and nothing from the output', () => {
    const result = summarize('500', JSON.stringify({ stato: 'fallito', output: failedOutput }));
    assert.equal(result.level, 'error');
    assert.match(result.message, /fallito al passo «migrate» \(HTTP 500, 5 passi avviati\)/);
    for (const fragment of ['/home', 'SQLSTATE', 'hunter2', 'token-abc']) assert.equal(result.message.includes(fragment), false);
});

test('a failure with a step label in the first group is named too', () => {
    const output = '→ allinea il commit verificato\n→ dipendenze PHP\n«dipendenze PHP» è fallito:\n  comando: /opt/php composer install';
    assert.match(summarize('500', JSON.stringify({ stato: 'fallito', output })).message, /al passo «dipendenze PHP»/);
});

test('a failure before any step says so without quoting the reason', () => {
    const result = summarize('500', JSON.stringify({ stato: 'fallito', output: `Preparazione/backup fallito: ${sensitive}` }));
    assert.match(result.message, /prima di avviare i passi/);
    assert.equal(result.message.includes('hunter2'), false);
});

test('lines printed by the failed program are never taken for step labels', () => {
    const output = '→ migrate\n«migrate» è fallito:\n→ segreto in chiaro\n«altro segreto» è fallito';
    const result = summarize('500', JSON.stringify({ stato: 'fallito', output }));
    assert.match(result.message, /al passo «migrate» \(HTTP 500, 1 passi avviati\)/);
    assert.equal(result.message.includes('segreto'), false);
});

test('a step name that is not a plain label is never printed', () => {
    const output = `→ ${sensitive}\n«${sensitive}» è fallito:`;
    const result = summarize('500', JSON.stringify({ stato: 'fallito', output }));
    assert.equal(result.message.includes('hunter2'), false);
    assert.equal(result.message.includes('/home'), false);
});

test('known refusals are explained', () => {
    assert.match(summarize('409', JSON.stringify({ stato: 'occupato' })).message, /HTTP 409/);
    assert.equal(summarize('404', '<html>Not found</html>').level, 'error');
    assert.match(summarize('429', '').message, /HTTP 429/);
});

test('an unreachable trigger keeps the cron fallback warning', () => {
    for (const code of ['000', '', undefined, 'abc']) {
        assert.deepEqual(summarize(code, ''), { level: 'warning', message: 'Innesco non raggiungibile; attendo il cron e verifico il rilascio.' });
    }
});

test('an unexpected body is reported by status only', () => {
    const result = summarize('502', `<html>${sensitive}</html>`);
    assert.match(result.message, /HTTP 502, corpo non JSON/);
    assert.equal(result.message.includes('hunter2'), false);
});

test('the command never fails the step and never prints the body', () => {
    const directory = mkdtempSync(join(tmpdir(), 'deploy-trigger-'));
    const file = join(directory, 'response.json');
    writeFileSync(file, JSON.stringify({ stato: 'fallito', output: failedOutput }));
    const script = join(__dirname, 'deploy-trigger.cjs');
    const failed = spawnSync(process.execPath, [script, '500', file], { encoding: 'utf8', env: { PATH: process.env.PATH } });
    assert.equal(failed.status, 0);
    assert.match(failed.stdout, /^::error title=Innesco del rilascio::Il rilascio sul server è fallito al passo «migrate»/);
    assert.equal((failed.stdout + failed.stderr).includes('hunter2'), false);
    const missing = spawnSync(process.execPath, [script, '000', join(directory, 'missing.json')], { encoding: 'utf8', env: { PATH: process.env.PATH } });
    assert.equal(missing.status, 0);
    assert.match(missing.stdout, /^::warning title=Innesco del rilascio::Innesco non raggiungibile/);
});
