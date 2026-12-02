<?php

declare(strict_types=1);

namespace App\Support;

/**
 * I file che sul server esistono senza essere tracciati e che il commit da
 * rilasciare porta con sé.
 *
 * **Il fatto da cui nasce.** Un file copiato a mano sul server — per provare
 * una correzione prima di committarla — resta lì non tracciato. Quando il
 * commit che lo contiene arriva, `git merge --ff-only` si rifiuta di
 * sovrascriverlo («untracked working tree files would be overwritten») e il
 * rilascio si ferma: prima di questo controllo si fermava a sito già chiuso,
 * perché il controllo preventivo guardava solo i file tracciati.
 *
 * Si confrontano due elenchi che git sa dare senza toccare niente. I file
 * ignorati restano fuori (`--exclude-standard`): quelli git li sovrascrive
 * senza fermarsi, quindi non sono una collisione.
 */
final class ReleaseCollisions
{
    /**
     * I file non tracciati e non ignorati. `-z` perché git, senza, cita e
     * codifica i nomi con spazi o accenti, e il confronto non tornerebbe.
     *
     * @return list<string>
     */
    public static function untrackedCommand(): array
    {
        return ['git', 'ls-files', '--others', '--exclude-standard', '-z'];
    }

    /**
     * I percorsi che il commit aggiunge o modifica rispetto a quello in uso.
     * Le rinomine contano come aggiunte (`--no-renames`), le cancellazioni no
     * (`--diff-filter=d`): un file che sparisce non può sovrascrivere niente.
     *
     * @return list<string>
     */
    public static function incomingCommand(string $sha): array
    {
        return ['git', 'diff', '--name-only', '--no-renames', '--diff-filter=d', '-z', 'HEAD', $sha];
    }

    /**
     * I file non tracciati che il rilascio sovrascriverebbe.
     *
     * Conta anche l'incastro fra file e cartella: un `note` non tracciato
     * blocca l'arrivo di `note/oggi.md`, e viceversa.
     *
     * @return list<string>
     */
    public static function between(string $untracked, string $incoming): array
    {
        $arrivo = self::paths($incoming);

        if ($arrivo === []) {
            return [];
        }

        $esatti = array_fill_keys($arrivo, true);
        $collisioni = [];

        foreach (self::paths($untracked) as $file) {
            if (isset($esatti[$file])) {
                $collisioni[] = $file;

                continue;
            }

            foreach ($arrivo as $nuovo) {
                if (str_starts_with($nuovo, $file.'/') || str_starts_with($file, $nuovo.'/')) {
                    $collisioni[] = $file;

                    break;
                }
            }
        }

        sort($collisioni);

        return $collisioni;
    }

    /** @return list<string> */
    private static function paths(string $output): array
    {
        return array_values(array_filter(
            explode("\0", $output),
            static fn (string $path): bool => $path !== '',
        ));
    }
}
