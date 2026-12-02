function passed(needs, lighthousePaused = false) {
    if (needs.scope?.result !== 'success') return false;
    const { web, android, concurrency } = needs.scope.outputs ?? {};
    if (![web, android, concurrency].every(value => ['true', 'false'].includes(value))) return false;
    const required = [];
    if (web === 'true') {
        required.push('quality', 'tests', 'browser');
        if (!(lighthousePaused && needs.lighthouse?.result === 'skipped')) required.push('lighthouse');
    }
    if (android === 'true') required.push('android');
    if (concurrency === 'true') required.push('concurrency');
    return required.every(job => needs[job]?.result === 'success');
}

if (require.main === module) {
    if (!passed(JSON.parse(process.env.NEEDS_JSON), process.env.LIGHTHOUSE_PAUSED === 'true')) process.exit(1);
}

module.exports = { passed };
