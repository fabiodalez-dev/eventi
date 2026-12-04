<?php

declare(strict_types=1);

namespace App\Support;

use App\Models\City;
use App\Services\Cache\StaticPages;
use Illuminate\Cache\Lock;
use Illuminate\Contracts\Cache\LockTimeoutException;
use Illuminate\Support\Facades\Cache;
use Illuminate\Support\Facades\DB;
use Throwable;

/**
 * Il numero di versione del programma di una città: **il solo segnale di
 * invalidazione** di tutte le cache di §12.3.
 *
 * §12.3 chiede che tre cose diverse — lo scheletro delle pagine, i conteggi
 * del calendario, la mappa del sito — siano «invalidate alla pubblicazione di
 * un evento». Tenere tre elenchi di chiavi da cancellare significa dimenticarne
 * uno: quale mese tocchi un evento con ricorrenza annuale, quali liste filtrate
 * lo contengano, in quale pagina della mappa finisca sono domande che non hanno
 * una risposta economica.
 *
 * Qui la risposta è un'altra: la chiave di ogni cache porta dentro questo
 * numero. Cambiarlo rende irraggiungibili in un colpo solo tutte le voci della
 * città, e quelle vecchie scadono da sole. Costa **una** scrittura per
 * salvataggio.
 *
 * Cache-aside con chiave versionata, non cancellazione: è ciò che permette a
 * `file` di comportarsi come `redis` senza `tags()`, che il driver `file` non
 * supporta (D5).
 */
final class ContentVersion
{
    /** Quanto dura al più il lock di una scrittura: un processo ucciso non ferma le successive oltre questo. */
    private const LOCK_SECONDS = 5;

    /** Quanto si aspetta il lock prima di scrivere comunque. */
    private const WAIT_SECONDS = 2;

    public static function bumpTaxonomies(): void
    {
        Cache::forget('tassonomie:categorie');
        Cache::forget('tassonomie:tag');
        foreach (City::query()->pluck('id') as $id) {
            self::bump((int) $id);
        }
    }

    /**
     * Il numero corrente. Zero è un valore legittimo: significa che da questa
     * città non è ancora stato pubblicato niente da quando la cache è viva.
     */
    public static function for(City|int $city): int
    {
        $version = Cache::get(self::key(self::id($city)), 0);

        return is_numeric($version) ? (int) $version : 0;
    }

    /**
     * Fa invecchiare tutto ciò che riguarda una città. La chiamano gli
     * observer di `Event` e di `EventOccurrence`: sono il punto attraversato
     * da ogni salvataggio, comunque sia avvenuto — pannello, import o comando.
     *
     * **Dopo il commit, mai prima.** Un observer gira dentro la transazione
     * di chi salva: con il numero cambiato subito, una pagina richiesta in
     * quell'istante si ridisegna con i dati di prima, finisce in cache sotto
     * il numero nuovo e ci resta per mezz'ora; e una transazione annullata
     * lascia comunque il numero cambiato, cioè la cache di tutta la città
     * buttata per una modifica che non c'è stata. `DB::afterCommit` fuori da
     * una transazione esegue subito, quindi chi salva senza transazione non
     * vede differenze.
     *
     * Non la chiamano le azioni di chi usa il sito (salvare una data,
     * commentare, reagire): il numero è di tutta la città, e un clic non deve
     * rendere irraggiungibili home, elenchi e categorie per tutti.
     */
    public static function bump(City|int $city): void
    {
        $id = self::id($city);

        DB::afterCommit(static fn () => self::increment($id));
    }

    /**
     * Legge e riscrive il numero **sotto un lock**. `Cache::increment` sul
     * driver `file` (quello di produzione) legge e riscrive in due passi come
     * faceva questo metodo: due salvataggi vicini potevano scrivere lo stesso
     * numero, e uno partito prima e arrivato dopo poteva riportarlo indietro,
     * cioè rimettere in circolo pagine già invecchiate. Il lock di Laravel
     * regge con `file`, `array`, `database` e `redis`.
     *
     * Se il lock non arriva in due secondi (un processo ucciso lo tiene al
     * più cinque) il numero si cambia lo stesso: un'invalidazione persa
     * lascia in giro pagine vecchie, mentre una scritta senza lock è, per
     * quella volta sola, il comportamento di prima.
     */
    private static function increment(int $id): void
    {
        $write = static function () use ($id): void {
            Cache::forever(self::key($id), self::for($id) + 1);
        };

        $lock = Cache::lock(self::key($id).':lock', self::LOCK_SECONDS);

        // La scrittura dura un istante: chi trova il lock preso riprova dopo venti millisecondi, non dopo i 250 predefiniti.
        if ($lock instanceof Lock) {
            $lock->betweenBlockedAttemptsSleepFor(20);
        }

        try {
            $lock->block(self::WAIT_SECONDS, $write);
        } catch (LockTimeoutException) {
            $write();
        }

        /* Le copie statiche (issue #160) non hanno una chiave che il numero
           possa rendere irraggiungibile: le serve il web server finché
           esistono. Si tolgono adesso, **dopo** il numero nuovo, così una
           pagina che si stava disegnando con i dati di prima vede la
           generazione cambiata e non riscrive la sua copia. */
        try {
            app(StaticPages::class)->invalidateCity($id);
        } catch (Throwable $exception) {
            report($exception);
        }
    }

    private static function id(City|int $city): int
    {
        return $city instanceof City ? (int) $city->getKey() : $city;
    }

    private static function key(int $cityId): string
    {
        return 'contenuti:versione:'.$cityId;
    }
}
