import { defineConfig } from 'vite';
import laravel from 'laravel-vite-plugin';
import tailwindcss from '@tailwindcss/vite';

// I font non passano da un CDN esterno (Bunny, Google): sono pacchetti
// @fontsource importati da resources/css/app.css e serviti dal nostro dominio.
// Un font remoto è un trasferimento di dati verso terzi a ogni visita.
export default defineConfig({
    plugins: [
        laravel({
            // La mappa e il calendario hanno un pacchetto ciascuno: MapLibre
            // e Alpine non devono pesare sulle pagine che non li usano.
            //
            // `resources/css/map.css` non è più un ingresso: lo importa
            // `map.js` insieme alla libreria, e nessuna vista lo dichiara.
            input: [
                'resources/css/app.css',
                'resources/js/app.js',
                'resources/js/map.js',
                'resources/js/calendar.js',
                'resources/js/comments.js',
                // L'interruttore delle notifiche push: un pacchetto suo perche'
                // vive in una pagina sola. Il service worker che serve NON e'
                // qui — sta in public/sw.js, perche' deve avere un indirizzo
                // stabile alla radice del sito (vedi il commento in quel file).
                'resources/js/push.js',
                // Il segnaposto trascinabile dei moduli del pannello: un
                // pacchetto a parte perche' Leaflet non deve pesare sul sito
                // pubblico ne' sulle pagine del pannello che non hanno mappe.
                'resources/js/filament-map.js',
                'resources/css/filament-map.css',
                // Il tema del pannello: sta a parte perche' e' un altro
                // prodotto CSS — quello del sito non entra in /admin e
                // viceversa.
                'resources/css/filament/admin/theme.css',
            ],
            refresh: true,
        }),
        tailwindcss(),
    ],
    build: {
        rolldownOptions: {
            output: {
                codeSplitting: {
                    groups: [
                        /*
                         * GSAP ha un file suo, e dentro c'è solo GSAP.
                         *
                         * Lasciato decidere al bundler, il nucleo di GSAP era
                         * finito nello stesso file dei moduli che `app.js` e
                         * `map.js` hanno in comune: per avere dieci righe sul
                         * conteggio delle sponsorizzazioni ogni pagina
                         * scaricava trenta kilobyte di animazioni prima di
                         * potersi dire pronta. Con un gruppo dichiarato nessun
                         * modulo nostro può più finirci accanto, e il file
                         * cambia nome solo quando cambia la versione di GSAP:
                         * resta nella cache del browser da un rilascio
                         * all'altro.
                         *
                         * Flip e le sue matrici restano fuori: servono solo al
                         * riordino dei risultati e si scaricano a richiesta.
                         *
                         * Che GSAP stia fuori dal percorso critico non lo
                         * garantisce questo gruppo ma chi lo importa — sempre
                         * con `import()`, da `motion-loader.js` — e lo
                         * verifica `tests/Feature/Web/BuildChunksTest.php` sul
                         * manifest.
                         */
                        { name: 'gsap', test: /[\\/]node_modules[\\/]gsap[\\/](?!Flip|utils[\\/])/ },
                    ],
                },
            },
        },
    },
    server: {
        watch: {
            ignored: ['**/storage/framework/views/**'],
        },
    },
});
