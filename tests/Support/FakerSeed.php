<?php

declare(strict_types=1);

namespace Tests\Support;

use Faker\Generator;
use Illuminate\Foundation\Application;
use InvalidArgumentException;

/**
 * Il seme dei dati casuali di ogni test.
 *
 * Le factory prendono Faker dal contenitore (un'istanza per lingua, tenuta dal
 * `DatabaseServiceProvider` per tutto il processo), `fake()` ne tiene un'altra
 * per applicazione: tutte e due pescano dal generatore globale di PHP, quello
 * di `mt_rand()`, che è anche quello di `shuffle()`, `array_rand()` e `rand()`.
 * Seminare quello, una volta per test, fissa i dati di entrambe.
 *
 * Senza seme ogni esecuzione ha dati diversi: due nomi uguali usciti per caso
 * hanno già fermato due rilasci, e il test rifatto passava. Con un seme che
 * dipende solo dal nome del test, lo stesso test ha sempre gli stessi dati:
 * una collisione o esiste sempre, e si corregge, o non esiste mai.
 *
 * `TEST_FAKER_SEED` cambia la base da cui nasce il seme di ogni test:
 *
 * - assente: base 0, dati sempre uguali (PR, main, locale);
 * - un numero: quella base, per rifare un'esecuzione che ne ha usata una;
 * - `random`: una base nuova per processo. Il giro notturno ne passa una sua,
 *   numerica, per tutti i processi, e la stampa.
 *
 * `Str::random()`, gli UUID e `random_int()` usano il generatore sicuro del
 * sistema e restano casuali: non sono dati di Faker.
 *
 * Un test fallito scrive su `STDERR` il suo seme e il comando per rifarlo. Con
 * Pest in parallelo l'uscita dei processi non arriva a chi guarda: se
 * `TEST_FAKER_SEED_LOG` indica un file, le stesse righe finiscono anche lì, e
 * la CI lo stampa quando uno shard fallisce.
 *
 * **Perché i generatori di `fake()` si tengono in vita.** `Faker\Generator`
 * ha un distruttore che risemina il generatore globale a caso (`mt_srand()`
 * senza argomenti). `fake()` ne crea uno per applicazione, cioè uno per test:
 * quello del test precedente viene distrutto quando PHP raccoglie la vecchia
 * applicazione, in un momento qualunque del test successivo, e da lì in poi i
 * dati tornano casuali. Per questo ogni applicazione di test riceve gli
 * stessi generatori, uno per lingua per tutto il processo, come Laravel fa
 * già con quello delle factory: nessuno viene distrutto prima della fine.
 */
final class FakerSeed
{
    public const string ENV = 'TEST_FAKER_SEED';

    /** Il file in cui si ripetono le righe dei test falliti, se indicato. */
    public const string LOG_ENV = 'TEST_FAKER_SEED_LOG';

    private static ?int $base = null;

    private static ?string $test = null;

    private static int $seed = 0;

    /** @var array<string, Generator> i generatori di `fake()`, per chiave del contenitore */
    private static array $generators = [];

    public static function base(): int
    {
        return self::$base ??= self::resolveBase(getenv(self::ENV));
    }

    /**
     * La base indicata dalla variabile d'ambiente. Un valore che non è né un
     * numero né `random` ferma la suite: un refuso non deve diventare, in
     * silenzio, un'esecuzione a dati fissi.
     */
    public static function resolveBase(string|false $value): int
    {
        $value = $value === false ? '' : trim($value);

        if ($value === '') {
            return 0;
        }

        if ($value === 'random') {
            return random_int(1, 2_147_483_647);
        }

        if (preg_match('/\A\d{1,18}\z/', $value) !== 1) {
            throw new InvalidArgumentException(self::ENV.' accetta un numero intero oppure «random», non «'.$value.'».');
        }

        return (int) $value;
    }

    /** Il seme di un test: dipende soltanto dalla base e dal nome del test. */
    public static function for(string $test, ?int $base = null): int
    {
        return crc32(($base ?? self::base()).'|'.$test);
    }

    /** Semina il generatore globale per il test indicato. */
    public static function apply(string $test): int
    {
        self::$test = $test;
        self::$seed = self::for($test);

        mt_srand(self::$seed);

        return self::$seed;
    }

    /**
     * Dà all'applicazione di un test i generatori di `fake()` già creati nel
     * processo, e tiene quelli che creerà (vedi la nota in testa alla classe).
     */
    public static function keepGenerators(Application $app): void
    {
        foreach (self::$generators as $abstract => $generator) {
            /* Come fa Laravel con il generatore delle factory: la memoria
               dei valori `unique()` non passa da un test all'altro. */
            $generator->unique(true);
            $app->instance($abstract, $generator);
        }

        $app->resolving(Generator::class, static function (Generator $generator, Application $app): void {
            /* `fake()` registra il suo generatore come `Faker\Generator:<lingua>`:
               la chiave serve per ridarlo alla prossima applicazione. */
            foreach (array_keys($app->getBindings()) as $abstract) {
                if (str_starts_with($abstract, Generator::class.':') && ! isset(self::$generators[$abstract])
                    && $app->resolved($abstract) && $app->make($abstract) === $generator) {
                    self::$generators[$abstract] = $generator;
                }
            }
        });
    }

    public static function currentTest(): ?string
    {
        return self::$test;
    }

    public static function currentSeed(): int
    {
        return self::$seed;
    }

    /**
     * Fa sapere con che seme ha girato un test fallito: su `STDERR`, perché
     * l'uscita standard di un test è catturata da PHPUnit, e nel file di
     * `TEST_FAKER_SEED_LOG` quando è indicato.
     */
    public static function report(string $hint): void
    {
        fwrite(STDERR, $hint);

        self::log($hint);
    }

    /** Aggiunge le righe al file di `TEST_FAKER_SEED_LOG`, se è indicato. */
    public static function log(string $hint): void
    {
        $log = getenv(self::LOG_ENV);

        if (is_string($log) && $log !== '') {
            file_put_contents($log, $hint, FILE_APPEND | LOCK_EX);
        }
    }

    /**
     * Le due righe di un test fallito: con che seme ha girato e il comando
     * che lo rifà con gli stessi dati.
     */
    public static function hint(string $file, string $description, ?int $base = null, ?int $seed = null): string
    {
        $base ??= self::base();
        $seed ??= self::$seed;
        $prefix = $base === 0 ? '' : self::ENV.'='.$base.' ';

        return PHP_EOL.'  Dati casuali di «'.$description.'»: seme '.$seed.($base === 0 ? ' (base fissa)' : ', base '.$base).'.'
            .PHP_EOL.'  Per rifarlo con gli stessi dati: '.$prefix.'vendor/bin/pest '.escapeshellarg($file).' --filter='.escapeshellarg($description).PHP_EOL;
    }
}
