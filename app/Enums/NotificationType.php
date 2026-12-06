<?php

declare(strict_types=1);

namespace App\Enums;

use App\DTOs\NotificationPreferences;
use App\Models\User;

/**
 * Le tipologie di notifica di §15.4, con dentro le tre regole che ne governano
 * il volume — perché sono regole del tipo, non del momento dell'invio.
 *
 * - `isMandatory()`  → annullamenti e spostamenti: attivi e **non
 *   disattivabili**. Non hanno interruttore, ignorano le ore di silenzio e non
 *   consumano il tetto giornaliero: chi ha salvato una serata che non esiste
 *   più deve saperlo, anche se ha spento tutto il resto (§18, scenario J).
 * - `respectsQuietHours()` → tutti gli altri. Un invio che cade nel silenzio
 *   si sposta all'uscita; se nel frattempo è diventato inutile, `skipped`.
 * - `countsTowardDailyCap()` → i soli tipi intrusivi. I promemoria di ciò che
 *   la persona ha salvato **non** contano: sono richiesti, non intrusivi
 *   (§15.4).
 *
 * Il valore è quello scritto in `scheduled_notifications.type` e nella colonna
 * `type` di `notification_log`; è anche il prefisso della `dedupe_key`.
 */
enum NotificationType: string
{
    case EventReminder = 'event_reminder';
    case EventCancelled = 'event_cancelled';
    case EventMoved = 'event_moved';
    case EventSoldOut = 'event_sold_out';
    case EventAlmostFull = 'event_almost_full';
    case VenueNewEvent = 'venue_new_event';
    case VenueDigest = 'venue_digest';
    case VenueMonthlyReport = 'venue_monthly_report';
    case DailyDigest = 'daily_digest';
    case TonightNearby = 'tonight_nearby';
    case WeekendNewsletter = 'weekend_newsletter';
    case EventPublished = 'event_published';
    case EventRejected = 'event_rejected';
    case VenueInactive = 'venue_inactive';

    /*
     * I commenti agli eventi. `CommentReply` e `CommentReaction` nascono da un
     * gesto altrui su un contenuto proprio; `CommentModerated` dice all'autore
     * che il suo commento è stato tolto dalla vista, perché altrimenti
     * continuerebbe a chiedersi perché nessuno risponde. `EventNewComment` va
     * a chi gestisce il locale o l'organizzatore dell'evento.
     */
    case CommentReply = 'comment_reply';
    case CommentReaction = 'comment_reaction';
    case CommentModerated = 'comment_moderated';
    case EventNewComment = 'event_new_comment';

    /*
     * Un avviso del locale a chi lo segue (pausa, chiusura, riapertura) e le
     * date nuove che corrispondono a una ricerca salvata. Entrambe partono di
     * nostra iniziativa e passano dal tetto giornaliero; la prima segue
     * l'interruttore di chi segue i locali, la seconda non ha interruttore
     * perché l'interruttore è la ricerca stessa: la si cancella.
     */
    case VenueNotice = 'venue_notice';
    case SavedSearchMatch = 'saved_search_match';

    /*
     * Il riepilogo del lunedì delle date salvate per la settimana, e
     * l'avviso che una data esaurita è tornata disponibile. Il primo segue
     * l'interruttore dei promemoria (riguarda ciò che la persona ha salvato),
     * il secondo quello degli esauriti; nessuno dei due consuma il tetto
     * giornaliero, perché sono stati chiesti.
     */
    case SavedWeekly = 'saved_weekly';
    case TicketsAvailable = 'tickets_available';
    case BookingsOpen = 'bookings_open';
    case NextEdition = 'next_edition';

    /*
     * Gli avvisi a chi gestisce, o chiede di gestire, che prima erano solo
     * email (Q3): l'email resta quella di sempre, e accanto arrivano la riga
     * nella casella dell'account e la push. Non passano mai dalla coda di
     * `scheduled_notifications`: le manda la classe che manda l'email, nel
     * momento in cui la manda (`MessageFactory` li dichiara fuori banda).
     * `VenueMonthlyReport`, più sopra, è dello stesso gruppo ma ha già il suo
     * interruttore.
     */
    case SponsorshipOrderDecided = 'sponsorship_order_decided';
    case SponsorshipWeeklyReport = 'sponsorship_weekly_report';
    case VenueApplicationApproved = 'venue_application_approved';
    case VenueApplicationRejected = 'venue_application_rejected';
    case VenueAccessGranted = 'venue_access_granted';
    case OrganizerAccessGranted = 'organizer_access_granted';
    case VenueModerated = 'venue_moderated';

    /*
     * Una data di un evento gestito è andata esaurita (D74): a mano, per i
     * posti finiti o per il listino. Va a chi gestisce il locale e
     * l'organizzazione dell'evento, come gli avvisi qui sopra, ma passa dalla
     * coda e ha un interruttore suo (`managed_sold_out`): è una buona
     * notizia, non un esito che la persona aspetta, e chi riempie le sale
     * ogni sera deve poterla spegnere.
     */
    case ManagedDateSoldOut = 'managed_date_sold_out';

    public function label(): string
    {
        return __('enums.notification_type.'.$this->value);
    }

    /**
     * §15.4: «evento annullato o spostato — attivo, non disattivabile».
     */
    public function isMandatory(): bool
    {
        return match ($this) {
            self::EventCancelled, self::EventMoved => true,
            default => false,
        };
    }

    /**
     * §15.4: «quiet hours rispettate su tutti i canali tranne annullamenti».
     */
    public function respectsQuietHours(): bool
    {
        return ! $this->isMandatory();
    }

    /**
     * Il tetto di due al giorno riguarda ciò che la piattaforma manda di
     * propria iniziativa. Un promemoria per una data messa in agenda a mano è
     * l'opposto: è stato chiesto.
     */
    public function countsTowardDailyCap(): bool
    {
        return match ($this) {
            self::VenueDigest, self::DailyDigest, self::TonightNearby, self::WeekendNewsletter, self::EventSoldOut, self::EventAlmostFull, self::VenueNotice, self::SavedSearchMatch => true,
            /*
             * Le reazioni passano dal tetto giornaliero, le risposte no: una
             * risposta attesa che arriva alle 23 è utile, venti «mi piace»
             * alle 23 sono un fastidio.
             */
            self::CommentReaction => true,
            default => false,
        };
    }

    /**
     * Le comunicazioni di marketing sono giuridicamente distinte da quelle
     * transazionali (§15.9): il consenso è separato, tracciato con la sua data
     * in `users.marketing_opt_in_at`, e la disiscrizione lo cancella.
     */
    public function isMarketing(): bool
    {
        return $this === self::WeekendNewsletter;
    }

    /**
     * Le notifiche che arrivano a chi gestisce un locale (§15.4, ultima riga)
     * non passano dalle preferenze di chi consulta il sito: chi ha proposto un
     * evento deve sapere se è stato pubblicato o rifiutato. Lo stesso per
     * chi aspetta l'esito di una richiesta, di un ordine o di un invito (Q3):
     * sul sito non hanno un interruttore, e nell'app nemmeno.
     */
    public function isForVenueStaff(): bool
    {
        return match ($this) {
            self::EventPublished, self::EventRejected, self::VenueInactive, self::EventNewComment,
            self::SponsorshipOrderDecided, self::SponsorshipWeeklyReport, self::VenueApplicationApproved,
            self::VenueApplicationRejected, self::VenueAccessGranted, self::OrganizerAccessGranted, self::VenueModerated => true,
            default => false,
        };
    }

    /**
     * Le righe che possono portare dentro la gestione dell'app
     * (`ManagementNoticeTarget`) e che l'area «Notifiche» di un locale o di
     * un'organizzazione elenca: gli avvisi a chi gestisce più il rapporto
     * mensile, che ha un interruttore e per questo non è fra quelli sopra.
     */
    public function opensManagement(): bool
    {
        return $this->isForVenueStaff() || $this === self::VenueMonthlyReport || $this === self::ManagedDateSoldOut;
    }

    /**
     * Vero se questa persona ha acceso questa tipologia. Le tipologie
     * obbligatorie rispondono sempre vero: non hanno un interruttore, e un
     * interruttore che il server ignora è peggio di nessun interruttore.
     */
    public function isEnabledFor(User $user): bool
    {
        if ($this->isMandatory() || $this->isForVenueStaff()) {
            return true;
        }

        if ($this->isMarketing()) {
            return $user->marketing_opt_in_at !== null;
        }

        $preferences = $user->notificationPreferences();

        return match ($this) {
            self::EventReminder, self::SavedWeekly, self::NextEdition => $preferences->reminders,
            self::EventSoldOut, self::EventAlmostFull, self::TicketsAvailable, self::BookingsOpen => $preferences->soldOut,
            self::VenueDigest, self::VenueNewEvent, self::VenueNotice => $preferences->venueDigest,
            self::DailyDigest => $preferences->dailyDigest,
            self::TonightNearby => $preferences->tonight,
            self::VenueMonthlyReport => $preferences->venueReport,
            self::ManagedDateSoldOut => $preferences->managedSoldOut,
            self::CommentReply, self::CommentReaction => $preferences->comments,
            default => true,
        };
    }

    /**
     * Spegne questa tipologia per questa persona: è ciò che fa il collegamento
     * di disiscrizione a un click di §15.9. Le tipologie obbligatorie non si
     * spengono, e la funzione lo dice invece di fingere.
     */
    public function disableFor(User $user): bool
    {
        if ($this->isMandatory() || $this->isForVenueStaff()) {
            return false;
        }

        if ($this->isMarketing()) {
            $user->marketing_opt_in_at = null;
            $user->save();

            return true;
        }

        $key = match ($this) {
            self::EventReminder, self::SavedWeekly, self::NextEdition => 'reminders',
            self::EventSoldOut, self::EventAlmostFull, self::TicketsAvailable, self::BookingsOpen => 'sold_out',
            self::VenueDigest, self::VenueNewEvent, self::VenueNotice => 'venue_digest',
            self::DailyDigest => 'daily_digest',
            self::TonightNearby => 'tonight',
            self::VenueMonthlyReport => 'venue_report',
            self::ManagedDateSoldOut => 'managed_sold_out',
            self::CommentReply, self::CommentReaction => 'comments',
            default => null,
        };

        if ($key === null) {
            return false;
        }

        $user->notification_preferences = NotificationPreferences::fromUser($user)
            ->with([$key => false])
            ->toArray();
        $user->save();

        return true;
    }

    /**
     * @return array<string, string>
     */
    public static function options(): array
    {
        $options = [];

        foreach (self::cases() as $case) {
            $options[$case->value] = $case->label();
        }

        return $options;
    }

    /**
     * @return array<int, string>
     */
    public static function values(): array
    {
        return array_column(self::cases(), 'value');
    }

    /**
     * I tipi che consumano il tetto giornaliero, nella forma che serve a una
     * clausola `IN`.
     *
     * @return list<string>
     */
    public static function cappedValues(): array
    {
        $values = [];

        foreach (self::cases() as $case) {
            if ($case->countsTowardDailyCap()) {
                $values[] = $case->value;
            }
        }

        return $values;
    }
}
