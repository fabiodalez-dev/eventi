<?php

declare(strict_types=1);

use App\Models\User;
use Faker\Generator;
use Tests\Support\FakerSeed;
use Tests\TestCase;

/*
 * I dati casuali dei test nascono da un seme che dipende solo dal nome del
 * test (voce 15 delle migliorie del 2/12): due esecuzioni dello stesso test
 * hanno gli stessi dati, e un test fallito dice come rifarlo.
 *
 * Sta fra i test Unit perché avvia l'applicazione ma non tocca il database.
 */
uses(TestCase::class);

/**
 * Quello che una factory e `fake()` producono ripartendo dal seme di un test.
 *
 * Fra un test e l'altro l'applicazione rinasce e con lei la memoria dei valori
 * `unique()` di Faker; qui, dentro un test solo, la si azzera a mano: senza,
 * la seconda volta Faker scarterebbe l'indirizzo già uscito la prima.
 *
 * @return array<int, mixed>
 */
function datiCasualiDiProva(string $test): array
{
    FakerSeed::apply($test);
    app(Generator::class)->unique(true);
    fake()->unique(true);
    fake('it_IT')->unique(true);

    return [
        User::factory()->make()->only(['name', 'email']),
        fake()->sentence(),
        fake('it_IT')->city(),
        mt_rand(),
    ];
}

it('semina il generatore con il nome del test prima di prepararlo', function (): void {
    expect(FakerSeed::currentTest())->toBe(static::class.'::'.$this->nameWithDataSet())
        ->and(FakerSeed::currentSeed())->toBe(FakerSeed::for(static::class.'::'.$this->nameWithDataSet()));
});

it('dà gli stessi dati di factory e di fake() ogni volta che si riparte dallo stesso seme', function (): void {
    $prima = datiCasualiDiProva('un test qualunque');
    $altro = datiCasualiDiProva('un altro test');

    expect(datiCasualiDiProva('un test qualunque'))->toBe($prima)
        ->and($altro)->not->toBe($prima);
});

it('tiene in vita i generatori di fake(), che distrutti riseminerebbero a caso', function (): void {
    /* Un'applicazione crea il suo generatore, poi non serve più e PHP la
       raccoglie: il distruttore di `Faker\Generator` chiama `mt_srand()` senza
       seme, e da lì in poi i numeri non sarebbero più quelli del seme. Due
       giri uguali devono dare gli stessi numeri (l'avvio dell'applicazione ne
       consuma alcuni, sempre gli stessi). */
    $giro = function (): array {
        fake('fr_FR')->name();
        FakerSeed::apply('prova');
        $primo = mt_rand();

        $this->refreshApplication();
        gc_collect_cycles();

        return [$primo, mt_rand(), fake('fr_FR')->name()];
    };

    expect($giro())->toBe($giro());
});

it('dà a ogni applicazione gli stessi generatori di fake(), con la memoria di unique() azzerata', function (): void {
    $generatore = fake('fr_FR');
    $predefinito = fake();
    $generatore->unique()->randomElement(['solo']);

    $this->refreshApplication();

    expect(fake('fr_FR'))->toBe($generatore)
        ->and(fake())->toBe($predefinito)
        ->and(fake('fr_FR')->unique()->randomElement(['solo']))->toBe('solo');
});

it('ricava il seme dal nome del test e dalla base, e da nient altro', function (): void {
    expect(FakerSeed::for('A', 0))->toBe(FakerSeed::for('A', 0))
        ->and(FakerSeed::for('A', 0))->not->toBe(FakerSeed::for('B', 0))
        ->and(FakerSeed::for('A', 0))->not->toBe(FakerSeed::for('A', 7));
});

it('legge la base dalla variabile d ambiente: assente è fissa, un numero è quello, random è nuova', function (): void {
    expect(FakerSeed::resolveBase(false))->toBe(0)
        ->and(FakerSeed::resolveBase(''))->toBe(0)
        ->and(FakerSeed::resolveBase(' 12345 '))->toBe(12345)
        // Il giro notturno passa il numero dell'esecuzione di GitHub, undici cifre.
        ->and(FakerSeed::resolveBase('46859538444'))->toBe(46859538444)
        ->and(FakerSeed::resolveBase('random'))->toBeGreaterThan(0);

    expect(fn () => FakerSeed::resolveBase('casuale'))->toThrow(InvalidArgumentException::class);
});

it('dice con che seme ha girato un test e come rifarlo con gli stessi dati', function (): void {
    expect(FakerSeed::hint('tests/Feature/EsempioTest.php', 'vende l ultimo posto', base: 0, seed: 42))
        ->toContain('seme 42')
        ->toContain("vendor/bin/pest 'tests/Feature/EsempioTest.php' --filter='vende l ultimo posto'")
        ->not->toContain(FakerSeed::ENV);

    expect(FakerSeed::hint('tests/Feature/EsempioTest.php', 'vende l ultimo posto', base: 987, seed: 42))
        ->toContain('base 987')
        ->toContain("TEST_FAKER_SEED=987 vendor/bin/pest 'tests/Feature/EsempioTest.php'");
});

it('ripete le righe dei test falliti nel file indicato, per quando Pest gira in parallelo', function (): void {
    $precedente = getenv(FakerSeed::LOG_ENV);
    $file = sys_get_temp_dir().'/semi-'.bin2hex(random_bytes(6)).'.txt';

    try {
        putenv(FakerSeed::LOG_ENV);
        FakerSeed::log("senza file non scrive niente\n");
        expect(file_exists($file))->toBeFalse();

        putenv(FakerSeed::LOG_ENV.'='.$file);
        FakerSeed::log("primo test fallito\n");
        FakerSeed::log("secondo test fallito\n");

        expect(file_get_contents($file))->toBe("primo test fallito\nsecondo test fallito\n");
    } finally {
        $precedente === false ? putenv(FakerSeed::LOG_ENV) : putenv(FakerSeed::LOG_ENV.'='.$precedente);
        if (file_exists($file)) {
            unlink($file);
        }
    }
});
