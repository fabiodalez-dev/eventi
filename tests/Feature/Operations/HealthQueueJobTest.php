<?php

declare(strict_types=1);

use Spatie\Health\Checks\Checks\QueueCheck;
use Spatie\Health\Facades\Health;
use Spatie\Health\Jobs\HealthQueueJob;

/*
 * `HealthQueueJob` mette in coda il controllo della coda così come è
 * registrato, condizioni comprese. Con `unless(closure)` di Spatie la closure
 * del pacchetto (un ternario) non si deserializzava più: in produzione il
 * lavoro falliva a ogni minuto e il controllo della coda restava rosso.
 * Qui il lavoro fa lo stesso giro della coda vera: serializzato e riletto.
 */
it('il lavoro del controllo della coda si serializza e si rilegge', function (): void {
    $queueCheck = collect(Health::registeredChecks())->whereInstanceOf(QueueCheck::class)->first();
    if (! $queueCheck instanceof QueueCheck) {
        throw new RuntimeException('Il controllo della coda non è registrato.');
    }

    $job = unserialize(serialize((new HealthQueueJob($queueCheck))->onQueue('default')));

    expect($job)->toBeInstanceOf(HealthQueueJob::class);
    $job->handle();
});

it('i controlli che a sito chiuso tacciono non portano closure da serializzare', function (): void {
    foreach (Health::registeredChecks() as $check) {
        expect(fn () => unserialize(serialize($check)))->not->toThrow(Throwable::class);
    }
});
