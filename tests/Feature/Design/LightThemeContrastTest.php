<?php

declare(strict_types=1);

/**
 * Il testo del tema chiaro passa WCAG AA sulle superfici su cui sta davvero.
 *
 * `PRODUCT.md` dichiara AA come obiettivo, e un obiettivo scritto in un
 * documento non ferma nessuno: `--ink-subtle` è rimasto a 3,56:1 per mesi, in
 * novantotto punti, perché il valore veniva da un prototipo e «a occhio si
 * leggeva». Qui il contrasto si calcola dai valori del foglio di stile, con la
 * formula di WCAG, e una modifica al token o a una superficie che lo riporta
 * sotto soglia fallisce prima di arrivare a un visitatore.
 *
 * Questo file guarda i token; i casi che dipendono dall'impaginazione — un
 * testo sopra una foto, un'opacità — li vede solo un controllo nel browser.
 */
function lightTokens(string $file): array
{
    $css = (string) file_get_contents(resource_path('css/'.$file));

    /* Il primo blocco `:root[data-theme="light"]` che dichiara l'inchiostro:
       in ciascuno dei due file è quello dei token di base. */
    preg_match_all('/:root\[data-theme="light"\]\s*\{(.*?)\n\}/s', $css, $blocchi);

    foreach ($blocchi[1] as $blocco) {
        if (! str_contains($blocco, '--ink-subtle:')) {
            continue;
        }

        preg_match_all('/--([a-z-]+):\s*(#[0-9a-f]{6})\s*;/i', $blocco, $coppie, PREG_SET_ORDER);

        return array_column($coppie, 2, 1);
    }

    return [];
}

function relativeLuminance(string $hex): float
{
    $canali = array_map(
        function (string $coppia): float {
            $valore = hexdec($coppia) / 255;

            return $valore <= 0.04045 ? $valore / 12.92 : (($valore + 0.055) / 1.055) ** 2.4;
        },
        str_split(ltrim($hex, '#'), 2),
    );

    return 0.2126 * $canali[0] + 0.7152 * $canali[1] + 0.0722 * $canali[2];
}

function contrastRatio(string $testo, string $fondo): float
{
    $chiaro = max(relativeLuminance($testo), relativeLuminance($fondo));
    $scuro = min(relativeLuminance($testo), relativeLuminance($fondo));

    return ($chiaro + 0.05) / ($scuro + 0.05);
}

it('calcola il contrasto come WCAG', function (): void {
    expect(round(contrastRatio('#000000', '#ffffff'), 2))->toBe(21.0)
        ->and(round(contrastRatio('#767676', '#ffffff'), 2))->toBe(4.54)
        /* Il valore di prima, che il piano ha misurato a 3,56:1. */
        ->and(round(contrastRatio('#85847e', '#faf9f6'), 2))->toBe(3.56);
});

it('il testo di terzo livello passa AA su ogni superficie chiara su cui è usato', function (string $superficie): void {
    $token = lightTokens('light.css');

    expect($token)->toHaveKeys(['ink-subtle', $superficie])
        ->and(contrastRatio($token['ink-subtle'], $token[$superficie]))->toBeGreaterThanOrEqual(4.5);
})->with([
    'il fondo della pagina' => ['canvas'],
    'riquadri e campi' => ['surface'],
    'le superfici rialzate' => ['surface-raised'],
    'il grigio del passaggio del puntatore' => ['light-hover'],
]);

it('il testo secondario e quello principale passano AA anche sul fondo incassato', function (string $inchiostro): void {
    $token = lightTokens('light.css');

    foreach (['canvas', 'surface', 'surface-raised', 'surface-sunken', 'light-hover', 'accent-soft'] as $superficie) {
        expect(contrastRatio($token[$inchiostro], $token[$superficie]))
            ->toBeGreaterThanOrEqual(4.5, "{$inchiostro} su {$superficie}");
    }
})->with(['ink', 'ink-muted']);

it('resta una gerarchia: il terzo livello non è più scuro del secondo', function (): void {
    $token = lightTokens('light.css');

    expect(contrastRatio($token['ink-subtle'], $token['canvas']))
        ->toBeLessThan(contrastRatio($token['ink-muted'], $token['canvas']));
});

it('i due strati che definiscono il tema chiaro dichiarano lo stesso inchiostro', function (): void {
    /* `appearance.css` è lo strato di partenza, `light.css` arriva dopo e
       vince. Se divergono, il valore che si legge nel primo file non è quello
       che si vede: è così che il token sotto soglia è rimasto inosservato. */
    $base = lightTokens('appearance.css');
    $finale = lightTokens('light.css');

    foreach (['ink', 'ink-muted', 'ink-subtle'] as $inchiostro) {
        expect(strtolower($base[$inchiostro]))->toBe(strtolower($finale[$inchiostro]), $inchiostro);
    }
});

it('sul fondo incassato della mappa la frase di ripiego usa il testo secondario', function (): void {
    /* `--ink-subtle` lì si ferma a 4,33:1: è l'unica superficie chiara su cui
       non passa, e l'unico testo che ci stava sopra. */
    $vista = (string) file_get_contents(resource_path('views/components/events-map.blade.php'));

    preg_match('/<p class="([^"]*)" data-map-placeholder>/', $vista, $classi);

    expect($classi[1] ?? '')->toContain('text-ink-muted')->not->toContain('text-ink-subtle');
});
