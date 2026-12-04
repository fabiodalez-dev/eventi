<?php

use App\Models\EventOccurrence;
use App\Models\User;
use App\Services\Ticketing\TicketingService;
use Illuminate\Contracts\Console\Kernel;
use Illuminate\Support\Facades\Notification;
use Illuminate\Support\Str;
use Illuminate\Validation\ValidationException;

require __DIR__.'/../../vendor/autoload.php';
$app = require __DIR__.'/../../bootstrap/app.php';
$app->make(Kernel::class)->bootstrap();
$database = (string) config('database.connections.'.config('database.default').'.database');
if (! $app->environment('testing') || ! preg_match('/(?:^|_)test(?:_|$)/', $database)) {
    exit(2);
}
Notification::fake();
try {
    app(TicketingService::class)->reserve(
        User::query()->findOrFail($argv[1]),
        EventOccurrence::query()->findOrFail($argv[2]),
        ['Concurrent attendee'], (string) Str::uuid(), false,
    );
    echo 'confirmed';
} catch (ValidationException $error) {
    echo in_array(__('ticketing.errors.already_booked'), $error->errors()['ticketing'] ?? [], true) ? 'already_booked' : 'full';
}
