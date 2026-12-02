<?php

namespace Tests;

use Illuminate\Foundation\Testing\TestCase as BaseTestCase;
use Tests\Support\FakerSeed;

abstract class TestCase extends BaseTestCase
{
    /**
     * Il seme dei dati casuali si fissa prima di tutto il resto: anche i
     * seeder e le factory usate durante la preparazione pescano dalla stessa
     * sequenza, che dipende solo dal nome del test (vedi `FakerSeed`).
     */
    protected function setUp(): void
    {
        FakerSeed::apply(static::class.'::'.$this->nameWithDataSet());

        parent::setUp();
    }

    /**
     * Un test fallito dice con che seme ha girato e come rifarlo con gli
     * stessi dati. Su `STDERR`, perché l'uscita standard di un test è
     * catturata da PHPUnit.
     */
    protected function tearDown(): void
    {
        if ($this->status()->isFailure() || $this->status()->isError()) {
            fwrite(STDERR, FakerSeed::hint($this->seedHintFile(), $this->seedHintDescription()));
        }

        parent::tearDown();
    }

    public function createApplication()
    {
        $app = parent::createApplication();
        FakerSeed::keepGenerators($app);
        $connection = config('database.default');
        $database = (string) config("database.connections.{$connection}.database");
        if (! $app->environment('testing') || ! preg_match('/(?:^|_)test(?:_|$)/', $database)) {
            throw new \RuntimeException('Tests require APP_ENV=testing and a dedicated database with a test name. Refusing to touch application data.');
        }

        return $app;
    }

    /** Il file del test, relativo alla radice del progetto quando ci sta dentro. */
    private function seedHintFile(): string
    {
        /* Le classi che Pest genera per i file a funzioni portano il percorso
           in `$__filename`; una classe scritta a mano ha il suo file. */
        $file = property_exists(static::class, '__filename')
            ? (string) static::$__filename
            : (string) (new \ReflectionClass(static::class))->getFileName();
        $root = dirname(__DIR__).DIRECTORY_SEPARATOR;

        return str_starts_with($file, $root) ? substr($file, strlen($root)) : $file;
    }

    private function seedHintDescription(): string
    {
        return method_exists($this, 'getPrintableTestCaseMethodName')
            ? html_entity_decode((string) $this->getPrintableTestCaseMethodName())
            : $this->nameWithDataSet();
    }
}
