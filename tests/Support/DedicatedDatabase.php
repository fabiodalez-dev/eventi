<?php

declare(strict_types=1);

/*
 * Le prove di `tests/Concurrency` e `tests/Integration` non stanno nella
 * transazione per test del resto della suite: lanciano processi veri, ognuno
 * con la sua connessione, oppure cambiano lo schema (su MariaDB il DDL non si
 * annulla). Per questo girano fuori dalle suite di `phpunit.xml`, su un
 * database dedicato che possono svuotare e ricreare:
 *
 *     DB_DATABASE=eventi_test_concorrenza vendor/bin/pest tests/Concurrency tests/Integration
 */

/**
 * Il database della connessione predefinita, dopo aver controllato che sia uno
 * dedicato (`eventi_test_<qualcosa>`) e non quello condiviso della suite.
 */
function dedicatedTestDatabase(): string
{
    $database = (string) config('database.connections.'.config('database.default').'.database');

    if (preg_match('/\Aeventi_test_\w+\z/', $database) !== 1) {
        throw new RuntimeException("Le prove di concorrenza e di migrazione vogliono un database dedicato (eventi_test_<nome>), non «{$database}»: svuotano le tabelle e ricreano lo schema.");
    }

    return $database;
}

/**
 * L'ambiente dei processi lanciati da una prova di concorrenza: la stessa
 * connessione e lo stesso database del processo che li lancia, qualunque sia
 * il motore (`mariadb` in locale e in CI).
 *
 * @return array<string, string>
 */
function concurrencyWorkerEnvironment(): array
{
    $name = (string) config('database.default');
    /** @var array<string, mixed> $connection */
    $connection = config('database.connections.'.$name);

    return [
        'APP_ENV' => 'testing',
        'DB_CONNECTION' => $name,
        'DB_HOST' => (string) $connection['host'],
        'DB_PORT' => (string) $connection['port'],
        'DB_DATABASE' => dedicatedTestDatabase(),
        'DB_USERNAME' => (string) $connection['username'],
        'DB_PASSWORD' => (string) ($connection['password'] ?? ''),
        'DB_URL' => '',
        'CACHE_STORE' => 'array',
        'SESSION_DRIVER' => 'array',
        'QUEUE_CONNECTION' => 'sync',
        'MAIL_MAILER' => 'array',
        'PAGE_CACHE_ENABLED' => 'false',
        'TELESCOPE_ENABLED' => 'false',
    ];
}

/**
 * Porta lo schema a com'era quando l'ultima migrazione eseguita era quella
 * indicata (compresa, oppure esclusa con `$inclusive = false`), comprese le
 * migrazioni registrate dai pacchetti. Serve alle prove di una migrazione che
 * non è più l'ultima: «indietro di N passi» da uno schema completo
 * annullerebbe le migrazioni arrivate dopo, non quella sotto prova.
 */
function migrateSchemaTo(string $migration, bool $inclusive = true, bool $fresh = true): void
{
    dedicatedTestDatabase();

    $migrator = app('migrator');
    $files = array_filter(
        $migrator->getMigrationFiles([database_path('migrations'), ...$migrator->paths()]),
        fn (string $name): bool => $inclusive ? strcmp($name, $migration) <= 0 : strcmp($name, $migration) < 0,
        ARRAY_FILTER_USE_KEY,
    );

    if ($fresh) {
        test()->artisan('db:wipe', ['--force' => true])->assertSuccessful();
    }

    test()->artisan('migrate', ['--path' => array_values($files), '--realpath' => true, '--force' => true])->assertSuccessful();
}
