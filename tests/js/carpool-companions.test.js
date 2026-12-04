import { test } from 'node:test';
import assert from 'node:assert/strict';
import { companionsConsent } from '../../resources/js/carpool-companions.js';

function form(value, { checked = false } = {}) {
    const handlers = {};
    const box = { required: false, checked };
    const row = { hidden: false, querySelector: selector => selector === 'input[type="checkbox"]' ? box : null };
    const seats = {
        value,
        form: { querySelector: selector => selector === '[data-companions]' ? row : null },
        addEventListener: (name, fn) => { handlers[name] = fn; },
    };
    const root = { querySelectorAll: selector => selector === '[data-companions-seats]' ? [seats] : [] };

    return { root, seats, row, box, handlers };
}

test('con un posto solo la dichiarazione sugli accompagnatori non si vede e non è richiesta', () => {
    const { root, row, box } = form('1');

    companionsConsent(root);

    assert.equal(row.hidden, true);
    assert.equal(box.required, false);
});

test('con più posti la casella compare ed è obbligatoria', () => {
    const { root, seats, row, box, handlers } = form('1');
    companionsConsent(root);

    seats.value = '3';
    handlers.input();

    assert.equal(row.hidden, false);
    assert.equal(box.required, true);
});

test('dopo un errore del server il modulo riparte dai posti già scritti', () => {
    const { root, row, box } = form('2', { checked: true });

    companionsConsent(root);

    assert.equal(row.hidden, false);
    assert.equal(box.required, true);
    assert.equal(box.checked, true);
});

test('tornando a un posto la spunta non resta nascosta nel modulo', () => {
    const { root, seats, row, box, handlers } = form('2', { checked: true });
    companionsConsent(root);

    seats.value = '1';
    handlers.change();

    assert.equal(row.hidden, true);
    assert.equal(box.required, false);
    assert.equal(box.checked, false);
});

test('un campo vuoto o non numerico vale come un posto solo', () => {
    for (const value of ['', 'abc', '0']) {
        const { root, row, box } = form(value);
        companionsConsent(root);
        assert.equal(row.hidden, true, `valore «${value}»`);
        assert.equal(box.required, false);
    }
});

test('una pagina senza quel modulo non fa niente', () => {
    assert.doesNotThrow(() => companionsConsent({ querySelectorAll: () => [] }));
});
