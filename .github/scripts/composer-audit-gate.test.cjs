const { test } = require('node:test');
const assert = require('node:assert/strict');
const { execFileSync, spawnSync } = require('node:child_process');
const { mkdtempSync, writeFileSync } = require('node:fs');
const { tmpdir } = require('node:os');
const { join } = require('node:path');
const { review, lines } = require('./composer-audit-gate.cjs');

const advisory = (severity, extra = {}) => ({
    advisoryId: 'PKSA-test-0001', packageName: 'vendor/package', title: 'Example advisory', cve: null,
    link: 'https://example.test/advisory', severity, ...extra,
});

test('a clean report passes', () => {
    assert.deepEqual(review({ advisories: [], abandoned: [] }), { blocking: [], reported: [], abandoned: [] });
});

test('only a declared critical severity blocks', () => {
    const result = review({ advisories: { 'vendor/package': [advisory('critical'), advisory('high'), advisory('medium'), advisory('low')] }, abandoned: [] });
    assert.equal(result.blocking.length, 1);
    assert.deepEqual(result.reported.map(entry => entry.severity), ['high', 'medium', 'low']);
});

test('an advisory without severity is reported, not blocking', () => {
    // Packagist publishes advisories with `severity: null`; `--ignore-severity` cannot skip them.
    const result = review({ advisories: { 'filament/forms': [advisory(null)] }, abandoned: [] });
    assert.equal(result.blocking.length, 0);
    assert.equal(result.reported[0].severity, 'non dichiarata');
});

test('advisories keyed by id and abandoned packages are read', () => {
    const result = review({ advisories: { 'vendor/package': { 'PKSA-1': advisory('CRITICAL') } }, abandoned: { 'old/package': null, 'other/package': 'new/package' } });
    assert.equal(result.blocking.length, 1);
    assert.deepEqual(result.abandoned, ['old/package', 'other/package']);
});

test('an unreadable report fails closed', () => {
    for (const report of [null, [], {}, 'text']) assert.throws(() => review(report));
});

test('third-party text cannot inject workflow commands', () => {
    const output = lines(review({ advisories: { 'vendor/package': [advisory('high', { title: 'Bad\n::error::forged%0A::stop-commands::x' })] }, abandoned: [] }));
    assert.equal(output.length, 2);
    for (const line of output) assert.doesNotMatch(line.replace(/^::(warning|error|notice) title=[^:]+::/, ''), /\n|::/);
});

test('the command exits 1 only for a critical advisory or an unreadable report', () => {
    const directory = mkdtempSync(join(tmpdir(), 'audit-gate-'));
    const run = (name, content) => {
        const file = join(directory, name);
        writeFileSync(file, content);
        return spawnSync(process.execPath, [join(__dirname, 'composer-audit-gate.cjs'), file], { encoding: 'utf8' });
    };
    assert.equal(run('high.json', JSON.stringify({ advisories: { 'vendor/package': [advisory('high'), advisory(null)] }, abandoned: { 'old/package': null } })).status, 0);
    assert.equal(run('critical.json', JSON.stringify({ advisories: { 'vendor/package': [advisory('critical')] }, abandoned: [] })).status, 1);
    assert.equal(run('empty.json', '').status, 1);
    assert.match(execFileSync(process.execPath, [join(__dirname, 'composer-audit-gate.cjs'), join(directory, 'high.json')], { encoding: 'utf8' }), /Avvisi critici: 0\. Altri avvisi: 2\. Pacchetti abbandonati: 1\./);
});
