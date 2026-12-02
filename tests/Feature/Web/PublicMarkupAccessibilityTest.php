<?php

declare(strict_types=1);

use Illuminate\Support\Facades\File;

/**
 * Due difetti di marcatura che non si vedono e che nessun test guardava.
 *
 * **`aria-label` su un elemento senza ruolo.** Un `div`, uno `span` o un `p`
 * non hanno un ruolo che possa portare un nome: l'attributo è vietato dalla
 * specifica ARIA e i lettori di schermo lo ignorano o lo leggono a seconda
 * dell'umore. Chi lo scrive crede di aver dato un nome a qualcosa; chi ascolta
 * non sente niente. Va dato un ruolo (`group` a un insieme di controlli, `img`
 * a un segno senza testo) oppure la frase va scritta nel testo.
 *
 * **Attributi di Alpine nel sito pubblico.** Alpine non è caricato — la CSP
 * non permette di valutare espressioni scritte negli attributi — quindi un
 * `x-show` o un `:required` in una vista pubblica è lettera morta: il
 * comportamento che descrive non esiste.
 */
function publicViews(): array
{
    $viste = [];

    foreach (File::allFiles(resource_path('views')) as $file) {
        $percorso = str_replace('\\', '/', $file->getRelativePathname());

        /* Il pannello è un altro prodotto: lì Alpine c'è, con Filament. */
        if (str_starts_with($percorso, 'filament/') || str_starts_with($percorso, 'vendor/') || str_starts_with($percorso, 'livewire/')) {
            continue;
        }

        /* I commenti di Blade non arrivano al browser. */
        $viste[$percorso] = (string) preg_replace_callback(
            '/\{\{--.*?--\}\}/s',
            fn (array $commento): string => str_repeat("\n", substr_count($commento[0], "\n")),
            (string) file_get_contents($file->getPathname()),
        );
    }

    return $viste;
}

/**
 * Gli attributi di un tag che comincia a `$inizio`, fino al `>` che lo chiude.
 * I `>` dentro una stringa o dentro `{{ … }}` (`=>`, `->`) non contano.
 */
function tagAttributes(string $sorgente, int $inizio): string
{
    $lunghezza = strlen($sorgente);
    $virgolette = null;

    for ($i = $inizio; $i < $lunghezza; $i++) {
        $carattere = $sorgente[$i];

        if ($virgolette !== null) {
            $virgolette = $carattere === $virgolette ? null : $virgolette;
        } elseif ($carattere === '"' || $carattere === "'") {
            $virgolette = $carattere;
        } elseif (substr($sorgente, $i, 2) === '{{') {
            $fine = strpos($sorgente, '}}', $i);
            $i = $fine === false ? $i : $fine + 1;
        } elseif ($carattere === '>' && ! in_array($sorgente[$i - 1], ['=', '-'], true)) {
            return substr($sorgente, $inizio, $i - $inizio);
        }
    }

    return substr($sorgente, $inizio);
}

it('nessun aria-label sta su un elemento senza ruolo', function (): void {
    $trovati = [];

    foreach (publicViews() as $percorso => $sorgente) {
        preg_match_all('/<(div|span|p|strong|em|small|label|time|i|b)\b/', $sorgente, $tag, PREG_OFFSET_CAPTURE);

        foreach ($tag[0] as $indice => [$apertura, $posizione]) {
            $attributi = tagAttributes($sorgente, $posizione + strlen($apertura));

            if (preg_match('/(?<![\w-]):?aria-label\s*=/', $attributi) === 1 && preg_match('/(?<![\w-]):?role\s*=/', $attributi) !== 1) {
                $trovati[] = $percorso.':'.(substr_count($sorgente, "\n", 0, $posizione) + 1).' <'.$tag[1][$indice][0].'>';
            }
        }
    }

    expect($trovati)->toBe([]);
});

it('riconosce il difetto che cerca', function (): void {
    // La controprova: la stessa lettura, su una riga che il difetto ce l'ha.
    $difettosa = '<div class="flex" aria-label="{{ __(\'filters.tag.label\') }}">';
    $corretta = '<div class="flex" role="group" aria-label="{{ $a => $b }}">';

    expect(preg_match('/(?<![\w-]):?role\s*=/', tagAttributes($difettosa, 4)))->toBe(0)
        ->and(preg_match('/(?<![\w-]):?aria-label\s*=/', tagAttributes($difettosa, 4)))->toBe(1)
        ->and(preg_match('/(?<![\w-]):?role\s*=/', tagAttributes($corretta, 4)))->toBe(1)
        ->and(tagAttributes($corretta, 4))->toEndWith('"');
});

it('lo script dei contatori non mette aria-label su uno span', function (): void {
    /* I contatori della community sono `<span data-community-count>`: il
       numero è già il loro testo, e la frase completa sta sul collegamento. */
    $sorgente = (string) file_get_contents(resource_path('js/carpool.js'));

    expect($sorgente)->not->toMatch("/node\.setAttribute\('aria-label'/");
});

it('nessuna vista pubblica porta attributi di Alpine', function (): void {
    $trovati = [];

    foreach (publicViews() as $percorso => $sorgente) {
        if (preg_match_all('/[\s"\'](x-(?:data|show|model|cloak|init|text|html|if|for|ref|bind|on|transition|effect)\b(?!-)|@(?:click|change|input|submit|keydown|keyup)[.=])/', $sorgente, $attributi) > 0) {
            $trovati[$percorso] = array_values(array_unique($attributi[1]));
        }
    }

    expect($trovati)->toBe([]);
});
