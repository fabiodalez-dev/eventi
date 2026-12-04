<?php

declare(strict_types=1);

namespace App\Console\Commands;

use App\Services\Cache\FrontendCacheConfiguration;
use App\Services\Cache\StaticPages;
use Illuminate\Console\Command;

/**
 * La manutenzione delle pagine statiche (issue #160).
 *
 * Senza opzioni pota: generazioni cambiate (giorno nuovo, rilascio, revisione
 * della cache), cestino, copie più vecchie del TTL della cache di pagina,
 * tetto alla dimensione totale. Lo scheduler lo lancia ogni minuto finché le
 * copie sono accese o la cartella esiste ancora. A copie spente svuota tutto.
 *
 * `--purge` toglie subito ogni copia: è il comando da dare se le regole del
 * web server si comportano in modo inatteso, insieme a `PAGE_CACHE_STATIC=false`.
 */
final class StaticPageCacheCommand extends Command
{
    protected $signature = 'page-cache:static {--purge : Toglie subito tutte le copie statiche}';

    protected $description = 'Pota (o svuota) le copie statiche delle pagine pubbliche';

    public function handle(StaticPages $pages, FrontendCacheConfiguration $configuration): int
    {
        $configuration->apply();

        if ($this->option('purge')) {
            $pages->purge();
        }

        $result = $pages->prune();

        $this->info(sprintf(
            'Copie statiche %s: %d file, %.1f MB su %d MB, %d tolti.',
            StaticPages::active() ? 'accese' : 'spente',
            $result['files'],
            $result['bytes'] / 1048576,
            config()->integer('page_cache.static.max_megabytes'),
            $result['removed'],
        ));

        return self::SUCCESS;
    }
}
