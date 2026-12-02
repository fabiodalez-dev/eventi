<?php

declare(strict_types=1);

namespace App\Services\Operations;

use RuntimeException;

/** Un comando del giro al minuto è uscito con un codice diverso da zero: il messaggio lo scrive `MinuteTick` e si può mostrare. */
final class MinuteTickJobExited extends RuntimeException {}
