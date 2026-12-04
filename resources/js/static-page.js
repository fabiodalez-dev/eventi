/**
 * Le pagine servite come file statici dal web server (issue #160).
 *
 * Una pagina statica è la stessa che PHP darebbe a un anonimo, scritta una
 * volta e servita a tutti senza avviare PHP: `<html data-pagina-statica>`.
 * Quello che in un file servito a tutti non può stare arriva qui, dopo:
 *
 * - **il token CSRF**, vuoto nel file. I browser attuali non ne hanno
 *   bisogno (mandano `Sec-Fetch-Site`, che Laravel 13 accetta); per gli
 *   altri, un modulo che parte senza token aspetta di riceverlo da
 *   `/sessione/token`, e una chiamata che riceve 419 si ripete una volta con
 *   il token (`fetchWithCsrf`, che scrive il token anche nei moduli);
 * - **i frammenti** da `/pagina/frammenti`: «In corso» e il prossimo evento
 *   se sono cambiati dalla copia, le sponsorizzazioni estratte per questa
 *   visita, i gettoni delle visualizzazioni. Finché non arrivano le misure
 *   non partono: un gettone vale una visualizzazione, e nel file non c'è.
 *
 * Su una pagina disegnata da PHP non fa niente.
 */

export const TOKEN_URL = '/sessione/token';
export const FRAGMENTS_URL = '/pagina/frammenti';

/** Se questa pagina è una copia statica. */
export function isStaticPage(doc = globalThis.document) {
    return doc?.documentElement?.hasAttribute?.('data-pagina-statica') === true;
}

/** Una sola richiesta del token per pagina, anche se lo chiedono in tanti. */
const pendingTokens = new WeakMap();

/**
 * Il token CSRF della sessione: quello della pagina, se c'è, altrimenti lo
 * chiede una volta sola e lo scrive nella `<meta>` e nei moduli.
 */
export function ensureCsrfToken(doc = globalThis.document, fetchImpl = globalThis.fetch) {
    const meta = doc.querySelector('meta[name="csrf-token"]');
    if (meta?.content) return Promise.resolve(meta.content);

    if (pendingTokens.has(doc)) return pendingTokens.get(doc);

    const pending = fetchImpl(TOKEN_URL, { credentials: 'same-origin', cache: 'no-store', headers: { Accept: 'application/json' } })
        .then(response => (response.ok ? response.json() : Promise.reject(new Error('token'))))
        .then(({ token }) => {
            if (typeof token !== 'string' || token === '') throw new Error('token');
            if (meta) meta.content = token;
            for (const input of doc.querySelectorAll('input[name="_token"]')) {
                if (!input.value) input.value = token;
            }
            return token;
        })
        .catch(() => {
            pendingTokens.delete(doc);
            return '';
        });
    pendingTokens.set(doc, pending);

    return pending;
}

/**
 * `fetch` con un secondo tentativo dopo un 419 su una pagina statica: il
 * browser non ha mandato `Sec-Fetch-Site` e la pagina non aveva il token.
 */
export async function fetchWithCsrf(url, init = {}, { doc = globalThis.document, fetchImpl = globalThis.fetch } = {}) {
    const response = await fetchImpl(url, init);
    if (response?.status !== 419 || !isStaticPage(doc)) return response;

    const token = await ensureCsrfToken(doc, fetchImpl);
    if (!token) return response;

    return fetchImpl(url, { ...init, headers: { ...(init.headers ?? {}), 'X-CSRF-TOKEN': token } });
}

/**
 * Un modulo con il token vuoto che sta per partire davvero aspetta il token.
 * Si ascolta **dopo** gli altri (fase di risalita, sul documento): se uno
 * script ha già preso l'invio in mano (`preventDefault`, come il tema
 * dell'ospite o il banner del consenso, che usano `fetchWithCsrf`) qui non
 * si fa niente e nessuna richiesta in più parte. Il modulo riparte con
 * `requestSubmit()` e lo stesso pulsante.
 */
export function guardForms(doc = globalThis.document, fetchImpl = globalThis.fetch) {
    const retried = new WeakSet();

    doc.addEventListener('submit', event => {
        const form = event.target;
        if (event.defaultPrevented || !form || typeof form.querySelector !== 'function' || String(form.method).toLowerCase() !== 'post') return;
        const input = form.querySelector('input[name="_token"]');
        if (!input || input.value || retried.has(form)) return;

        event.preventDefault();
        retried.add(form);
        const submitter = event.submitter?.form === form ? event.submitter : undefined;

        void ensureCsrfToken(doc, fetchImpl).then(() => {
            submitter ? form.requestSubmit(submitter) : form.requestSubmit();
            retried.delete(form);
        });
    });
}

/** Le coppie di commenti `<!-- page-cache-{name}:start … -->` / `:end -->`, in ordine. */
export function regions(doc, name) {
    const walker = doc.createTreeWalker(doc.body, 128 /* NodeFilter.SHOW_COMMENT */);
    const found = [];
    let open = null;

    for (let node = walker.nextNode(); node; node = walker.nextNode()) {
        const text = node.data.trim();
        if (text.startsWith(`page-cache-${name}:start`)) open = node;
        else if (text === `page-cache-${name}:end` && open !== null && open.parentNode === node.parentNode) {
            found.push({ start: open, end: node });
            open = null;
        }
    }

    return found;
}

/** Sostituisce ciò che sta fra i due commenti. Gli script non si eseguono (`<template>`). */
export function replaceRegion(doc, { start, end }, html) {
    for (let node = start.nextSibling; node && node !== end; node = start.nextSibling) node.remove();
    const template = doc.createElement('template');
    template.innerHTML = html;
    end.parentNode.insertBefore(template.content, end);
}

/**
 * Mette nella pagina la risposta di `/pagina/frammenti`. Le regioni e gli
 * elementi in attesa di gettone si abbinano per posizione: il server ha
 * scritto il descrittore leggendo la pagina nello stesso ordine.
 */
export function applyFragments(doc, data) {
    for (const name of ['live-now', 'home-next']) {
        const html = data?.live?.[name];
        const [region] = regions(doc, name);
        if (typeof html === 'string' && region) replaceRegion(doc, region, html);
    }

    const slots = Array.isArray(data?.slots) ? data.slots : [];
    const promoted = slots.map(slot => slot?.occurrence).filter(id => Number.isInteger(id));
    /* Le date promosse escono dalla griglia: quelle che c'erano prima di
       inserire le card, cioè non quella dentro la card stessa. */
    const duplicates = promoted.flatMap(id => [...doc.querySelectorAll(`article[data-flip-id="occurrence-${id}"]`)]);

    regions(doc, 'sponsor').forEach((region, index) => {
        const html = slots[index]?.html;
        if (typeof html === 'string') replaceRegion(doc, region, html);
    });
    for (const article of duplicates) article.remove();

    const tokens = Array.isArray(data?.tokens) ? data.tokens : [];
    [...doc.querySelectorAll('[data-static-gettone]')].forEach((element, index) => {
        if (typeof tokens[index] === 'string') element.setAttribute('data-sponsorship-token', tokens[index]);
        element.removeAttribute('data-static-gettone');
    });

    const opportunities = Array.isArray(data?.opportunities) ? data.opportunities : [];
    [...doc.querySelectorAll('[data-static-occasione]')].forEach((element, index) => {
        if (typeof opportunities[index] === 'string') element.setAttribute('data-sponsorship-opportunity-token', opportunities[index]);
        element.removeAttribute('data-static-occasione');
    });
}

/**
 * Chiede i frammenti e li mette nella pagina. Un secondo tentativo dopo un
 * errore di rete o del server; se non arrivano la pagina resta com'è, con le
 * sezioni dal vivo della copia e senza gettoni (niente misure, mai misure
 * doppie).
 *
 * @returns {Promise<boolean>} se la pagina è cambiata
 */
export async function loadFragments(doc = globalThis.document, { fetchImpl = globalThis.fetch, wait = ms => new Promise(resolve => setTimeout(resolve, ms)) } = {}) {
    const descriptor = doc.querySelector('meta[name="pagina-statica-frammenti"]')?.content;
    if (!descriptor) return false;

    for (let attempt = 0; attempt < 2; attempt++) {
        try {
            const response = await fetchImpl(`${FRAGMENTS_URL}?d=${encodeURIComponent(descriptor)}`, {
                cache: 'no-store',
                credentials: 'same-origin',
                headers: { Accept: 'application/json' },
            });
            if (response.ok) {
                applyFragments(doc, await response.json());
                return true;
            }
            if (response.status < 500) return false;
        } catch {
            /* Rete assente: si riprova una volta. */
        }
        if (attempt === 0) await wait(1500);
    }

    return false;
}

/**
 * Avvia tutto su una pagina statica. Restituisce la promessa che si risolve
 * quando la pagina è completa: chi misura le sponsorizzazioni la aspetta.
 */
export function staticPage(doc = globalThis.document) {
    if (!isStaticPage(doc)) return Promise.resolve(false);
    guardForms(doc);

    return loadFragments(doc).then(changed => {
        if (changed) doc.dispatchEvent(new Event('pagina-statica:aggiornata'));
        return changed;
    });
}
