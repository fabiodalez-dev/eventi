// Native navigation remains in charge of requests, history and fallback.
const publicPage = value => {
    if (!value) return false;
    const url = new URL(value, location.href);
    return url.origin === location.origin && /^\/(?:$|eventi(?:\/|$)|locali(?:\/|$)|mappa(?:\/|$)|cerca(?:\/|$)|categorie(?:\/|$))/.test(url.pathname);
};
const reduced = () => matchMedia('(prefers-reduced-motion: reduce)').matches;
// Una transizione saltata rifiuta le sue promesse, e senza un `catch` resta un
// errore in console. Succede quando la saltiamo noi («Transition was skipped»)
// e quando la interrompe il browser («Transition was aborted»), quindi vale
// per tutte: la navigazione riesce comunque, manca solo l'animazione.
const quiet = transition => {
    for (const promise of [transition?.ready, transition?.finished, transition?.updateCallbackDone]) promise?.catch(() => {});
};
const skip = transition => {
    transition?.skipTransition();
};
// Un modulo inviato non si anima. Dopo un POST con redirect, Chromium apre la
// transizione nella pagina che si lascia e la rifiuta in quella che arriva
// («ViewTransition opt-in disabled»). La promessa rifiutata nasce nella pagina
// nuova, dove nessuno script la raggiunge, e resta un errore in console. Il
// listener sta su `window`, dopo quelli dei moduli, così un invio fermato da
// uno script (`preventDefault`) non conta.
let submitting = false;
window.addEventListener('submit', event => { if (!event.defaultPrevented) submitting = true; });
window.addEventListener('pageshow', () => { submitting = false; });
window.addEventListener('pageswap', event => {
    quiet(event.viewTransition);
    if (!event.viewTransition || reduced() || submitting) { skip(event.viewTransition); return; }
    const destination = event.activation?.entry?.url;
    if (!publicPage(location.href) || !publicPage(destination)) { skip(event.viewTransition); return; }
    const link = [...document.querySelectorAll('.event-card a, .home-poster-feature')]
        .find(anchor => anchor.href === destination && anchor.getBoundingClientRect().bottom > 0 && anchor.getBoundingClientRect().top < innerHeight);
    const photo = link?.closest('.event-card, .home-poster-feature')?.querySelector('.event-poster-frame');
    if (!photo) return;
    photo.style.viewTransitionName = 'event-photo';
    event.viewTransition.finished.finally(() => photo.style.removeProperty('view-transition-name')).catch(() => {});
});
window.addEventListener('pagereveal', event => {
    quiet(event.viewTransition);
    if (!event.viewTransition || reduced()) { skip(event.viewTransition); return; }
    if (!publicPage(location.href) || !publicPage(window.navigation?.activation?.from?.url)) { skip(event.viewTransition); return; }
    const photo = document.querySelector('.event-detail-hero .event-poster-frame');
    if (!photo) return;
    photo.style.viewTransitionName = 'event-photo';
    event.viewTransition.finished.finally(() => photo.style.removeProperty('view-transition-name')).catch(() => {});
});
