<?php

declare(strict_types=1);

use App\Enums\UserRole;
use App\Models\Category;
use App\Models\City;
use App\Models\Event;
use App\Models\Organizer;
use App\Models\Page;
use App\Models\Tag;
use App\Models\User;
use App\Models\Venue;
use Database\Seeders\RolesAndPermissionsSeeder;

/**
 * Gli slug sono indirizzi pubblici già indicizzati e stampati sui QR: un
 * aggiornamento di `spatie/laravel-sluggable` non deve cambiare né come
 * nascono né quando si muovono, né come le rotte li ritrovano. Questi test
 * fissano il comportamento della 4.0.3 e girano uguali sulla 6.
 */
describe('come nasce uno slug', function (): void {
    it('toglie accenti, apostrofi e simboli come sempre', function (): void {
        $city = testCity();

        $event = Event::factory()->create(['city_id' => $city->id, 'title' => "Caffè & Jazz all'Università — 2ª serata"]);
        $venue = Venue::factory()->create(['city_id' => $city->id, 'name' => 'Teatro dell’Opera «Verdi»']);
        $category = Category::factory()->create(['name' => 'Città e Società']);

        expect($event->slug)->toBe('caffe-jazz-alluniversita-2a-serata')
            ->and($venue->slug)->toBe('teatro-dellopera-verdi')
            ->and($category->slug)->toBe('citta-e-societa');
    });

    it('aggiunge il suffisso numerico ai doppioni e tiene gli eventi unici per città', function (): void {
        $padova = testCity();
        $verona = City::factory()->create(['name' => 'Verona', 'slug' => 'verona']);

        $primo = Event::factory()->create(['city_id' => $padova->id, 'title' => 'Mercatino di Natale']);
        $secondo = Event::factory()->create(['city_id' => $padova->id, 'title' => 'Mercatino di Natale']);
        $terzo = Event::factory()->create(['city_id' => $padova->id, 'title' => 'Mercatino di Natale']);
        $altrove = Event::factory()->create(['city_id' => $verona->id, 'title' => 'Mercatino di Natale']);

        $locale = Venue::factory()->create(['city_id' => $padova->id, 'name' => 'Circolo Arci']);
        $doppio = Venue::factory()->create(['city_id' => $verona->id, 'name' => 'Circolo Arci']);

        expect([$primo->slug, $secondo->slug, $terzo->slug, $altrove->slug])
            ->toBe(['mercatino-di-natale', 'mercatino-di-natale-1', 'mercatino-di-natale-2', 'mercatino-di-natale'])
            ->and([$locale->slug, $doppio->slug])->toBe(['circolo-arci', 'circolo-arci-1']);
    });
    /*
     * L'unica differenza della 6.0.1: un suffisso con lo zero davanti
     * («-01», che il pacchetto non genera mai ma si può scrivere a mano) non
     * conta più come «-1». Prima il nuovo doppione saltava a «-2». Gli slug
     * già salvati non cambiano.
     */
    it('non confonde un suffisso scritto a mano con lo zero davanti', function (): void {
        $city = testCity();
        Event::factory()->create(['city_id' => $city->id, 'title' => 'Festa di quartiere']);
        Event::factory()->create(['city_id' => $city->id, 'title' => 'Festa di quartiere', 'slug' => 'festa-di-quartiere-01']);

        $nuovo = Event::factory()->create(['city_id' => $city->id, 'title' => 'Festa di quartiere']);

        expect($nuovo->slug)->toBe('festa-di-quartiere-1');
    });
});

describe('quando uno slug si muove', function (): void {
    it('resta fermo su eventi, organizzatori e pagine quando cambia il titolo', function (): void {
        $city = testCity();
        $event = Event::factory()->create(['city_id' => $city->id, 'title' => 'Sagra del baccalà']);
        $organizer = Organizer::query()->create(['city_id' => $city->id, 'name' => 'Pro Loco Centro', 'is_active' => true]);
        $page = Page::factory()->create(['title' => 'Chi siamo']);

        $event->update(['title' => 'Sagra del baccalà alla vicentina']);
        $organizer->update(['name' => 'Pro Loco del Centro storico']);
        $page->update(['title' => 'Chi siamo e cosa facciamo']);

        expect($event->fresh()->slug)->toBe('sagra-del-baccala')
            ->and($organizer->fresh()->slug)->toBe('pro-loco-centro')
            ->and($page->fresh()->slug)->toBe('chi-siamo');
    });

    it('segue il nome di locali, categorie, tag e città, come prima', function (): void {
        $city = City::factory()->create(['name' => 'Vicenza']);
        $venue = Venue::factory()->create(['city_id' => $city->id, 'name' => 'Bar Centrale']);
        $category = Category::factory()->create(['name' => 'Teatro']);
        $tag = Tag::factory()->create(['name' => 'all’aperto']);

        $city->update(['name' => 'Vicenza Berica']);
        $venue->update(['name' => 'Bar Centrale Nuovo']);
        $category->update(['name' => 'Teatro e danza']);
        $tag->update(['name' => 'all’aperto d’estate']);

        expect($city->fresh()->slug)->toBe('vicenza-berica')
            ->and($venue->fresh()->slug)->toBe('bar-centrale-nuovo')
            ->and($category->fresh()->slug)->toBe('teatro-e-danza')
            ->and($tag->fresh()->slug)->toBe('allaperto-destate');
    });
});

describe('come le rotte ritrovano uno slug', function (): void {
    it('risolve per slug categorie, tag e locali nelle rotte pubbliche', function (): void {
        $city = testCity();
        $category = testCategory(['name' => 'Concerti all’aperto']);
        $tag = Tag::factory()->create(['name' => 'jazz', 'is_approved' => true]);
        $venue = Venue::factory()->approved()->create(['city_id' => $city->id, 'name' => 'Parco della Musica']);

        $this->get('/eventi/categoria/'.$category->slug)->assertOk();
        $this->get('/eventi/tag/'.$tag->slug)->assertOk();
        $this->get('/locali/'.$venue->slug.'/rivendica')->assertOk();
        $this->get('/eventi/categoria/'.$category->slug.'-x')->assertNotFound();
    });

    it('apre la scheda di un evento nel pannello dallo slug', function (): void {
        (new RolesAndPermissionsSeeder)->run();
        $city = testCity();
        $admin = User::factory()->create();
        $admin->assignRole(UserRole::Admin->value);
        $event = Event::factory()->published()->create(['city_id' => $city->id, 'title' => 'Notte bianca']);

        $this->actingAs($admin)->get('/admin')->assertOk();
        $this->get('/admin/events/'.$event->slug)->assertOk();
        $this->get('/admin/events/'.$event->slug.'/edit')->assertOk();
        $this->get('/admin/events/notte-nera')->assertNotFound();
    });
});
