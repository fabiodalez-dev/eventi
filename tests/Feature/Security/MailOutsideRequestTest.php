<?php

declare(strict_types=1);

use App\Mail\PublicContact;
use App\Models\MobileAuthChallenge;
use App\Models\User;
use App\Notifications\AccountAlreadyRegistered;
use App\Notifications\AdminVenueApplicationSubmitted;
use App\Notifications\CheckinStaffInvited;
use App\Notifications\CommunityNotification;
use App\Notifications\ContactEmailConfirmationRequested;
use App\Notifications\EditorialUnlockLockout;
use App\Notifications\EmailAddressChanged;
use App\Notifications\MagicLoginLink;
use App\Notifications\OrganizerAccessGranted;
use App\Notifications\RegistrationLink;
use App\Notifications\ResetPasswordLink;
use App\Notifications\SponsorshipOrderDecided;
use App\Notifications\SponsorshipOrderPaid;
use App\Notifications\SponsorshipOrderRequested;
use App\Notifications\SponsorshipStrayRefundFailed;
use App\Notifications\VenueAccessGranted;
use App\Notifications\VenueApplicationApproved;
use App\Notifications\VenueApplicationReceived;
use App\Notifications\VenueApplicationRejected;
use App\Notifications\VenueModerated;
use App\Notifications\VerifyEmailLink;
use Carbon\Carbon;
use Database\Seeders\RolesAndPermissionsSeeder;
use Illuminate\Contracts\Queue\ShouldQueue;
use Illuminate\Foundation\Http\Events\RequestHandled;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Event;
use Illuminate\Support\Facades\Mail;
use Illuminate\Support\Facades\Notification;
use Symfony\Component\Mailer\SentMessage;
use Symfony\Component\Mailer\Transport\AbstractTransport;

/*
 * La posta non parte dentro la richiesta quando farla partire lì dice qualcosa
 * a chi guarda l'orologio. Il collegamento di accesso e quello per la password
 * partono solo per un indirizzo registrato: spediti prima della risposta, la
 * risposta più lenta rivela chi ha un account.
 *
 * Qui non si misura il tempo vero. Il server di posta finto «impiega» otto
 * secondi spostando in avanti l'orologio del test, e si guarda che cosa è già
 * successo nel momento in cui la risposta è pronta.
 */
const SECONDI_DEL_SERVER_LENTO = 8;

beforeEach(function (): void {
    (new RolesAndPermissionsSeeder)->run();
    testCity();
    Carbon::setTestNow('2026-12-02 10:00:00');

    $this->cronaca = new ArrayObject;
    $cronaca = $this->cronaca;

    Mail::extend('lento', fn () => new class($cronaca) extends AbstractTransport
    {
        public function __construct(private readonly ArrayObject $cronaca)
        {
            parent::__construct();
        }

        protected function doSend(SentMessage $message): void
        {
            Carbon::setTestNow(Carbon::now()->addSeconds(SECONDI_DEL_SERVER_LENTO));
            $this->cronaca->append('posta');
        }

        public function __toString(): string
        {
            return 'lento://';
        }
    });
    config()->set('mail.mailers.lento', ['transport' => 'lento']);
    config()->set('mail.default', 'lento');

    $this->attesa = null;
    Event::listen(RequestHandled::class, function () use ($cronaca): void {
        $cronaca->append('risposta');
        test()->attesa = (int) Carbon::parse('2026-12-02 10:00:00')->diffInSeconds(Carbon::now());
    });

    User::factory()->create(['email' => 'registrata@example.test']);
});

afterEach(function (): void {
    Carbon::setTestNow();
});

/**
 * Fa la richiesta e racconta com'è andata: in che ordine sono arrivate
 * risposta e posta, e dopo quanti secondi (dell'orologio finto) era pronta la
 * risposta.
 *
 * @return array{ordine: list<string>, attesa: int|null}
 */
function chiede(Closure $richiesta): array
{
    test()->cronaca->exchangeArray([]);
    test()->attesa = null;
    Carbon::setTestNow('2026-12-02 10:00:00');
    test()->flushSession();

    $richiesta();

    return ['ordine' => test()->cronaca->getArrayCopy(), 'attesa' => test()->attesa];
}

dataset('richieste senza password', [
    'collegamento di accesso dal sito' => [fn (string $email) => test()->post(route('account.magic-link.store'), ['email' => $email])->assertRedirect(route('account.magic-link'))],
    'collegamento di accesso dall’app' => [fn (string $email) => test()->postJson('/api/v1/auth/magic-link', ['email' => $email, 'code_challenge' => str_repeat('a', 43)])->assertOk()],
    'password dimenticata dal sito' => [fn (string $email) => test()->post(route('account.password.email'), ['email' => $email])->assertRedirect(route('account.password.request'))],
    'password dimenticata dall’app' => [fn (string $email) => test()->postJson('/api/v1/auth/password/forgot', ['email' => $email])->assertOk()],
]);

it('risponde negli stessi tempi a un indirizzo registrato e a uno sconosciuto', function (Closure $richiesta): void {
    $registrata = chiede(fn () => $richiesta('registrata@example.test'));
    $sconosciuta = chiede(fn () => $richiesta('nessuno@example.test'));

    // La risposta è pronta prima che il server di posta venga anche solo chiamato…
    expect($registrata['ordine'])->toBe(['risposta', 'posta'])
        ->and($sconosciuta['ordine'])->toBe(['risposta'])
        // …quindi i suoi otto secondi non entrano nel tempo di nessuna delle due.
        ->and($registrata['attesa'])->toBe(0)
        ->and($sconosciuta['attesa'])->toBe($registrata['attesa']);
})->with('richieste senza password');

it('prepara la sfida dell’app dopo la risposta, non prima', function (): void {
    $sfidePrimaDellaRisposta = null;
    Event::listen(RequestHandled::class, function () use (&$sfidePrimaDellaRisposta): void {
        $sfidePrimaDellaRisposta = MobileAuthChallenge::query()->count();
    });

    $this->postJson('/api/v1/auth/magic-link', ['email' => 'registrata@example.test', 'code_challenge' => str_repeat('a', 43)])->assertOk();

    expect($sfidePrimaDellaRisposta)->toBe(0)
        ->and(MobileAuthChallenge::query()->count())->toBe(1);
});

it('prepara il gettone della password dopo la risposta, non prima', function (): void {
    $gettoniPrimaDellaRisposta = null;
    Event::listen(RequestHandled::class, function () use (&$gettoniPrimaDellaRisposta): void {
        $gettoniPrimaDellaRisposta = DB::table('password_reset_tokens')->count();
    });

    $this->post(route('account.password.email'), ['email' => 'registrata@example.test'])->assertRedirect();

    expect($gettoniPrimaDellaRisposta)->toBe(0)
        ->and(DB::table('password_reset_tokens')->count())->toBe(1);
});

it('non spedisce niente se la richiesta viene rifiutata', function (): void {
    $esito = chiede(fn () => $this->post(route('account.magic-link.store'), ['email' => 'non-un-indirizzo'])->assertSessionHasErrors('email'));

    expect($esito['ordine'])->toBe(['risposta']);
});

it('dà al server SMTP pochi secondi per rispondere', function (): void {
    $configurazione = require base_path('config/mail.php');

    expect($configurazione['mailers']['smtp']['timeout'])->toBeInt()->toBeGreaterThan(0)->toBeLessThanOrEqual(15);
});

/*
 * Le notifiche inviate dentro una richiesta. In coda quelle che possono
 * arrivare un minuto dopo (il worker gira a cron): avvisi alla redazione,
 * esiti di una moderazione, ricevute. Nella richiesta, o subito dopo la
 * risposta, quelle che la persona sta aspettando con la pagina aperta — un
 * collegamento per entrare, per confermare, per scegliere la password.
 */
it('mette in coda le notifiche che possono aspettare un minuto', function (string $classe): void {
    expect(is_subclass_of($classe, ShouldQueue::class))->toBeTrue();
})->with([
    AdminVenueApplicationSubmitted::class,
    VenueApplicationReceived::class,
    VenueApplicationApproved::class,
    VenueApplicationRejected::class,
    VenueModerated::class,
    SponsorshipOrderRequested::class,
    SponsorshipOrderPaid::class,
    SponsorshipOrderDecided::class,
    SponsorshipStrayRefundFailed::class,
    EditorialUnlockLockout::class,
    EmailAddressChanged::class,
]);

it('accoda dopo il commit: una modifica annullata non spedisce niente', function (): void {
    $avviso = fn () => Notification::route('mail', 'vecchia@example.test')->notify(new EmailAddressChanged('nuova@example.test', byStaff: true));

    DB::beginTransaction();
    $avviso();
    expect($this->cronaca->getArrayCopy())->toBe([]);
    DB::rollBack();
    expect($this->cronaca->getArrayCopy())->toBe([]);

    DB::transaction($avviso);
    expect($this->cronaca->getArrayCopy())->toBe(['posta']);
});

it('lascia fuori dalla coda i collegamenti che la persona sta aspettando', function (string $classe): void {
    expect(is_subclass_of($classe, ShouldQueue::class))->toBeFalse();
})->with([
    MagicLoginLink::class,
    ResetPasswordLink::class,
    RegistrationLink::class,
    AccountAlreadyRegistered::class,
    VerifyEmailLink::class,
    ContactEmailConfirmationRequested::class,
    CheckinStaffInvited::class,
    VenueAccessGranted::class,
    OrganizerAccessGranted::class,
    PublicContact::class,
    CommunityNotification::class,
]);
