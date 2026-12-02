<?php

declare(strict_types=1);

use App\Support\Health\AccountQuotaCheck;
use Illuminate\Filesystem\Filesystem;
use Spatie\Health\Checks\Checks\DatabaseCheck;
use Spatie\Health\Enums\Status;
use Spatie\Health\Facades\Health;

/*
 * La quota dell'account, che è il tetto vero di questo impianto: il controllo
 * sul disco guarda il volume condiviso fra tutti gli account, e il 2 settembre
 * 2026 la quota è finita con il volume mezzo vuoto.
 *
 * `uapi` qui è un eseguibile di prova: uno script che pretende gli argomenti
 * giusti, risponde con il JSON scritto dal test e conta le chiamate.
 */
beforeEach(function (): void {
    $this->cartella = sys_get_temp_dir().'/eventi-quota-test-'.bin2hex(random_bytes(8));
    mkdir($this->cartella, 0700, true);

    $this->uapi = $this->cartella.'/uapi';
    file_put_contents($this->uapi, <<<'SH'
        #!/bin/sh
        if [ "$1" != "--output=json" ] || [ "$2" != "Quota" ] || [ "$3" != "get_quota_info" ]; then
            echo "argomenti inattesi: $*" >&2
            exit 64
        fi
        echo chiamata >> "$(dirname "$0")/chiamate"
        cat "$(dirname "$0")/risposta.json"
        SH);
    chmod($this->uapi, 0700);

    /* La risposta nella forma di cPanel: i numeri sono stringhe. */
    $this->risponde = function (string $usati, ?string $limite = '10240.00'): void {
        file_put_contents($this->cartella.'/risposta.json', json_encode([
            'apiversion' => 3, 'module' => 'Quota', 'func' => 'get_quota_info',
            'result' => ['status' => 1, 'errors' => null, 'data' => [
                'megabytes_used' => $usati, 'megabyte_limit' => $limite, 'megabytes_remain' => '0.00',
            ]],
        ]));
    };
    $this->chiamate = fn (): int => is_file($this->cartella.'/chiamate') ? count(file($this->cartella.'/chiamate')) : 0;

    config(['operations.quota' => [
        'binary' => $this->uapi,
        'warning_percentage' => 85,
        'failure_percentage' => 93,
        'refresh_minutes' => 60,
    ]]);
});

afterEach(function (): void {
    (new Filesystem)->deleteDirectory($this->cartella);
});

it('riporta la percentuale vera della quota', function (): void {
    /* I numeri letti in produzione il 2 dicembre 2026. */
    ($this->risponde)('7652.31');

    $esito = AccountQuotaCheck::new()->run();

    expect($esito->status)->toEqual(Status::ok())
        ->and($esito->meta)->toMatchArray(['percentuale' => 74.7, 'megabyte_usati' => 7652, 'megabyte_limite' => 10240, 'megabyte_liberi' => 2588])
        ->and($esito->getShortSummary())->toBe('74,7% (7652 MB su 10240)');
});

it('diventa giallo all 85% e rosso al 93%', function (string $usati, Status $atteso): void {
    ($this->risponde)($usati);

    expect(AccountQuotaCheck::new()->run()->status)->toEqual($atteso);
})->with([
    'appena sotto il giallo' => ['8693.00', Status::ok()],
    'al giallo' => ['8704.00', Status::warning()],
    'appena sotto il rosso' => ['9512.00', Status::warning()],
    'al rosso' => ['9523.20', Status::failed()],
    'piena' => ['10240.00', Status::failed()],
]);

it('prende le soglie dalla configurazione', function (): void {
    ($this->risponde)('7652.31');
    config(['operations.quota.warning_percentage' => 70, 'operations.quota.failure_percentage' => 74]);

    $esito = AccountQuotaCheck::new()->run();

    expect($esito->status)->toEqual(Status::failed())
        ->and($esito->getNotificationMessage())->toContain('74,7%')->toContain('ne restano 2588');
});

it('risulta saltato, non fallito, dove uapi non esiste', function (): void {
    /* Sviluppo e integrazione continua: non c'è niente da misurare. */
    config(['operations.quota.binary' => $this->cartella.'/non-esiste']);

    $esito = AccountQuotaCheck::new()->run();

    expect($esito->status)->toEqual(Status::skipped())
        ->and($esito->getNotificationMessage())->toBe('')
        ->and(($this->chiamate)())->toBe(0);
});

it('un controllo saltato non fa rispondere 503 a /stato', function (): void {
    config(['health.secret_token' => 'chiave-di-prova', 'operations.quota.binary' => $this->cartella.'/non-esiste']);
    Health::clearChecks();
    Health::checks([DatabaseCheck::new(), AccountQuotaCheck::new()]);

    $this->artisan('health:check', ['--no-notification' => true])->assertSuccessful();

    $this->withHeader('X-Secret-Token', 'chiave-di-prova')->get('/stato')->assertOk();
});

it('interroga uapi una volta l ora e nel mezzo ripete l ultima lettura', function (): void {
    $this->travelTo('2026-12-02 10:00:00');
    ($this->risponde)('7652.31');

    expect(AccountQuotaCheck::new()->run()->meta['percentuale'])->toBe(74.7);

    /* Cinque minuti dopo la quota è cambiata, ma non si richiede a cPanel. */
    $this->travelTo('2026-12-02 10:05:00');
    ($this->risponde)('9800.00');

    expect(AccountQuotaCheck::new()->run()->meta['percentuale'])->toBe(74.7)
        ->and(($this->chiamate)())->toBe(1);

    $this->travelTo('2026-12-02 11:01:00');

    $esito = AccountQuotaCheck::new()->run();

    expect($esito->meta['percentuale'])->toBe(95.7)
        ->and($esito->status)->toEqual(Status::failed())
        ->and(($this->chiamate)())->toBe(2);
});

it('avvisa, senza inventare un numero, se uapi non risponde come deve', function (string $risposta): void {
    file_put_contents($this->cartella.'/risposta.json', $risposta);

    $esito = AccountQuotaCheck::new()->run();

    expect($esito->status)->toEqual(Status::warning())
        ->and($esito->getNotificationMessage())->toContain('Non riesco a leggere la quota');

    /* E una lettura mancata non resta in memoria per un'ora. */
    ($this->risponde)('7652.31');

    expect(AccountQuotaCheck::new()->run()->status)->toEqual(Status::ok());
})->with([
    'non è JSON' => ['Cannot connect to cpsrvd'],
    'manca il dato' => ['{"result":{"status":0,"errors":["Permission denied"],"data":null}}'],
]);

it('non si allarma per un account senza limite', function (): void {
    ($this->risponde)('7652.31', '0.00');

    $esito = AccountQuotaCheck::new()->run();

    expect($esito->status)->toEqual(Status::ok())
        ->and($esito->getShortSummary())->toBe('senza limite');
});

it('è fra i controlli registrati, accanto a quello sul volume che resta', function (): void {
    $nomi = Health::registeredChecks()->map(fn ($check): string => $check->getName())->all();

    expect($nomi)->toContain('AccountQuota')->toContain('UsedDiskSpace')->toContain('MaintenanceMode');
});
