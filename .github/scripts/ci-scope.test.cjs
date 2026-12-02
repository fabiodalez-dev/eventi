const { test } = require('node:test');
const assert = require('node:assert/strict');
const { scope } = require('./ci-scope.cjs');

for (const [name, event, paths, expected] of [
    ['release is complete even for web-only changes', 'push', ['resources/css/app.css'], { web: true, android: true, concurrency: true }],
    ['manual is complete', 'workflow_dispatch', [], { web: true, android: true, concurrency: true }],
    ['frontend skips Android', 'pull_request', ['resources/views/events/show.blade.php', 'package-lock.json'], { web: true, android: false, concurrency: false }],
    ['Android skips web', 'pull_request', ['android/app/build.gradle.kts'], { web: false, android: true, concurrency: false }],
    ['backend protects API consumers', 'pull_request', ['app/Http/Resources/EventResource.php'], { web: true, android: true, concurrency: false }],
    ['docs only', 'pull_request', ['docs/FRONTEND-CACHE.md', 'README.md'], { web: false, android: false, concurrency: false }],
    ['mixed changes', 'pull_request', ['android/app/build.gradle.kts', 'resources/css/app.css'], { web: true, android: true, concurrency: false }],
    ['unknown fails closed', 'pull_request', ['new-runtime-file'], { web: true, android: true, concurrency: true }],
    ['workflow changes run everything', 'pull_request', ['.github/workflows/ci.yml'], { web: true, android: true, concurrency: true }],
    ['empty diff runs everything', 'pull_request', [], { web: true, android: true, concurrency: true }],
    ['root runtime PHP runs everything', 'pull_request', ['artisan'], { web: true, android: true, concurrency: true }],
    ['ticketing runs the concurrency tests', 'pull_request', ['app/Services/Ticketing/TicketingService.php'], { web: true, android: true, concurrency: true }],
    ['check-in runs the concurrency tests', 'pull_request', ['app/Actions/Account/AssignCheckinStaff.php'], { web: true, android: true, concurrency: true }],
    ['sponsorships run the concurrency tests', 'pull_request', ['app/Services/Sponsorship/RecordSponsorshipMetric.php'], { web: true, android: true, concurrency: true }],
    ['rides run the concurrency tests', 'pull_request', ['app/Models/RideRequest.php'], { web: true, android: true, concurrency: true }],
    ['carpool runs the concurrency tests', 'pull_request', ['app/Services/Carpool/CarpoolService.php'], { web: true, android: true, concurrency: true }],
    ['migrations run the concurrency tests', 'pull_request', ['database/migrations/2026_12_02_000000_example.php'], { web: true, android: true, concurrency: true }],
    ['the concurrency tests run themselves', 'pull_request', ['tests/Integration/CarpoolConcurrencyTest.php'], { web: true, android: true, concurrency: true }],
    ['PHP dependencies run the concurrency tests', 'pull_request', ['composer.lock'], { web: true, android: true, concurrency: true }],
    ['an unrelated feature test does not', 'pull_request', ['tests/Feature/Web/HomeTest.php'], { web: true, android: true, concurrency: false }],
    ['a ticketing view alone does not', 'pull_request', ['resources/views/ticketing/show.blade.php'], { web: true, android: false, concurrency: false }],
]) {
    test(name, () => assert.deepEqual(scope(event, paths), expected));
}
