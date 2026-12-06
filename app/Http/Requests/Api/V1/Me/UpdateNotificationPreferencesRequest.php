<?php

declare(strict_types=1);

namespace App\Http\Requests\Api\V1\Me;

use App\Enums\NotificationDelivery;
use Illuminate\Foundation\Http\FormRequest;
use Illuminate\Validation\Rule;

/**
 * `PATCH /v1/me/notification-preferences` (§15.4).
 *
 * Gli **annullamenti non sono qui** e non ci saranno: §15.4 li dichiara
 * «attivi, non disattivabili». Chiedere di spegnerli non produce un errore né
 * un effetto: la chiave semplicemente non esiste, e questo è il modo più
 * chiaro di dirlo a un client.
 */
class UpdateNotificationPreferencesRequest extends FormRequest
{
    public function authorize(): bool
    {
        return true;
    }

    /**
     * @return array<string, array<int, mixed>>
     */
    public function rules(): array
    {
        return [
            'marketing_opt_in' => ['sometimes', 'boolean'],
            'quiet_hours' => ['sometimes', 'nullable', 'array:from,to'],
            'quiet_hours.from' => ['required_with:quiet_hours', 'date_format:H:i'],
            'quiet_hours.to' => ['required_with:quiet_hours', 'date_format:H:i'],
            'delivery' => ['sometimes', Rule::enum(NotificationDelivery::class)],
            'daily_digest_time' => ['sometimes', 'nullable', 'date_format:H:i'],
            'reminders' => ['sometimes', 'boolean'],
            'reminder_hours' => ['sometimes', 'array', 'max:4'],
            'reminder_hours.*' => ['integer', 'between:1,168'],
            'sold_out' => ['sometimes', 'boolean'],
            'venue_digest' => ['sometimes', 'boolean'],
            'comments' => ['sometimes', 'boolean'],
            'daily_digest' => ['sometimes', 'boolean'],
            'tonight' => ['sometimes', 'boolean'],
            'venue_report' => ['sometimes', 'boolean'],
            'managed_sold_out' => ['sometimes', 'boolean'],
            /* `[]` non vale «nessun giorno»: verrebbe sostituito dai giorni predefiniti, e la spinta partirebbe in giorni che nessuno ha scelto. */
            'tonight_days' => ['required_if_accepted:tonight', 'sometimes', 'array', 'min:1', 'max:7'],
            'tonight_days.*' => ['integer', 'between:1,7'],
            'tonight_time' => ['sometimes', 'date_format:H:i'],
        ];
    }
}
