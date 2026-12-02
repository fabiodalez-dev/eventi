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
 * **I file ignorati contano anche loro.** Git li considera sacrificabili: se
 * un commit aggiunge con `git add -f` un percorso che `.gitignore` esclude, il
 * merge sovrascrive in silenzio il file che il server teneva lì, e un
 * annullamento con `git reset --keep` lo cancella. Per questo ogni percorso
 * che il commit aggiunge (che in HEAD non c'è) si cerca anche sul disco:
 * qualunque cosa ci sia già, ignorata o no, è una collisione.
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
     * I percorsi che il commit cambia rispetto a quello in uso, ciascuno con
     * la sua lettera (`A` aggiunto, `M` modificato, `D` tolto, `T` cambiato di
     * tipo). Le rinomine contano come un'aggiunta e una cancellazione
     * (`--no-renames`).
     *
     * @return list<string>
     */
    public static function incomingCommand(string $sha): array
    {
        return ['git', 'diff', '--name-status', '--no-renames', '-z', 'HEAD', $sha];
    }

    /**
     * I file che il rilascio sovrascriverebbe o cancellerebbe.
     *
     * Dall'elenco di git: i non tracciati che stanno dove il commit porta un
     * file, compreso l'incastro fra file e cartella (un `note` non tracciato
     * blocca l'arrivo di `note/oggi.md`, e viceversa).
     *
     * Dal disco, se si passa `$root`: per ogni percorso aggiunto, il file (o
     * collegamento, o cartella) che c'è già, e un file che sta dove il
     * percorso vuole una cartella. Non è una collisione un file o una
     * cartella tracciati che il commit stesso toglie per mettere al loro
     * posto l'altro tipo: lì git sa cosa fare.
     *
     * @return list<string>
     */
    public static function between(string $untracked, string $incoming, ?string $root = null): array
    {
        $cambi = self::changes($incoming);
        $arrivo = array_keys(array_filter($cambi, static fn (string $stato): bool => $stato !== 'D'));

        if ($arrivo === []) {
            return [];
        }

        $esatti = array_fill_keys($arrivo, true);
        $collisioni = [];

        foreach (self::paths($untracked) as $file) {
            if (isset($esatti[$file])) {
                $collisioni[$file] = true;

                continue;
            }

            foreach ($arrivo as $nuovo) {
                if (str_starts_with($nuovo, $file.'/') || str_starts_with($file, $nuovo.'/')) {
                    $collisioni[$file] = true;

                    break;
                }
            }
        }

        if ($root !== null) {
            $tolti = array_keys(array_filter($cambi, static fn (string $stato): bool => $stato === 'D'));

            foreach (array_keys(array_filter($cambi, static fn (string $stato): bool => $stato === 'A')) as $aggiunto) {
                foreach (self::onDisk($root, $aggiunto, $tolti) as $file) {
                    $collisioni[$file] = true;
                }
            }
        }

        $collisioni = array_map(strval(...), array_keys($collisioni));
        sort($collisioni);

        return $collisioni;
    }

    /**
     * Ciò che sul disco sta già dove il commit aggiunge `$path`.
     *
     * @param  list<string>  $removed
     * @return list<string>
     */
    private static function onDisk(string $root, string $path, array $removed): array
    {
        $trovati = [];
        $pieno = rtrim($root, '/').'/'.$path;

        if (is_link($pieno) || file_exists($pieno)) {
            $cartellaCheVaVia = ! is_link($pieno) && is_dir($pieno) && array_filter(
                $removed,
                static fn (string $tolto): bool => str_starts_with($tolto, $path.'/'),
            ) !== [];

            if (! $cartellaCheVaVia) {
                $trovati[] = $path;
            }
        }

        $parti = explode('/', $path);
        array_pop($parti);
        $cartella = '';

        foreach ($parti as $parte) {
            $cartella = $cartella === '' ? $parte : $cartella.'/'.$parte;
            $pienaCartella = rtrim($root, '/').'/'.$cartella;

            if ((is_link($pienaCartella) || (file_exists($pienaCartella) && ! is_dir($pienaCartella))) && ! in_array($cartella, $removed, true)) {
                $trovati[] = $cartella;

                break;
            }
        }

        return $trovati;
    }

    /**
     * L'uscita di `git diff --name-status -z`: lettera e percorso si alternano.
     *
     * @return array<string, string> percorso => lettera
     */
    private static function changes(string $output): array
    {
        $parti = explode("\0", $output);
        $cambi = [];

        for ($i = 0; $i + 1 < count($parti); $i += 2) {
            $stato = substr($parti[$i], 0, 1);
            $percorso = $parti[$i + 1];

            if ($stato !== '' && $percorso !== '') {
                $cambi[$percorso] = $stato;
            }
        }

        return $cambi;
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
