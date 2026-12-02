/*
 * «Chiedi un posto»: chi chiede più di un posto dichiara che gli accompagnatori
 * sono maggiorenni.
 *
 * La casella compare solo quando serve — con un posto solo non c'è nessuno da
 * dichiarare — e in quel caso è obbligatoria. Prima lo dicevano tre attributi
 * di Alpine (`x-data`, `x-show`, `:required`), ma nel sito pubblico Alpine non
 * è caricato: la casella restava sempre in vista e l'obbligo non scattava mai,
 * e a fermare la richiesta era solo il server, dopo l'invio.
 *
 * Senza JavaScript la casella resta visibile e facoltativa, com'era: chi
 * chiede due posti può spuntarla, e la regola vera continua a stare nel
 * server (`CarpoolActionRequest`: `accepted` quando i posti sono più di uno).
 */
export function companionsConsent(root = document) {
    root.querySelectorAll('[data-companions-seats]').forEach((seats) => {
        const row = seats.form?.querySelector('[data-companions]');
        const box = row?.querySelector('input[type="checkbox"]');
        if (!row || !box) return;

        const apply = () => {
            const group = Number(seats.value) > 1;
            row.hidden = !group;
            box.required = group;
            /* Tornando a un posto solo la dichiarazione non ha più oggetto:
               non deve partire spuntata da dietro una casella nascosta. */
            if (!group) box.checked = false;
        };

        seats.addEventListener('input', apply);
        seats.addEventListener('change', apply);
        apply();
    });
}
