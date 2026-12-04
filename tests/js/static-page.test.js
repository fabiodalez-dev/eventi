import { test } from 'node:test';
import assert from 'node:assert/strict';
import { applyFragments, ensureCsrfToken, fetchWithCsrf, guardForms, loadFragments } from '../../resources/js/static-page.js';

/*
 * Le pagine statiche nel browser (issue #160): il token CSRF che arriva solo
 * se serve, i frammenti messi al posto giusto, i gettoni nell'ordine in cui
 * il server li ha scritti.
 */

/** Un DOM minimo: figli in fila, commenti, attributi, `querySelectorAll` sui pochi selettori usati. */
class Nodo {
    constructor(tipo, dati = {}) {
        Object.assign(this, { tipo, parentNode: null, children: [], attributes: {}, ...dati });
    }
    get nextSibling() {
        const fratelli = this.parentNode?.children ?? [];
        return fratelli[fratelli.indexOf(this) + 1] ?? null;
    }
    remove() {
        if (!this.parentNode) return;
        this.parentNode.children.splice(this.parentNode.children.indexOf(this), 1);
        this.parentNode = null;
    }
    append(...nodi) { for (const nodo of nodi) { nodo.remove?.(); nodo.parentNode = this; this.children.push(nodo); } }
    insertBefore(frammento, riferimento) {
        const nuovi = frammento.tipo === 'frammento' ? [...frammento.children] : [frammento];
        let indice = this.children.indexOf(riferimento);
        for (const nodo of nuovi) { nodo.parentNode = this; this.children.splice(indice++, 0, nodo); }
        frammento.children = [];
    }
    setAttribute(nome, valore) { this.attributes[nome] = String(valore); }
    getAttribute(nome) { return this.attributes[nome] ?? null; }
    hasAttribute(nome) { return nome in this.attributes; }
    removeAttribute(nome) { delete this.attributes[nome]; }
    *discendenti() { for (const figlio of this.children) { yield figlio; yield* figlio.discendenti(); } }
}

const commento = testo => new Nodo('commento', { data: ` ${testo} ` });
const elemento = (attributi = {}) => { const nodo = new Nodo('elemento'); nodo.attributes = { ...attributi }; return nodo; };

function documento(...figli) {
    const body = new Nodo('elemento');
    body.append(...figli);
    const doc = {
        body,
        documentElement: elemento({ 'data-pagina-statica': '' }),
        meta: { content: '' },
        createTreeWalker(radice) {
            const commenti = [...radice.discendenti()].filter(nodo => nodo.tipo === 'commento');
            return { nextNode: () => commenti.shift() ?? null };
        },
        createElement() {
            const template = { content: new Nodo('frammento') };
            Object.defineProperty(template, 'innerHTML', { set(html) { template.content.append(elemento({ html })); } });
            return template;
        },
        querySelector(selettore) { return selettore === 'meta[name="csrf-token"]' ? doc.meta : (selettore.includes('pagina-statica-frammenti') ? doc.frammenti ?? null : null); },
        querySelectorAll(selettore) {
            const tutti = [...body.discendenti()].filter(nodo => nodo.tipo === 'elemento');
            const flip = /article\[data-flip-id="([^"]+)"\]/.exec(selettore);
            if (flip) return tutti.filter(nodo => nodo.attributes['data-flip-id'] === flip[1]);
            const attributo = /^\[([a-z-]+)\]$/.exec(selettore);
            if (attributo) return tutti.filter(nodo => nodo.hasAttribute(attributo[1]));
            if (selettore === 'input[name="_token"]') return tutti.filter(nodo => nodo.attributes.name === '_token');
            return [];
        },
    };
    return doc;
}

const html = nodo => nodo.children.map(figlio => figlio.attributes.html ?? figlio.data ?? '').join('|');

test('mette sezioni dal vivo, card e gettoni al loro posto, e toglie dalla griglia la data promossa', () => {
    const vivo = [commento('page-cache-live-now:start'), elemento({ html: 'copia' }), commento('page-cache-live-now:end')];
    const prossimo = [commento('page-cache-home-next:start'), elemento({ html: 'prossimo' }), commento('page-cache-home-next:end')];
    const card = [commento('page-cache-sponsor:start'), elemento({ html: 'estratta alla scrittura' }), commento('page-cache-sponsor:end')];
    const griglia = elemento();
    griglia.append(elemento({ 'data-flip-id': 'occurrence-7' }), elemento({ 'data-flip-id': 'occurrence-8' }));
    const apertura = elemento({ 'data-static-gettone': '', 'data-sponsorship-token': '' });
    const spazio = elemento({ 'data-static-occasione': '', 'data-sponsorship-opportunity-token': '' });
    const doc = documento(...vivo, ...prossimo, ...card, griglia, apertura, spazio);

    applyFragments(doc, {
        live: { 'live-now': 'adesso', 'home-next': null },
        slots: [{ html: 'card della visita', occurrence: 7 }],
        tokens: ['v1.gettone'],
        opportunities: ['o1.occasione'],
    });

    assert.equal(html(doc.body).split('|').slice(0, 9).join('|'), ' page-cache-live-now:start |adesso| page-cache-live-now:end | page-cache-home-next:start |prossimo| page-cache-home-next:end | page-cache-sponsor:start |card della visita| page-cache-sponsor:end ');
    assert.deepEqual(griglia.children.map(nodo => nodo.attributes['data-flip-id']), ['occurrence-8']);
    assert.equal(apertura.getAttribute('data-sponsorship-token'), 'v1.gettone');
    assert.equal(apertura.hasAttribute('data-static-gettone'), false);
    assert.equal(spazio.getAttribute('data-sponsorship-opportunity-token'), 'o1.occasione');
});

test('il token si chiede una volta sola e finisce nella meta e nei moduli', async () => {
    const campo = elemento({ name: '_token' });
    campo.value = '';
    const doc = documento(campo);
    const chiamate = [];
    const fetchImpl = async url => { chiamate.push(url); return { ok: true, json: async () => ({ token: 'tok-123' }) }; };

    const [uno, due] = await Promise.all([ensureCsrfToken(doc, fetchImpl), ensureCsrfToken(doc, fetchImpl)]);

    assert.deepEqual([uno, due], ['tok-123', 'tok-123']);
    assert.deepEqual(chiamate, ['/sessione/token']);
    assert.equal(doc.meta.content, 'tok-123');
    assert.equal(campo.value, 'tok-123');
    assert.equal(await ensureCsrfToken(doc, async () => assert.fail('di nuovo')), 'tok-123');
});

test('una chiamata respinta con 419 si ripete una volta con il token, solo su una pagina statica', async () => {
    const doc = documento();
    const chiamate = [];
    const fetchImpl = async (url, init = {}) => {
        chiamate.push([url, init.headers?.['X-CSRF-TOKEN'] ?? null]);
        if (url === '/sessione/token') return { ok: true, json: async () => ({ token: 'tok-9' }) };
        return { status: init.headers?.['X-CSRF-TOKEN'] ? 204 : 419 };
    };

    const risposta = await fetchWithCsrf('/misura', { method: 'POST', headers: { 'X-CSRF-TOKEN': '' } }, { doc, fetchImpl });
    assert.equal(risposta.status, 204);
    assert.deepEqual(chiamate, [['/misura', ''], ['/sessione/token', null], ['/misura', 'tok-9']]);

    const php = documento();
    php.documentElement = elemento();
    chiamate.length = 0;
    assert.equal((await fetchWithCsrf('/misura', {}, { doc: php, fetchImpl })).status, 419);
    assert.deepEqual(chiamate, [['/misura', null]]);
});

test('un modulo senza token aspetta il token; uno già preso in mano da uno script no', async () => {
    const campo = elemento({ name: '_token' });
    campo.value = '';
    const doc = documento(campo);
    let gestore = null;
    doc.addEventListener = (nome, fn) => { if (nome === 'submit') gestore = fn; };
    const fetchImpl = async () => ({ ok: true, json: async () => ({ token: 'tok-form' }) });
    guardForms(doc, fetchImpl);

    const inviati = [];
    const pulsante = {};
    const modulo = { method: 'post', querySelector: () => campo, requestSubmit: chi => inviati.push(chi) };
    pulsante.form = modulo;
    let fermato = 0;

    gestore({ target: modulo, submitter: pulsante, defaultPrevented: false, preventDefault: () => fermato++ });
    await new Promise(resolve => setImmediate(resolve));
    await new Promise(resolve => setImmediate(resolve));

    assert.equal(fermato, 1);
    assert.equal(campo.value, 'tok-form');
    assert.deepEqual(inviati, [pulsante]);

    gestore({ target: { method: 'post', querySelector: () => ({ value: '' }) }, defaultPrevented: true, preventDefault: () => fermato++ });
    assert.equal(fermato, 1);
});

test('i frammenti: un secondo tentativo dopo un errore del server, nessuno dopo un rifiuto', async () => {
    const doc = documento();
    doc.frammenti = { content: 'descrittore.firma' };
    const risposte = [{ ok: false, status: 503 }, { ok: true, status: 200, json: async () => ({ tokens: [] }) }];
    const chiamate = [];
    const attese = [];

    assert.equal(await loadFragments(doc, { fetchImpl: async url => { chiamate.push(url); return risposte.shift(); }, wait: async ms => attese.push(ms) }), true);
    assert.deepEqual(chiamate, ['/pagina/frammenti?d=descrittore.firma', '/pagina/frammenti?d=descrittore.firma']);
    assert.deepEqual(attese, [1500]);

    chiamate.length = 0;
    assert.equal(await loadFragments(doc, { fetchImpl: async url => { chiamate.push(url); return { ok: false, status: 422 }; }, wait: async () => {} }), false);
    assert.equal(chiamate.length, 1);

    assert.equal(await loadFragments(documento(), { fetchImpl: async () => assert.fail('senza descrittore') }), false);
});
