<?php

declare(strict_types=1);

namespace Tests\Support;

use Closure;
use Dotenv\Repository\Adapter\ArrayAdapter;
use Dotenv\Repository\Adapter\EnvConstAdapter;
use Dotenv\Repository\Adapter\PutenvAdapter;
use Dotenv\Repository\Adapter\ServerConstAdapter;
use Dotenv\Repository\RepositoryBuilder;
use Dotenv\Repository\RepositoryInterface;
use Illuminate\Support\Env;
use ReflectionProperty;

/**
 * Variabili d'ambiente decise dal test, per la durata di una funzione.
 *
 * **Perché non basta scriverle.** Il repository di `env()` è immutabile: non
 * sovrascrive una variabile che il processo ha già ricevuto dall'esterno. Una
 * variabile caricata da `.env` invece la sovrascrive, perché il repository se
 * la ricorda come propria. Quindi lo stesso test passava con Pest in serie
 * (la variabile arrivava da `.env`) e falliva con `--parallel`, dove i
 * processi di ParaTest la ereditano dall'ambiente; e scrivere in `$_ENV` o con
 * `putenv` non serve a niente, perché `env()` legge prima `$_SERVER`.
 *
 * Qui il repository si sostituisce con uno che legge prima i valori del test
 * e poi l'ambiente vero, e alla fine si rimette quello di prima. Così il test
 * verifica che la configurazione legga davvero la variabile, comunque sia
 * stato avviato il processo.
 */
final class TemporaryEnvironment
{
    /**
     * @template T
     *
     * @param  array<string, string>  $values
     * @param  Closure(): T  $callback
     * @return T
     */
    public static function with(array $values, Closure $callback): mixed
    {
        $property = new ReflectionProperty(Env::class, 'repository');
        $previous = $property->getValue();

        $repository = RepositoryBuilder::createWithNoAdapters()
            ->addAdapter(ArrayAdapter::class)
            ->addReader(ServerConstAdapter::class)
            ->addReader(EnvConstAdapter::class)
            ->addReader(PutenvAdapter::class)
            ->make();

        foreach ($values as $name => $value) {
            $repository->set($name, $value);
        }

        $property->setValue(null, $repository);

        try {
            return $callback();
        } finally {
            $property->setValue(null, $previous instanceof RepositoryInterface ? $previous : null);
        }
    }
}
