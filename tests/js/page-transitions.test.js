import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

const source = readFileSync(new URL('../../resources/js/page-transitions.js', import.meta.url), 'utf8');

test('animates public navigation while leaving forms and reduced motion immediate', () => {
    for (const [from, to, reduced, expectedSkip] of [
        ['/', '/eventi', false, false],
        ['/eventi', '/mappa', false, false],
        ['/eventi', '/eventi/concerto/1', false, false],
        ['/registrati', '/il-mio-profilo', false, true],
        ['/eventi', '/accedi', false, true],
        ['/', '/eventi', true, true],
    ]) {
        for (const direction of ['pageswap', 'pagereveal']) {
            const listeners = {};
            let skipped = false;
            vm.runInNewContext(source, {
                URL, location: new URL(direction === 'pageswap' ? from : to, 'https://example.test'),
                matchMedia: () => ({ matches: reduced }),
                window: {
                    addEventListener: (name, callback) => { listeners[name] = callback; },
                    navigation: { activation: { from: { url: `https://example.test${from}` } } },
                },
                document: { querySelectorAll: () => [], querySelector: () => null },
            });
            listeners[direction]({
                activation: { entry: { url: `https://example.test${to}` } },
                viewTransition: { skipTransition: () => { skipped = true; } },
            });
            assert.equal(skipped, expectedSkip, `${direction}: ${from} → ${to}`);
        }
    }
});

test('a transition the browser aborts leaves no unhandled rejection', async () => {
    const unhandled = [];
    const listen = reason => unhandled.push(reason.message);
    process.on('unhandledRejection', listen);
    for (const direction of ['pageswap', 'pagereveal']) {
        const listeners = {};
        vm.runInNewContext(source, {
            URL, location: new URL('/locali/circolo', 'https://example.test'),
            matchMedia: () => ({ matches: false }),
            window: {
                addEventListener: (name, callback) => { listeners[name] = callback; },
                navigation: { activation: { from: { url: 'https://example.test/locali/circolo' } } },
            },
            document: { querySelectorAll: () => [], querySelector: () => null },
        });
        const aborted = () => Promise.reject(new Error(`${direction} aborted`));
        listeners[direction]({
            activation: { entry: { url: 'https://example.test/locali/circolo' } },
            viewTransition: { ready: aborted(), finished: aborted(), updateCallbackDone: aborted(), skipTransition: () => assert.fail('skipped') },
        });
    }
    await new Promise(resolve => setTimeout(resolve, 20));
    process.off('unhandledRejection', listen);
    assert.deepEqual(unhandled, []);
});

test('a submitted form does not animate, a form stopped by a script still does', () => {
    for (const [prevented, expectedSkip] of [[false, true], [true, false]]) {
        const listeners = {};
        let skipped = false;
        vm.runInNewContext(source, {
            URL, location: new URL('/locali/circolo', 'https://example.test'),
            matchMedia: () => ({ matches: false }),
            window: {
                addEventListener: (name, callback) => { listeners[name] = callback; },
                navigation: { activation: { from: { url: 'https://example.test/locali/circolo' } } },
            },
            document: { querySelectorAll: () => [], querySelector: () => null },
        });
        listeners.submit({ defaultPrevented: prevented });
        listeners.pageswap({
            activation: { entry: { url: 'https://example.test/locali/circolo#recensioni' } },
            viewTransition: { skipTransition: () => { skipped = true; } },
        });
        assert.equal(skipped, expectedSkip, `defaultPrevented=${prevented}`);
    }
});
