/*
 * GSAP arriva dopo il primo disegno, e solo a chi lo userà.
 *
 * `motion.js` importa GSAP: chiunque lo importi in modo statico se lo porta nel
 * proprio pacchetto. È successo con `event-filters.js` e `map.js`: due import in
 * cima al file, e la libreria delle animazioni (trenta kilobyte compressi) è
 * finita fra i moduli che ogni pagina scarica prima di potersi dire pronta.
 *
 * Qui dentro GSAP non c'è. C'è la sola domanda «il movimento è ammesso?» e, se
 * la risposta è sì, la richiesta del modulo vero. Chi ha chiesto al sistema
 * meno movimento non scarica niente: le funzioni di `motion.js` per lui erano
 * già a vuoto, quindi il pacchetto sarebbe stato solo peso.
 *
 * **Un'animazione non fa mai aspettare un contenuto.** `ready()` restituisce il
 * modulo solo se è già arrivato: i filtri sostituiscono i risultati subito e
 * senza dissolvenza, invece di restare fermi finché la rete consegna una
 * libreria che serve a muovere dodici pixel. Per lo stesso motivo un download
 * fallito non è un errore: si riprova alla prossima occasione.
 */
const REDUCE = '(prefers-reduced-motion: reduce)';

export function createMotionLoader({
    media = () => matchMedia(REDUCE),
    load = () => import('./motion.js'),
} = {}) {
    let loaded = null;
    let pending = null;

    const reduced = () => media().matches;

    /* Il modulo, o `null` a chi ha chiesto meno movimento e a chi è senza rete. */
    const request = () => {
        if (reduced()) return Promise.resolve(null);
        if (loaded) return Promise.resolve(loaded);

        pending ??= load().then(
            (module) => { loaded = module; pending = null; return module; },
            () => { pending = null; return null; },
        );

        return pending;
    };

    /* Il modulo se è già qui, altrimenti `null` — e intanto lo si chiede. */
    const ready = () => {
        if (reduced()) return null;
        if (!loaded) void request();

        return loaded;
    };

    /*
     * Le animazioni di pagina. Chi apre il sito con il movimento ridotto e lo
     * riattiva a pagina aperta le riceve in quel momento: prima non c'era
     * ragione di scaricarle.
     */
    const start = () => {
        const run = () => request().then((module) => { module?.startMotion(); });
        const query = media();
        if (!query.matches) return run();

        const onChange = (event) => {
            if (event.matches) return;
            query.removeEventListener('change', onChange);
            void run();
        };
        query.addEventListener('change', onChange);

        return Promise.resolve();
    };

    return { reduced, request, ready, start };
}

const loader = createMotionLoader();

export const motionReady = loader.ready;
export const startMotion = loader.start;
