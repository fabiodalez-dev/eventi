const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');

const workflow = readFileSync('.github/workflows/ci.yml', 'utf8');
const nightly = readFileSync('.github/workflows/nightly.yml', 'utf8');

// The body of one top-level job, up to the next job (or the end of the file).
function job(source, id) {
    const match = new RegExp(`^  ${id}:\\n(?<body>(?:(?:    .*|\\s*)\\n)*)`, 'm').exec(source);
    assert.ok(match, `job ${id} not found`);
    return match.groups.body;
}

test('the first release verification does not inherit the skipped Lighthouse job', () => {
    // Without an explicit condition the implicit success() looks at every job
    // `deploy` depends on, and a paused (skipped) Lighthouse skipped this one too.
    const first = job(workflow, 'verify-release');
    assert.match(first, /needs: deploy\n/);
    assert.match(first, /if: \$\{\{ !cancelled\(\) && needs\.deploy\.result == 'success' \}\}/);
    for (const id of ['verify-release-retry', 'verify-release-last']) {
        assert.match(job(workflow, id), /!cancelled\(\) && needs\.deploy\.result == 'success' && needs\.verify-release\.outputs\.verified != 'true'/);
    }
});

test('the deploy trigger keeps the response out of the public log', () => {
    const deploy = job(workflow, 'deploy');
    const step = deploy.slice(deploy.indexOf('- name: Chiedi al server di aggiornarsi'));
    assert.match(step, /--output "\$response"/);
    assert.match(step, /node \.github\/scripts\/deploy-trigger\.cjs "\$code" "\$response"/);
    assert.doesNotMatch(step, /--fail\b|cat "\$response"|--verbose|-v /);
    assert.match(step, /\|\| code=000/);
});

test('pull requests and main stop only on critical advisories', () => {
    assert.match(job(workflow, 'quality'), /composer audit --no-interaction --format=json > "\$RUNNER_TEMP\/composer-audit\.json" \|\| true\n\s+node \.github\/scripts\/composer-audit-gate\.cjs/);
    assert.match(job(workflow, 'tests'), /npm audit --audit-level=critical\n/);
    assert.doesNotMatch(workflow, /npm audit --audit-level=(high|moderate|low)|composer audit --no-interaction\n/);
});

test('the nightly run reports every advisory and never gates a release', () => {
    const audit = job(nightly, 'audit');
    assert.match(audit, /run: composer audit --locked --no-interaction\n/);
    assert.match(audit, /run: npm audit\n/);
    assert.match(nightly, /^  schedule:\n(?:\s+#.*\n)*\s+- cron: /m);
    assert.match(nightly, /^  workflow_dispatch:/m);
    assert.match(nightly, /^permissions:\n  contents: read\n/m);
    const report = job(nightly, 'report');
    assert.match(report, /permissions:\n      issues: write\n/);
    assert.equal((nightly.match(/issues: write/g) ?? []).length, 1);
    assert.match(report, /needs: \[audit, mutation, random-seed\]/);
    assert.match(job(nightly, 'random-seed'), /TEST_FAKER_SEED: \$\{\{ inputs\.seed \|\| github\.run_id \}\}/);
    // Pull requests and main keep the fixed base: only the nightly run changes it.
    assert.doesNotMatch(workflow, /TEST_FAKER_SEED:/);
});

test('every third-party action is pinned to a commit', () => {
    for (const source of [workflow, nightly]) {
        const uses = [...source.matchAll(/uses: (\S+)/g)].map(match => match[1]).filter(value => !value.startsWith('./'));
        assert.ok(uses.length > 0);
        for (const value of uses) assert.match(value, /@[a-f0-9]{40}$/);
    }
});

test('concurrency and migration tests have their own job and database', () => {
    const races = job(workflow, 'concurrency');
    assert.match(races, /if: needs\.scope\.outputs\.concurrency == 'true'/);
    assert.match(races, /MARIADB_DATABASE: eventi_test_concorrenza/);
    assert.match(races, /pest tests\/Concurrency tests\/Integration --ci/);
    assert.match(races, /DB_DATABASE: eventi_test_concorrenza/);
    assert.match(job(workflow, 'scope'), /concurrency: \$\{\{ steps\.scope\.outputs\.concurrency \}\}/);
});

test('the Pest shards run in parallel and print the seeds of failed tests', () => {
    for (const body of [job(workflow, 'tests'), job(nightly, 'random-seed')]) {
        assert.match(body, /pest --ci --shard=\$\{\{ matrix\.shard \}\}\/3 --parallel --processes=4 --log-junit storage\/logs\/junit\.xml/);
        // Worker output never reaches the log: the seeds go through a file.
        assert.match(body, /TEST_FAKER_SEED_LOG: \$\{\{ runner\.temp \}\}\/faker-seeds\.txt/);
        assert.match(body, /if: failure\(\)\n\s+run: cat "\$RUNNER_TEMP\/faker-seeds\.txt"/);
    }
});
