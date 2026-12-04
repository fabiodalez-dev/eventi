<?php

declare(strict_types=1);

namespace App\Support;

use Illuminate\Support\Facades\Vite;
use Throwable;

/**
 * Il carattere della pagina, per poterlo chiedere **prima** che serva.
 *
 * Archivo arriva da `@fontsource-variable`, importato dentro `app.css`. Comodo,
 * ma crea una catena in serie: il browser scarica l'HTML, poi il CSS, e solo
 * dopo averlo letto scopre che gli serve un `.woff2`. Tre viaggi di rete uno
 * dietro l'altro, e nel frattempo i titoli — che qui sono enormi e in grassetto
 * 800 — restano nel carattere di ripiego. È l'elemento più grande sopra la
 * piega: finché non arriva il font, il tempo di disegno non si ferma.
 *
 * Un `preload` nell'intestazione rompe la catena: il font parte **insieme** al
 * foglio di stile invece che dopo.
 *
 * **Il `crossorigin` non è facoltativo**, nemmeno per un file dello stesso
 * dominio: i font si scaricano sempre in modalità anonima, e un preload
 * dichiarato senza quell'attributo finisce in una cache diversa da quella in
 * cui il CSS andrà a cercarlo. Il file viene scaricato due volte e il preload,
 * invece di guadagnare tempo, lo fa perdere.
 */
final class Fonts
{
    /**
     * I caratteri da annunciare nell'intestazione, per il tema della pagina.
     *
     * Manrope serve sempre. Il carattere dei titoli dipende dal tema: Archivo
     * nello scuro, Bricolage Grotesque nel chiaro. Quando il tema è noto al
     * server — la scelta del profilo, o il cookie `incitta_appearance` — si
     * annuncia quello solo.
     *
     * **Alla prima visita il tema non è noto**: lo decide il browser, dal
     * sistema, con lo script in testa alla pagina. Prima se ne annunciava
     * soltanto Manrope, e il carattere dei titoli — che con `font-display:
     * block` tiene i titoli invisibili finché non arriva — partiva solo dopo
     * la lettura del foglio di stile: tre viaggi di rete in fila proprio
     * nella visita in cui niente è ancora in cache. Ora si annunciano tutti e
     * due, ciascuno con il `media` del tema a cui serve: il browser scarica
     * quello che corrisponde al proprio sistema e ignora l'altro. La stessa
     * pagina vale per chiunque, quindi può stare nella cache di pagina.
     *
     * Il `media` segue il sistema, non la memoria locale: chi ha perso il
     * cookie ma conserva nel browser una scelta diversa dal sistema riceve,
     * per quella sola pagina, l'annuncio del carattere sbagliato. Lo script
     * rimette il cookie e dalla pagina successiva il tema è di nuovo noto.
     *
     * @return list<array{href: string, media: string|null}>
     */
    public static function preloads(?string $theme): array
    {
        $families = match ($theme) {
            'dark' => ['manrope' => null, 'archivo' => null],
            'light' => ['manrope' => null, 'bricolage' => null],
            default => [
                'manrope' => null,
                'archivo' => '(prefers-color-scheme: dark)',
                'bricolage' => '(prefers-color-scheme: light)',
            ],
        };

        $preloads = [];

        foreach ($families as $family => $media) {
            $href = self::latin($family);

            if ($href !== null) {
                $preloads[] = ['href' => $href, 'media' => $media];
            }
        }

        return $preloads;
    }

    /**
     * Il percorso del carattere latino, o `null` se la build non lo contiene.
     *
     * Torna `null` invece di sollevare: se un domani il pacchetto cambia il
     * nome dei propri file, la pagina deve perdere il preload — non spegnersi.
     * Il font continuerebbe ad arrivare dal CSS come sempre.
     */
    public static function latin(string $family = 'archivo'): ?string
    {
        $files = [
            'archivo' => 'archivo/files/archivo-latin-wght-normal.woff2',
            'manrope' => 'manrope/files/manrope-latin-wght-normal.woff2',
            'bricolage' => 'bricolage-grotesque/files/bricolage-grotesque-latin-opsz-normal.woff2',
        ];
        if (! isset($files[$family])) {
            return null;
        }
        try {
            return Vite::asset('node_modules/@fontsource-variable/'.$files[$family]);
        } catch (Throwable) {
            return null;
        }
    }
}
