const { appendFileSync, readFileSync } = require('node:fs');

// L'innesco del rilascio risponde con l'output completo di `deploy:pull`:
// comandi, percorsi del server, messaggi di errore dei programmi. I log di
// questo repository sono pubblici, quindi il corpo non si stampa mai. Qui se
// ne ricava soltanto ciò che serve a capire dove si è fermato: codice HTTP,
// stato dichiarato e nome dei passi, che sono etichette scritte nel codice.

const STEP = /^[\p{L}\p{N}][\p{L}\p{N} :._-]{0,59}$/u;

function stepName(value) {
    const name = String(value ?? '').trim();
    return STEP.test(name) ? name : null;
}

function summarize(code, body) {
    const http = /^\d{3}$/.test(String(code)) ? String(code) : '000';
    if (http === '000') {
        return { level: 'warning', message: 'Innesco non raggiungibile; attendo il cron e verifico il rilascio.' };
    }

    let payload = null;
    try {
        payload = JSON.parse(body);
    } catch {
        payload = null;
    }
    const known = { rilasciato: 'rilasciato', fallito: 'fallito', occupato: 'occupato' };
    const state = payload !== null && typeof payload === 'object' ? known[payload.stato] ?? null : null;
    const output = payload !== null && typeof payload === 'object' && typeof payload.output === 'string' ? payload.output : '';
    // Dopo il primo «… è fallito» il comando riporta l'output del programma
    // caduto: da lì in poi nessuna riga è più un'etichetta scritta nel codice.
    const failure = /^«([^»\n]+)» è fallito/mu.exec(output);
    const failed = failure ? stepName(failure[1]) : null;
    const started = [...(failure ? output.slice(0, failure.index) : output).matchAll(/^→ (.+)$/gmu)].map(match => stepName(match[1])).filter(Boolean);
    const last = started.at(-1) ?? null;

    if (http === '200' && state === 'rilasciato') {
        return { level: 'notice', message: `Innesco riuscito (HTTP 200): il server dichiara il rilascio completato${last ? `, ultimo passo «${last}»` : ''}.` };
    }
    if (http === '409') {
        return { level: 'warning', message: 'Innesco rifiutato (HTTP 409): sul server un rilascio è già in corso. Verifico comunque il rilascio.' };
    }
    if (http === '404') {
        return { level: 'error', message: 'Innesco non trovato (HTTP 404): indirizzo o segreto non corrispondono a quelli del server. Attendo il cron e verifico il rilascio.' };
    }
    if (http === '429') {
        return { level: 'warning', message: 'Innesco rifiutato (HTTP 429): troppe richieste ravvicinate. Attendo il cron e verifico il rilascio.' };
    }
    if (state === 'fallito') {
        const where = failed
            ? `al passo «${failed}»`
            : last
                ? `dopo aver avviato «${last}», senza indicare un passo fallito`
                : 'prima di avviare i passi (un controllo preliminare lo ha fermato)';
        return { level: 'error', message: `Il rilascio sul server è fallito ${where} (HTTP ${http}, ${started.length} passi avviati). Il dettaglio è nei log del server: qui non si stampa.` };
    }

    return { level: 'error', message: `Risposta inattesa dall'innesco (HTTP ${http}${payload === null ? ', corpo non JSON' : ''}). Attendo il cron e verifico il rilascio.` };
}

if (require.main === module) {
    let result;
    try {
        let body = '';
        try {
            body = readFileSync(process.argv[3], 'utf8');
        } catch {
            body = '';
        }
        result = summarize(process.argv[2], body);
    } catch {
        result = { level: 'warning', message: 'Non riesco a leggere la risposta dell\'innesco. Attendo il cron e verifico il rilascio.' };
    }
    console.log(`::${result.level} title=Innesco del rilascio::${result.message}`);
    if (process.env.GITHUB_STEP_SUMMARY) appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${result.message}\n`);
    // L'esito del rilascio lo decide la verifica pubblica che segue, non questo passo.
}

module.exports = { summarize };
