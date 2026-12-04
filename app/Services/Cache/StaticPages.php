<?php

declare(strict_types=1);

namespace App\Services\Cache;

use App\DTOs\ConsentState;
use App\Enums\ConsentCategory;
use App\Models\City;
use App\Services\RememberedLocation;
use App\Support\BuildHtaccess;
use App\Support\Consent;
use App\Support\ContentVersion;
use App\Support\CurrentCity;
use App\Support\Sponsorship\ActiveGrants;
use Carbon\CarbonImmutable;
use FilesystemIterator;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Cache;
use RecursiveDirectoryIterator;
use RecursiveIteratorIterator;
use SplFileInfo;
use Throwable;

/**
 * Le copie delle pagine pubbliche scritte come HTML statico e servite dal web
 * server senza avviare PHP (issue #160).
 *
 * ## Perché
 *
 * `CachePage` tiene già pronte home, elenchi, categorie e schede dei locali,
 * ma la copia la serve Laravel: ogni visita passa dallo strato PHP
 * dell'hosting condiviso, dove il 30/10 circa metà delle richieste restava
 * ferma due, cinque o otto secondi prima ancora di arrivare al codice. Un
 * file statico lo serve LiteSpeed in circa cinquanta millisecondi.
 *
 * ## Come
 *
 * Quando `CachePage` serve a un anonimo una pagina che conserva, la scrive
 * anche qui, in `public/pagine-statiche/{schema}/{host}/{tema}/{consenso}/{percorso}/{file}.html`.
 * Le regole di `public/.htaccess` ricostruiscono lo stesso percorso dalla
 * richiesta — schema, intestazione `Host`, cookie del tema e del consenso,
 * indirizzo, `page` — e servono il file solo se esiste. Tutto ciò che non
 * corrisponde **esattamente** a una variante scritta passa a PHP come prima.
 *
 * Il percorso lo calcolano due codici diversi, questo e le regole del web
 * server, e devono dare la stessa risposta: per questo qui si scrive solo
 * quando la variante letta dalle intestazioni grezze (come la legge il web
 * server) coincide con quella che Laravel ha usato per disegnare la pagina.
 * Se le due letture non coincidono non si scrive niente, e la richiesta
 * successiva torna a PHP.
 *
 * ## Invalidazione
 *
 * La generazione di una città è un'impronta di tutto ciò che entra nella
 * chiave di `CachePage` e non dipende dalla singola richiesta: versione dei
 * contenuti, giorno, revisioni della cache e degli script del consenso,
 * manifesti del rilascio, concessioni attive. Quando cambia, i file della
 * città spariscono con una `rename()` (atomica) nel cestino della cartella;
 * la potatura al minuto li cancella, toglie le copie più vecchie del TTL
 * della cache di pagina e tiene il totale sotto il tetto configurato.
 *
 * Nessun errore di questa classe arriva alla risposta: chi la chiama da una
 * richiesta la avvolge in un `try`, e una scrittura che non riesce lascia
 * semplicemente la pagina a PHP.
 */
final class StaticPages
{
    /** Il cookie di chi deve passare da PHP: collegato, o con un messaggio in sessione. */
    public const DYNAMIC_COOKIE = 'incitta_dinamico';

    /** La scelta sul consenso in chiaro, per le regole del web server (`StaticPageCookies`). */
    public const CONSENT_COOKIE = 'incitta_consenso_pagina';

    /** Cambia quando cambia il formato dei file: le copie vecchie diventano di un'altra generazione. */
    private const FORMAT = 1;

    private const TRASH = '.cestino';

    private const GENERATION_KEY = 'pagine-statiche:generazione:';

    private const BYTES_KEY = 'pagine-statiche:byte';

    private const WRITTEN_KEY = 'pagine-statiche:byte-scritti';

    private const REFUSED_KEY = 'pagine-statiche:rifiutata:';

    /** Il percorso dell'indirizzo: minuscole, cifre e trattini, fino a otto segmenti. */
    private const PATH = '#\A/(?:[a-z0-9-]+(?:/[a-z0-9-]+){0,7})?\z#';

    /** Le sole pagine numerate che il web server riconosce: da 2 a 50. */
    private const PAGE = '/\Apage=([2-9]|[1-4][0-9]|50)\z/';

    public function __construct(private readonly StaticPageDocument $documents) {}

    /** Le copie statiche sono accese? Servono anche la cache di pagina e l'interruttore. */
    public static function active(): bool
    {
        return config()->boolean('page_cache.enabled') && config()->boolean('page_cache.static.enabled');
    }

    public function root(): string
    {
        return public_path(config()->string('page_cache.static.directory'));
    }

    /**
     * Il file di questa richiesta, relativo alla cartella, o `null` se la
     * richiesta non può avere una copia statica.
     *
     * Ogni condizione qui ha la sua gemella in `public/.htaccess`; quelle in
     * più (l'host di `APP_URL`, la variante del consenso confrontata con la
     * scelta vera) servono a non scrivere file che il web server non
     * servirebbe mai, o servirebbe alla persona sbagliata.
     */
    public function target(Request $request): ?string
    {
        if (! self::active() || ! $request->isMethod('GET')) {
            return null;
        }

        if ($request->headers->has('Authorization') || $request->headers->has('X-Requested-With')
            || str_contains(strtolower((string) $request->headers->get('Accept', '')), 'json')) {
            return null;
        }

        $host = $request->getHttpHost();
        if ($host !== $this->allowedHost() || preg_match('/\A[a-z0-9.-]+(?::[0-9]{1,5})?\z/', $host) !== 1) {
            return null;
        }

        $path = $request->getPathInfo();
        if (strlen($path) > 200 || preg_match(self::PATH, $path) !== 1) {
            return null;
        }

        $file = $this->fileFor((string) $request->server->get('QUERY_STRING', ''));
        $variant = $this->variant($request);

        if ($file === null || $variant === null) {
            return null;
        }

        $directory = trim($path, '/');

        return implode('/', array_filter([
            $request->isSecure() ? 'https' : 'http',
            $host,
            $variant['theme'],
            $variant['consent'],
            $directory,
            $file,
        ], static fn (string $part): bool => $part !== ''));
    }

    /** C'è già la copia di questa richiesta? */
    public function exists(string $relative): bool
    {
        return is_file($this->root().'/'.$relative);
    }

    /**
     * L'impronta di tutto ciò che, oltre all'indirizzo e alla variante, rende
     * valida una copia della città. È la parte della chiave di
     * `CachePage::key()` che non dipende dalla richiesta.
     */
    public function generation(int $cityId): string
    {
        $current = app(CurrentCity::class)->get();
        $timezone = $current !== null && (int) $current->getKey() === $cityId
            ? $current->timezone
            : ($cityId > 0 ? City::query()->whereKey($cityId)->value('timezone') : null);
        $timezone = is_string($timezone) && $timezone !== '' ? $timezone : config()->string('app.timezone');

        return sha1(implode('|', [
            self::FORMAT,
            $cityId,
            ContentVersion::for($cityId),
            app()->getLocale(),
            CarbonImmutable::now($timezone)->format('Y-m-d'),
            (string) Cache::get('frontend_cache_revision', '0'),
            (string) Cache::get('consent_scripts_revision', '0'),
            config()->string('consent.version'),
            is_file(public_path('build/release.json')) ? (string) hash_file('sha256', public_path('build/release.json')) : '',
            is_file(public_path('build/manifest.json')) ? (string) hash_file('sha256', public_path('build/manifest.json')) : '',
            ActiveGrants::fingerprint($cityId),
        ]));
    }

    /**
     * Scrive la copia statica di una pagina dallo scheletro che `CachePage`
     * ha appena conservato (o letto).
     *
     * `$generation` è l'impronta presa **prima** di disegnare la pagina: se
     * nel frattempo è cambiata (un evento pubblicato mentre si disegnava) la
     * copia non si scrive, e se cambia mentre si scrive la si cancella. È la
     * stessa protezione che la versione nella chiave dà alla cache di pagina.
     *
     * @return bool se il file è stato scritto
     */
    public function store(Request $request, string $skeleton, int $cityId, string $generation, bool $overwrite): bool
    {
        $relative = $this->target($request);

        if ($relative === null) {
            return false;
        }

        $path = $this->root().'/'.$relative;

        if (! $overwrite && is_file($path)) {
            return false;
        }

        if ($this->generation($cityId) !== $generation) {
            return false;
        }

        $this->adopt($cityId, $generation);

        /* Una pagina che non si può rendere statica (gli script del consenso)
           non si riprova a ogni visita servita da PHP: lo si ricorda per la
           generazione. */
        $refused = self::REFUSED_KEY.sha1($relative.'|'.$generation);

        if (Cache::has($refused)) {
            return false;
        }

        $html = $this->documents->build($skeleton, $request, $cityId);

        if ($html === null) {
            Cache::put($refused, true, now()->addMinutes(config()->integer('page_cache.ttl_minutes')));

            return false;
        }

        if (! $this->withinBudget(strlen($html))) {
            return false;
        }

        $this->prepareRoot();

        $directory = dirname($path);
        if (! is_dir($directory) && ! @mkdir($directory, 0o755, true) && ! is_dir($directory)) {
            return false;
        }

        $temporary = $directory.'/.scrittura-'.bin2hex(random_bytes(6));

        if (@file_put_contents($temporary, $html) !== strlen($html)) {
            @unlink($temporary);

            return false;
        }

        @chmod($temporary, 0o644);

        if (! @rename($temporary, $path)) {
            @unlink($temporary);

            return false;
        }

        /* Cambiata mentre si scriveva: chi ha cambiato la generazione ha già
           svuotato la città, e questo file è arrivato dopo. */
        if ($this->generation($cityId) !== $generation) {
            @unlink($path);

            return false;
        }

        try {
            Cache::increment(self::WRITTEN_KEY, strlen($html));
        } catch (Throwable) {
            // Il conteggio serve al tetto ed è già approssimato: lo rifà la potatura.
        }

        return true;
    }

    /**
     * Rende non valide le copie di una città, subito: le cartelle spariscono
     * con una `rename()` nel cestino, che la potatura svuota.
     *
     * La città predefinita vive alla radice di ogni variante (`/eventi`), le
     * altre sotto il proprio prefisso (`/{slug}/eventi`): invalidare la
     * predefinita svuota tutto, anche le altre città, che si riscrivono alla
     * visita successiva. Con una città sola è la stessa cosa, e sbagliare per
     * eccesso costa una pagina disegnata da PHP, mai una pagina vecchia.
     */
    public function invalidateCity(int $cityId): void
    {
        if (! is_dir($this->root())) {
            return;
        }

        $default = City::query()->active()->orderBy('id')->value('id');
        $slug = City::query()->whereKey($cityId)->value('slug');

        if ($default === null || (int) $default === $cityId || ! is_string($slug) || preg_match('/\A[a-z][a-z0-9-]*\z/', $slug) !== 1) {
            $this->purge();

            return;
        }

        foreach (glob($this->root().'/*/*/*/*/'.$slug, GLOB_ONLYDIR) ?: [] as $directory) {
            $this->trash($directory);
        }
    }

    /**
     * `purge()` per chi cambia qualcosa che vale per tutte le pagine (gli
     * script del consenso, «svuota la cache»): un errore qui non deve
     * fermare il salvataggio, e la potatura al minuto ci ripasserebbe comunque.
     */
    public static function forgetAll(): void
    {
        try {
            app(self::class)->purge();
        } catch (Throwable $exception) {
            report($exception);
        }
    }

    /** Toglie tutte le copie, in un colpo per ogni cartella di primo livello. */
    public function purge(): void
    {
        $root = $this->root();

        if (! is_dir($root)) {
            return;
        }

        foreach (scandir($root) ?: [] as $entry) {
            if (in_array($entry, ['.', '..', '.htaccess', self::TRASH], true)) {
                continue;
            }

            $this->trash($root.'/'.$entry);
        }
    }

    /**
     * La manutenzione al minuto: generazioni cambiate, cestino, copie scadute,
     * tetto alla dimensione totale.
     *
     * A copie spente svuota tutto: è ciò che rende l'interruttore sicuro da
     * spegnere, perché le regole del web server servono qualunque file trovino.
     *
     * @return array{files: int, bytes: int, removed: int}
     */
    public function prune(): array
    {
        $root = $this->root();

        if (! self::active()) {
            $this->purge();
        } else {
            foreach (City::query()->active()->orderBy('id')->pluck('id') as $cityId) {
                $this->adopt((int) $cityId, $this->generation((int) $cityId));
            }
        }

        if (! is_dir($root)) {
            return ['files' => 0, 'bytes' => 0, 'removed' => 0];
        }

        $this->deleteTree($root.'/'.self::TRASH);

        /* Spente: via anche la cartella, così lo scheduler smette di lanciare
           la potatura (`routes/console.php` guarda se esiste). */
        if (! self::active()) {
            $this->deleteTree($root);

            return ['files' => 0, 'bytes' => 0, 'removed' => 0];
        }

        $expired = CarbonImmutable::now()->subMinutes(config()->integer('page_cache.ttl_minutes'))->getTimestamp();
        $removed = 0;
        $files = [];

        foreach ($this->files() as $file) {
            $mtime = $file->getMTime();

            /* Le scritture rimaste a metà da un processo ucciso: dopo un
               minuto non sono più di nessuno. */
            $abandoned = str_starts_with($file->getFilename(), '.scrittura-') && $mtime < time() - 60;

            if ($abandoned || ($file->getExtension() === 'html' && $mtime < $expired)) {
                $removed += @unlink($file->getPathname()) ? 1 : 0;

                continue;
            }

            $files[] = [$file->getPathname(), $mtime, $file->getSize()];
        }

        $total = array_sum(array_column($files, 2));
        $count = count($files);
        $cap = $this->capBytes();

        /* Oltre il tetto si tolgono le più vecchie, fino all'80%: restare
           appena sotto vorrebbe dire potare di nuovo al minuto dopo. */
        if ($total > $cap) {
            usort($files, static fn (array $a, array $b): int => $a[1] <=> $b[1]);

            foreach ($files as [$path, , $size]) {
                if ($total <= $cap * 0.8) {
                    break;
                }

                if (@unlink($path)) {
                    $total -= $size;
                    $count--;
                    $removed++;
                }
            }
        }

        $this->removeEmptyDirectories($root);

        Cache::forever(self::BYTES_KEY, $total);
        Cache::forever(self::WRITTEN_KEY, 0);

        return ['files' => $count, 'bytes' => $total, 'removed' => $removed];
    }

    /**
     * Il valore del cookie del consenso per le regole del web server: la
     * versione dell'informativa e una cifra per categoria, oppure `null` per
     * chi non ha ancora scelto.
     */
    public static function consentVariant(?ConsentState $state): ?string
    {
        if ($state === null) {
            return null;
        }

        $flags = '';

        foreach (ConsentCategory::optional() as $category) {
            $flags .= $state->allows($category) ? '1' : '0';
        }

        $version = preg_replace('/[^A-Za-z0-9-]/', '-', config()->string('consent.version')) ?? '';

        return substr($version, 0, 40).'.'.$flags;
    }

    /**
     * Tema e consenso come li legge il web server, dalle intestazioni grezze,
     * confrontati con come li legge Laravel. `null` quando la richiesta non
     * ha copia (un cookie che esclude) o quando le due letture non
     * coincidono.
     *
     * @return array{theme: string, consent: string}|null
     */
    private function variant(Request $request): ?array
    {
        $raw = (string) $request->headers->get('Cookie', '');

        if (preg_match('/(^|;\s*)('.self::DYNAMIC_COOKIE.'|'.RememberedLocation::COOKIE.'|remember_[A-Za-z0-9_]+)=/', $raw) === 1) {
            return null;
        }

        $theme = preg_match('/(^|;\s*)incitta_appearance=(light|dark)(;|$)/', $raw, $match) === 1 ? $match[2] : 'system';
        $laravelTheme = in_array($request->cookie('incitta_appearance'), ['light', 'dark'], true) ? $request->cookie('incitta_appearance') : 'system';

        if ($theme !== $laravelTheme) {
            return null;
        }

        $expected = self::consentVariant(app(Consent::class)->state());
        $consentCookie = preg_quote(config()->string('consent.cookie'), '/');

        if (preg_match('/(^|;\s*)'.self::CONSENT_COOKIE.'=([A-Za-z0-9._-]{1,64})(;|$)/', $raw, $match) === 1) {
            $consent = $match[2];
        } elseif (preg_match('/(^|;\s*)'.$consentCookie.'=/', $raw) === 1) {
            return null;
        } else {
            $consent = null;
        }

        if ($consent !== $expected) {
            return null;
        }

        return ['theme' => 't-'.$theme, 'consent' => 'c-'.($consent ?? 'nd')];
    }

    /** Il nome del file per la query string grezza, o `null`. */
    private function fileFor(string $query): ?string
    {
        if ($query === '') {
            return 'index.html';
        }

        return preg_match(self::PAGE, $query, $match) === 1 ? 'pagina-'.$match[1].'.html' : null;
    }

    private function allowedHost(): string
    {
        $url = parse_url(config()->string('app.url'));

        if (! is_array($url) || ! isset($url['host'])) {
            return '';
        }

        return strtolower($url['host']).(isset($url['port']) ? ':'.$url['port'] : '');
    }

    /**
     * La generazione che i file della città su disco rappresentano. Se non è
     * quella di adesso, i file sono di prima e si tolgono.
     */
    private function adopt(int $cityId, string $generation): void
    {
        $known = Cache::get(self::GENERATION_KEY.$cityId);

        if ($known === $generation) {
            return;
        }

        if ($known !== null) {
            $this->invalidateCity($cityId);
        }

        Cache::forever(self::GENERATION_KEY.$cityId, $generation);
    }

    private function withinBudget(int $bytes): bool
    {
        $used = (int) Cache::get(self::BYTES_KEY, 0) + (int) Cache::get(self::WRITTEN_KEY, 0);

        return $used + $bytes <= $this->capBytes();
    }

    private function capBytes(): int
    {
        return config()->integer('page_cache.static.max_megabytes') * 1024 * 1024;
    }

    /** La cartella e il suo `.htaccess`, che vieta di eseguire qualunque cosa ci finisca. */
    private function prepareRoot(): void
    {
        $root = $this->root();

        if (! is_dir($root)) {
            @mkdir($root, 0o755, true);
        }

        if (! is_file($root.'/.htaccess')) {
            BuildHtaccess::write($root);
        }
    }

    private function trash(string $path): void
    {
        $trash = $this->root().'/'.self::TRASH;

        if (! is_dir($trash)) {
            @mkdir($trash, 0o755, true);
        }

        @rename($path, $trash.'/'.bin2hex(random_bytes(8)));
    }

    /** @return iterable<SplFileInfo> */
    private function files(): iterable
    {
        $root = $this->root();
        $iterator = new RecursiveIteratorIterator(
            new RecursiveDirectoryIterator($root, FilesystemIterator::SKIP_DOTS),
        );

        foreach ($iterator as $file) {
            if (! $file instanceof SplFileInfo || ! $file->isFile()) {
                continue;
            }

            $relative = substr($file->getPathname(), strlen($root) + 1);

            if ($relative === '.htaccess' || str_starts_with($relative, self::TRASH.'/')) {
                continue;
            }

            yield $file;
        }
    }

    private function deleteTree(string $path): void
    {
        if (! file_exists($path) && ! is_link($path)) {
            return;
        }

        if (is_file($path) || is_link($path)) {
            @unlink($path);

            return;
        }

        $iterator = new RecursiveIteratorIterator(
            new RecursiveDirectoryIterator($path, FilesystemIterator::SKIP_DOTS),
            RecursiveIteratorIterator::CHILD_FIRST,
        );

        foreach ($iterator as $item) {
            if (! $item instanceof SplFileInfo) {
                continue;
            }

            $item->isDir() && ! $item->isLink() ? @rmdir($item->getPathname()) : @unlink($item->getPathname());
        }

        @rmdir($path);
    }

    private function removeEmptyDirectories(string $root): void
    {
        $iterator = new RecursiveIteratorIterator(
            new RecursiveDirectoryIterator($root, FilesystemIterator::SKIP_DOTS),
            RecursiveIteratorIterator::CHILD_FIRST,
        );

        foreach ($iterator as $item) {
            if ($item instanceof SplFileInfo && $item->isDir() && ! $item->isLink()) {
                @rmdir($item->getPathname());
            }
        }
    }
}
