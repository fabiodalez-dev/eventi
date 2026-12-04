const { readFileSync } = require('node:fs');

// `composer audit --ignore-severity=…` non basta per «blocca solo la severità
// critica»: gli avvisi che arrivano da Packagist senza severità (`severity:
// null`) non rientrano in nessun livello da ignorare e fermano comunque il
// comando. Qui si legge il referto JSON: blocca soltanto ciò che è dichiarato
// critico, il resto si elenca come avviso e lo segnala il giro notturno.

// Il testo viene da un archivio di terzi: una riga sola, senza i caratteri con
// cui GitHub riconosce un comando del workflow.
function clean(value, limit = 200) {
    return String(value ?? '').replace(/[\u0000-\u001f\u007f]+/g, ' ').replace(/%/g, '%25').replace(/::/g, ': :').trim().slice(0, limit);
}

function review(report) {
    if (report === null || typeof report !== 'object' || Array.isArray(report) || !('advisories' in report)) {
        throw new Error('Il referto di composer audit non ha la forma attesa');
    }
    const lists = Array.isArray(report.advisories) ? report.advisories : Object.values(report.advisories ?? {});
    const advisories = lists.flatMap(list => (Array.isArray(list) ? list : Object.values(list ?? {}))).map(advisory => ({
        package: clean(advisory.packageName, 80),
        severity: clean(advisory.severity, 20).toLowerCase() || 'non dichiarata',
        id: clean(advisory.cve || advisory.advisoryId, 40),
        title: clean(advisory.title),
        link: clean(advisory.link),
    }));
    const abandoned = Array.isArray(report.abandoned) ? [] : Object.keys(report.abandoned ?? {}).map(name => clean(name, 80));

    return {
        blocking: advisories.filter(advisory => advisory.severity === 'critical'),
        reported: advisories.filter(advisory => advisory.severity !== 'critical'),
        abandoned,
    };
}

function lines({ blocking, reported, abandoned }) {
    const describe = advisory => `${advisory.package}: ${advisory.title} (${advisory.id || 'senza identificativo'}, severità ${advisory.severity}) ${advisory.link}`.trim();

    return [
        ...blocking.map(advisory => `::error title=Vulnerabilità critica in una dipendenza PHP::${describe(advisory)}`),
        ...reported.map(advisory => `::warning title=Avviso di sicurezza non bloccante::${describe(advisory)}`),
        ...abandoned.map(name => `::notice title=Pacchetto abbandonato::${name}`),
        `Avvisi critici: ${blocking.length}. Altri avvisi: ${reported.length}. Pacchetti abbandonati: ${abandoned.length}.`,
    ];
}

if (require.main === module) {
    let result;
    try {
        result = review(JSON.parse(readFileSync(process.argv[2], 'utf8')));
    } catch (error) {
        // Un audit che non si riesce a leggere non è un audit passato.
        console.log(`::error title=Audit delle dipendenze PHP non leggibile::${clean(error.message)}`);
        process.exit(1);
    }
    for (const line of lines(result)) console.log(line);
    if (result.blocking.length > 0) process.exit(1);
}

module.exports = { review, lines };
