import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createMotionLoader } from '../../resources/js/motion-loader.js';

/* Una media query finta: `matches` si cambia a mano, come farebbe il sistema. */
function media(reduce) {
    const listeners = new Set();
    return {
        matches: reduce,
        addEventListener: (_, fn) => listeners.add(fn),
        removeEventListener: (_, fn) => listeners.delete(fn),
        set(value) { this.matches = value; [...listeners].forEach(fn => fn({ matches: value })); },
        listeners,
    };
}

function setup({ reduce = false, fail = false } = {}) {
    const query = media(reduce);
    const calls = { load: 0, start: 0 };
    const module = { startMotion: () => { calls.start++; } };
    const state = { fail };
    const loader = createMotionLoader({
        media: () => query,
        load: () => { calls.load++; return state.fail ? Promise.reject(new Error('rete')) : Promise.resolve(module); },
    });
    return { loader, query, calls, module, state };
}

const settle = () => new Promise(resolve => setImmediate(resolve));

test('chi ha chiesto meno movimento non scarica GSAP', async () => {
    const { loader, calls } = setup({ reduce: true });

    assert.equal(loader.ready(), null);
    assert.equal(await loader.request(), null);
    await loader.start();
    await settle();

    assert.deepEqual(calls, { load: 0, start: 0 });
});

test('con il movimento ammesso il modulo si chiede una volta sola e le animazioni partono', async () => {
    const { loader, calls, module } = setup();

    await Promise.all([loader.start(), loader.request(), loader.request()]);

    assert.deepEqual(calls, { load: 1, start: 1 });
    assert.equal(loader.ready(), module);
    assert.equal(calls.load, 1);
});

test('ready non fa aspettare nessuno: null finché il modulo non è arrivato, e intanto lo chiede', async () => {
    const { loader, calls, module } = setup();

    assert.equal(loader.ready(), null);
    assert.equal(calls.load, 1);
    await settle();

    assert.equal(loader.ready(), module);
    assert.equal(calls.load, 1);
});

test('un download fallito non è un errore e si riprova alla prossima occasione', async () => {
    const { loader, calls, module, state } = setup({ fail: true });

    assert.equal(await loader.request(), null);
    assert.equal(loader.ready(), null);
    await settle();
    state.fail = false;

    assert.equal(await loader.request(), module);
    assert.equal(calls.load, 3);
});

test('riattivare il movimento a pagina aperta fa partire le animazioni in quel momento, una volta', async () => {
    const { loader, calls, query } = setup({ reduce: true });

    await loader.start();
    assert.equal(query.listeners.size, 1);

    query.set(false);
    await settle();
    assert.deepEqual(calls, { load: 1, start: 1 });
    assert.equal(query.listeners.size, 0);

    query.set(true);
    query.set(false);
    await settle();
    assert.deepEqual(calls, { load: 1, start: 1 });
});

test('nessun modulo del percorso critico importa motion.js o GSAP in modo statico', () => {
    const statico = /^\s*import\s[^;]*?from\s*['"](?:\.\/motion(?:\.js)?|gsap(?:\/[^'"]*)?)['"]/m;

    for (const file of ['app.js', 'map.js', 'event-filters.js', 'motion-loader.js', 'sponsorship-metrics.js', 'sponsorship-banner.js']) {
        const source = readFileSync(new URL(`../../resources/js/${file}`, import.meta.url), 'utf8');
        assert.equal(statico.test(source), false, `${file} importa motion.js o GSAP in cima al file`);
    }

    // Il controllo deve saper riconoscere ciò che cerca: motion.js importa GSAP così.
    assert.equal(statico.test(readFileSync(new URL('../../resources/js/motion.js', import.meta.url), 'utf8')), true);
});
