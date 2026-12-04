<?php

declare(strict_types=1);

use App\Services\Media\BlurhashEncoder;
use App\Services\Media\ImageSanitizer;
use App\Services\Media\OpenGraphImage;
use Illuminate\Filesystem\Filesystem;
use Illuminate\Support\Facades\Storage;
use Tests\Support\ImageFixtures;

/*
 * I file di lavoro delle immagini non restano nella cartella temporanea.
 *
 * `tempnam()` non dà solo un nome: crea il file. Blurhash e anteprima social
 * lavoravano su un secondo file, con l'estensione aggiunta, e alla fine
 * cancellavano solo quello: il primo restava, uno per ogni immagine elaborata.
 *
 * Ogni test usa una cartella sua, così «vuota alla fine» non dipende da chi
 * altro sta scrivendo nella cartella temporanea di sistema.
 */
beforeEach(function (): void {
    $this->cartella = sys_get_temp_dir().'/eventi-tmp-test-'.bin2hex(random_bytes(8));
    mkdir($this->cartella.'/lavoro', 0700, true);
    $this->lavoro = $this->cartella.'/lavoro';
    $this->rimasti = fn (): array => array_values(array_diff(scandir($this->lavoro), ['.', '..']));
});

afterEach(function (): void {
    (new Filesystem)->deleteDirectory($this->cartella);
});

it('il blurhash non lascia file nella cartella temporanea', function (): void {
    $immagine = $this->cartella.'/locandina.jpg';
    file_put_contents($immagine, ImageFixtures::jpeg(600, 800));

    $blurhash = (new BlurhashEncoder($this->lavoro))->encode($immagine);

    expect($blurhash)->toBeString()->not->toBeEmpty()
        ->and(($this->rimasti)())->toBe([]);
});

it('non ne lascia nemmeno quando l immagine non si legge', function (): void {
    $rotta = $this->cartella.'/rotta.jpg';
    file_put_contents($rotta, 'non sono un immagine');

    expect((new BlurhashEncoder($this->lavoro))->encode($rotta))->toBeNull()
        ->and(($this->rimasti)())->toBe([]);
});

it('l anteprima social non lascia file nella cartella temporanea', function (): void {
    Storage::fake('public');
    config()->set('media.open_graph.enabled', true);

    $event = occurrenceAtLocal(testCity(), testCategory(), '2026-09-12 21:30')->event;

    $percorso = (new OpenGraphImage(app(ImageSanitizer::class), $this->lavoro))->render($event);

    expect($percorso)->not->toBeNull()
        ->and(Storage::disk('public')->exists($percorso))->toBeTrue()
        ->and(($this->rimasti)())->toBe([]);
});
