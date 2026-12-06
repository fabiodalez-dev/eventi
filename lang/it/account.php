<?php

declare(strict_types=1);

/*
 * Account, salvataggi e follow (§15). Come ogni altro testo del prodotto, non
 * una sola di queste stringhe compare in una vista o in un controller: il nome
 * del prodotto arriva da config('app.name') e viene passato come :app (D10).
 */
return [

    'title' => 'Area personale',

    'nav' => [
        'login' => 'Accedi',
        'account' => 'Il mio account',
        'feed' => 'Il mio feed',
        'profile' => 'Area personale',
        'admin' => 'Amministrazione',
        'venue' => 'Il mio locale',
        'logout' => 'Esci',
        'feed' => 'Il mio feed',
        'notifications' => 'Email e avvisi',
        'saved' => 'Salvati',
        'profile' => 'Area personale',
        'login' => 'Accedi',
        'register' => 'Crea un account',
        'logout' => 'Esci',
    ],

    'save' => [
        'action' => 'Salva questa data',
        'saved' => 'Data salvata',
        'remove' => 'Togli dai salvati',
        'all_dates' => 'Salva tutte le date',
        'choose_dates' => 'Scegli le date da salvare',
        'follow_series' => 'Segui questo evento',
        'following_series' => 'Segui già questo evento',
        'follow_series_hint' => 'Ogni nuova data di questa rassegna finirà nei tuoi salvati.',
        'overlap_label' => 'Sovrapposizione',
        'stored_conflict' => 'Salvato. Si sovrappone a «:title» (:time).',
        'stored' => 'Data salvata.',
        'removed' => 'Data tolta dai salvati.',
        'not_savable' => 'Questa data non è più disponibile.',
        'merged' => '{0} Non c\'era nulla da recuperare.|{1} Ho ritrovato una data e l\'ho messa in agenda.|[2,*] Ho ritrovato :count date e le ho messe in agenda.',
    ],

    /*
     * Il dialogo che compare dopo il primo salvataggio da anonimo.
     *
     * Il titolo dice per prima cosa che **e' fatta**: chi ha appena premuto il
     * cuore deve sapere che il gesto e' andato a segno, prima di leggere una
     * proposta. Un invito che si apre senza confermare l'azione sembra un
     * ostacolo messo davanti a quello che si stava facendo.
     */
    'prompt' => [
        'title' => 'Salvato su questo dispositivo',
        'body' => 'Resta qui, in questo browser: se cambi telefono non lo ritrovi. Con un account lo ritrovi ovunque e ti avviso prima che cominci.',
        'action' => 'Crea un account',
        'login' => 'Ho già un account',
        'dismiss' => 'Non adesso',
    ],

    'follow' => [
        'organizer' => 'Segui questo organizzatore',
        'notify_organizer' => 'Includi questo organizzatore nei riepiloghi',
        'save_notifications' => 'Salva preferenza notifiche',
        'organizer_hint' => 'Seguirlo alimenta il feed. I riepiloghi rispettano anche le preferenze generali delle notifiche.',
        'venue' => 'Segui questo locale',
        'tag' => 'Segui questo tag',
        'category' => 'Segui questa categoria',
        'following' => 'Segui già',
        'stop' => 'Smetti di seguire',
        'stored' => 'Da adesso lo trovi nel tuo feed.',
        'removed' => 'Non lo segui più.',
        'hint' => 'I locali, i tag e le categorie che segui alimentano il tuo feed. I promemoria arrivano solo per le date che salvi.',
    ],

    'feed' => [
        'title' => 'Il mio feed',
        'lead' => 'Le prossime date di ciò che segui.',
        'saved_badge' => 'In agenda',
        'onboarding_title' => 'Comincia da qui',
        'onboarding_lead' => 'Segui qualche locale o categoria: le loro prossime date compariranno qui.',
        'onboarding_venues' => 'I locali più attivi',
        'onboarding_categories' => 'Le categorie principali',
        'manage_title' => 'Gestisci locali e categorie seguiti',
        'manage_help' => 'Aggiungi o togli le fonti che vuoi con «Segui», poi aggiorna il feed.',
        'venues_title' => 'Locali da seguire',
        'venue_search' => 'Cerca un locale',
        'search' => 'Cerca',
        'all_venues' => 'Tutti i locali',
        'no_venues' => 'Nessun locale trovato. Prova un altro nome.',
        'venues_pagination' => 'Paginazione dei locali',
        'categories_title' => 'Categorie da seguire',
        'categories_pagination' => 'Paginazione delle categorie',
        'refresh' => 'Aggiorna il feed',
        'count' => '{1} Una data in arrivo|[2,*] :count date in arrivo',
        'pagination' => 'Paginazione degli eventi del feed',
        'empty_title' => 'Nessuna data nuova',
        'empty_follows' => 'Non ci sono ancora nuove date dalle fonti che segui. Puoi aggiungere altri locali o categorie qui sopra.',
    ],

    'saved' => [
        'overlap' => 'Si sovrappone a «:title»',
        /*
         * Il pannello che si apre dall'icona in testata. Esiste perché chi
         * salva senza un account non aveva NESSUN posto dove rivedere le
         * proprie date: la pagina dei salvataggi chiede l'accesso, e su
         * schermo largo non c'era nemmeno un collegamento.
         */
        'panel_open' => 'Le tue date salvate',
        'panel_count' => ':count data salvata|:count date salvate',
        'panel_all' => 'Apri la pagina dei salvataggi',
        'panel_more' => 'Vedi tutte e :count',
        'panel_guest_hint' => 'Sono salvate in questo browser. Con un account le ritrovi su ogni dispositivo e ti avviso prima che comincino.',
        'panel_guest_action' => 'Accedi o crea un account',
        'panel_close' => 'Chiudi',
        'panel_loading' => 'Carico le tue date…',
        'panel_error' => 'Non sono riuscito a caricare le tue date. Riprova, oppure apri la pagina dei salvataggi.',
        'open_event' => 'Apri evento',
        'login_required' => 'Accedi o crea un account per aprire i tuoi Salvati. Dopo l’accesso tornerai qui; gli eventi salvati su questo dispositivo non vengono cancellati.',
        'past_tab' => 'Passati',
        'title' => 'I miei salvataggi',
        'lead' => 'Le date che hai messo in agenda.',
        'empty_title' => 'Non hai ancora salvato nessuna data',
        'empty_body' => 'Tocca il segnalibro su un evento per metterlo qui: prima che cominci ti avviso.',
        'past' => 'Date passate',
        'show_past' => 'Mostra anche le date passate',
        'show_upcoming' => 'Mostra solo le prossime date',
        'view' => 'Vista dei salvataggi',
        'list_view' => 'Lista',
        'calendar_view' => 'Calendario',
        'previous_month' => 'Mese precedente',
        'next_month' => 'Mese successivo',
        'month_events' => 'Eventi salvati di :month',
        'no_events_in_month' => 'Non hai eventi salvati in questo mese.',
        'saved_on_day' => ':count evento salvato|:count eventi salvati',
        'weekdays_short' => ['Lun', 'Mar', 'Mer', 'Gio', 'Ven', 'Sab', 'Dom'],
        'more_on_day' => '+:count',
    ],

    'register' => [
        'first_name' => 'Nome (facoltativo)',
        'last_name' => 'Cognome (facoltativo)',
        'title' => 'Crea un account',
        'lead' => 'Serve solo per i promemoria e per ritrovare i salvataggi su ogni dispositivo. Nient\'altro.',
        'name' => 'Nome (facoltativo)',
        'email' => 'Email',
        'password' => 'Password',
        'marketing' => 'Voglio ricevere la newsletter «Questo weekend»',
        'marketing_hint' => 'È una cosa a parte dai promemoria: puoi disdirla quando vuoi.',
        'submit' => 'Crea l\'account',
        'have_account' => 'Hai già un account?',
        'done' => 'Account creato. Ti ho mandato un\'email per confermare l\'indirizzo.',
        /* La stessa pagina per un indirizzo nuovo e per uno già registrato
           (D64): la differenza sta solo nel messaggio che arriva. */
        'sent' => 'Ti ho scritto: apri il messaggio per entrare.',
        'sent_title' => 'Controlla la posta',
        'sent_lead' => 'Ti ho scritto all\'indirizzo che hai indicato: apri il messaggio per entrare. Il collegamento vale :minutes minuti e conferma anche l\'indirizzo.',
        'sent_same_browser' => 'Aprilo da questo browser per entrare subito con la password che hai scelto.',
        'sent_help' => 'Non arriva? Controlla la posta indesiderata. Per farlo ripartire, ripeti la registrazione con lo stesso indirizzo e la stessa password.',
        'sent_again' => 'Ripeti la registrazione',
    ],

    'login' => [
        'title' => 'Accedi',
        'lead' => 'Con la password, oppure con un collegamento via email.',
        'email' => 'Email',
        'password' => 'Password',
        'remember' => 'Resta collegato',
        'submit' => 'Accedi',
        'no_account' => 'Non hai un account?',
        'failed' => 'Email o password non corrispondono.',
        'claim_pending' => 'Prima conferma l\'indirizzo: ti ho appena scritto un collegamento per entrare. Aprilo da questo browser e la tua password resterà valida.',
        'done' => 'Bentornato.',
        'logged_out' => 'Sessione chiusa.',
    ],

    /*
     * Reimpostare la password (§15.2).
     *
     * «Se quell'indirizzo è registrato» non è un giro di parole: la risposta
     * dev'essere la stessa che l'email esista o no, altrimenti basta provarne
     * una per sapere chi è iscritto. Il testo lo dice apertamente invece di
     * fingere, perché una frase ambigua fa solo credere a un guasto.
     */
    'forgot' => [
        'title' => 'Password dimenticata',
        'lead' => 'Scrivi il tuo indirizzo: se è registrato, ti mando un collegamento per sceglierne una nuova.',
        'submit' => 'Mandami il collegamento',
        'sent' => 'Se quell\'indirizzo è registrato, il collegamento è partito. Controlla anche la posta indesiderata.',
        'from_login' => 'Password dimenticata?',
        'prefer_magic' => 'Oppure entra senza password, con un collegamento usa e getta.',
    ],

    'reset' => [
        'title' => 'Scegli una nuova password',
        'lead' => 'Vale una volta sola. Appena confermi, esci da tutti i dispositivi collegati.',
        'password' => 'Nuova password',
        'confirm' => 'Ripetila',
        'submit' => 'Salva la nuova password',
        'done' => 'Fatto. Ora puoi entrare con la password nuova.',
        'failed' => 'Questo collegamento non vale più: può essere scaduto, già usato, oppure appartenere a un altro indirizzo. Chiedine un altro.',
    ],

    'magic' => [
        'title' => 'Accedi senza password',
        'lead' => 'Ti mando un collegamento valido :minutes minuti: un clic e sei dentro.',
        'submit' => 'Mandami il collegamento',
        'sent' => 'Se l\'indirizzo è registrato, fra poco riceverai il collegamento per entrare.',
        'expired' => 'Il collegamento non è più valido. Chiedine un altro.',
        'with_password' => 'Preferisco usare la password',
        'confirm_title' => 'Entra nel tuo account',
        'confirm_lead' => 'Stai per entrare come :email.',
        'confirm_submit' => 'Entra',
        'confirm_not_you' => 'Non hai chiesto tu questo collegamento, o non è il tuo indirizzo? Chiudi la pagina: nessuno è entrato.',
    ],

    'verify' => [
        'step' => 'Un ultimo passo',
        'instructions' => 'Apri la mail che ti ho inviato a questo indirizzo e premi il pulsante di conferma.',
        'benefits' => 'Dopo la conferma puoi commentare, lasciare reazioni e ricevere promemoria. Nel frattempo puoi già salvare gli eventi.',
        'help' => 'Non trovi la mail? Controlla anche la cartella spam oppure richiedi un nuovo collegamento.',
        'explore' => 'Esplora gli eventi',
        'title' => 'Conferma il tuo indirizzo',
        'lead' => 'Ti ho mandato un\'email a :email. Apri il collegamento per confermare il tuo indirizzo: potrai commentare, lasciare reazioni e ricevere promemoria. Puoi già salvare le date.',
        'resend' => 'Mandami di nuovo l\'email',
        'sent' => 'Ti ho mandato una nuova email di conferma.',
        'done' => 'Indirizzo confermato: ora puoi commentare, lasciare reazioni e ricevere promemoria.',
        'confirmed' => 'L\'indirizzo è stato confermato.',
        'failed' => 'Il collegamento di conferma non è valido o è scaduto.',
        'pending' => 'Indirizzo da confermare',
        'app_title' => 'Indirizzo confermato',
        'app_lead' => 'Ti sei iscritto dall\'app inCittà? Completa la conferma anche lì: l\'app resta collegata e la password che hai scelto continua a valere anche quando entri con il collegamento via email.',
        'app_open' => 'Completa nell\'app',
        'app_continue' => 'Continua sul sito',
    ],

    'profile' => [
        'title' => 'Area personale',
        'lead' => 'Le tue attività, il profilo pubblico e le impostazioni del tuo account.',
        'name' => 'Nome (facoltativo)',
        'email' => 'Email',
        'timezone' => 'Fuso orario',
        'locale' => 'Lingua',
        'submit' => 'Salva le modifiche',
        'saved' => 'Profilo aggiornato.',
        'notifications_title' => 'Notifiche',
        'notifications_lead' => 'Gli avvisi di annullamento di una data che hai salvato arrivano sempre: un promemoria per una serata che non c\'è più è peggio di nessun promemoria.',
        'reminders' => 'Promemoria prima degli eventi salvati',
        'sold_out' => 'Avvisami se un evento salvato va esaurito',
        'venue_digest' => 'Nuovi eventi e riepilogo settimanale dei locali che seguo',
        'daily_digest' => 'Riepilogo giornaliero «stasera nei tuoi generi»',
        'tonight' => 'Proposta della sera: poche date che cominciano stasera',
        'tonight_hint' => 'Arriva solo nei giorni che scegli. Se hai acconsentito a salvare la tua posizione approssimata, le proposte partono da lì; altrimenti dalla tua città. Sotto due proposte utili non ti arriva niente.',
        'tonight_time' => 'A che ora',
        'tonight_days' => 'In quali giorni',
        'weekdays' => [1 => 'Lunedì', 2 => 'Martedì', 3 => 'Mercoledì', 4 => 'Giovedì', 5 => 'Venerdì', 6 => 'Sabato', 7 => 'Domenica'],
        'venue_report' => 'Rapporto mensile dei locali che gestisco',
        'managed_sold_out' => 'Date esaurite degli eventi che gestisco',
        'quiet_hours' => 'Ore di silenzio',
        'quiet_hours_hint' => 'In queste ore non ti arriva nulla: quello che è previsto aspetta la mattina. Gli avvisi di annullamento fanno eccezione e arrivano comunque.',
        'quiet_from' => 'Dalle',
        'quiet_to' => 'Alle',
        'quiet_off' => 'Nessuna ora di silenzio: mandami tutto anche di notte',
        'marketing' => 'Newsletter «Questo weekend»',
        'export' => 'Scarica i miei dati',
        'export_hint' => 'Un file con tutto ciò che mi hai dato: profilo, salvataggi, follow.',
        'delete_title' => 'Cancella l\'account',
        'delete_body' => 'Spariscono salvataggi, follow e promemoria programmati. Non si torna indietro.',
        'delete_confirm' => 'Scrivi CANCELLA per confermare',
        'delete_keyword' => 'CANCELLA',
        'delete_password' => 'La tua password attuale',
        'delete_password_hint' => 'Se entri sempre con il collegamento via email, scegli prima una password da «Password dimenticata».',
        'delete_password_link' => 'Scegli o reimposta la password',
        'delete_submit' => 'Cancella il mio account',
        'delete_open' => 'Voglio cancellare l’account',
        'deleted' => 'Account cancellato.',
        'verify_hint' => 'Ti ho mandato un collegamento a :email. Finché non lo apri non posso mandarti promemoria e non puoi commentare.',
        'details_hint' => 'Il nome resta privato: nel profilo pubblico compare quello che scegli lì.',
        'manage_title' => 'Le tue aree di lavoro',
        'manage_admin' => 'Redazione: eventi, locali, segnalazioni e statistiche.',
        'manage_venue' => 'Le date, la pagina e le statistiche del tuo locale.',
        'manage_organizers' => 'I miei organizzatori',
        'manage_organizers_hint' => 'Gli eventi e le pagine degli organizzatori che gestisci.',
        'manage_ticketing' => 'Prenotazioni, ingressi e controllo dei biglietti.',
    ],

    /*
     * Il tema del sito: scuro, chiaro o come il sistema. «Come il sistema»
     * nel profilo è `null` e segue il dispositivo anche quando cambia.
     */
    'appearance' => [
        'legend' => 'Tema del sito',
        'current' => [
            'dark' => 'Scuro',
            'light' => 'Chiaro',
            'system' => 'Come il sistema',
        ],
        'options' => [
            'dark' => ['label' => 'Scuro', 'description' => 'Nero e lime, riposante la sera.'],
            'light' => ['label' => 'Chiaro', 'description' => 'Carta e terracotta, leggibile di giorno.'],
            'system' => ['label' => 'Come il sistema', 'description' => 'Segue il tema del telefono o del computer, anche quando cambia.'],
        ],
        'help_user' => 'La scelta si salva nel tuo profilo e la ritrovi su tutti i dispositivi in cui accedi.',
        'help_guest' => 'La scelta resta in questo browser. Accedi per ritrovarla anche sugli altri dispositivi.',
        'noscript_user' => 'Seleziona un tema per salvarlo e applicarlo.',
        'noscript_guest' => 'Attiva JavaScript per scegliere e ricordare il tema in questo browser.',
        'saving' => 'Salvataggio…',
        'saved' => 'Aspetto salvato.',
        'saved_profile' => 'Aspetto salvato nel tuo profilo.',
        'saved_browser' => 'Aspetto salvato in questo browser.',
        'system_browser' => 'Il sito segue il tema del dispositivo.',
        'not_stored' => 'Tema applicato. Il browser non consente di salvare la scelta.',
        'failed' => 'Salvataggio non riuscito. Riprova; se la sessione è scaduta, accedi di nuovo.',
    ],

    /* «I miei interessi»: cosa compare negli elenchi. */
    'content_preferences' => [
        'title' => 'I miei interessi',
        'lead' => 'Scegli cosa trovare in home, ricerca, mappe, suggerimenti e newsletter. Le scelte valgono anche nell’app e puoi cambiarle in qualsiasi momento.',
        'mode_title' => 'Cosa vuoi vedere?',
        'mode_help' => 'Le categorie nuove compaiono qui da sole. In modalità «Solo» vanno scelte per vederle: nessuna scelta significa nessun evento negli elenchi.',
        'mode' => [
            'all' => 'Tutto, tranne le categorie che nascondo',
            'selected' => 'Solo le categorie che mi interessano',
        ],
        'categories_title' => 'Categorie',
        'categories_help' => 'Per ogni categoria: nessuna preferenza, mi interessa oppure nascondi.',
        'choice' => [
            'neutral' => 'Nessuna preferenza',
            'interested' => 'Mi interessa',
            'hidden' => 'Nascondi',
        ],
        'ads_title' => 'Proposte sponsorizzate',
        'ads_label' => 'Usa anche gli eventi salvati di recente per suggerirmi proposte sponsorizzate pertinenti.',
        'ads_help' => 'Le scelte esplicite contano di più. Le categorie nascoste non compaiono neppure fra le proposte. Non uso i singoli clic per dedurre interessi.',
        'newsletter_help' => 'Le newsletter usano le categorie che ti interessano e ciò che segui, mai le categorie nascoste. Biglietti, promemoria e salvataggi restano come sono, e un evento si apre sempre dal suo link diretto.',
        'submit' => 'Salva i miei interessi',
        'back_events' => 'Torna agli eventi',
        'reset_title' => 'Ricomincia da capo',
        'reset_help' => 'Torni a vedere tutte le categorie. I locali nascosti restano nascosti.',
        'reset' => 'Ripristina tutte le categorie',
    ],

    /* I testi comuni dei moduli pubblici: proponi un evento, segnala un errore. */
    'service_forms' => [
        'event_title' => 'L’evento',
        'place_title' => 'Dove',
        'contact_title' => 'Come ricontattarti',
        'report_title' => 'Cosa non torna',
        'cancel' => 'Annulla',
        'back_events' => 'Vai agli eventi',
    ],

    'google_calendar' => [
        'categories' => 'Categorie',
        'venue' => 'Locale',
        'horizon' => 'Periodo',
        'prices' => 'Prezzo',
    ],

    'polls' => [
        'dates_title' => 'Le date proposte',
        'login_hint' => 'Per segnare le date che ti vanno bene accedi o crea un account: chi ti ha mandato il link vedrà il tuo nome.',
    ],

    'mail' => [
        'verify' => [
            'subject' => 'Conferma il tuo indirizzo su :product',
            'intro' => 'Conferma il tuo indirizzo per commentare gli eventi, lasciare reazioni e ricevere promemoria.',
            'action' => 'Conferma l\'indirizzo',
            'expires' => 'Il collegamento scade fra :minutes minuti.',
            'ignore' => 'Se non ti sei registrato tu, puoi ignorare questo messaggio.',
        ],
        'registration' => [
            'subject' => 'Conferma l\'indirizzo ed entra in :product',
            'intro' => 'Grazie per esserti registrato. Apri il collegamento per confermare l\'indirizzo ed entrare nel tuo account.',
            'action' => 'Conferma ed entra',
            'ignore' => 'Se non ti sei registrato tu, ignora questo messaggio: senza questo collegamento nessuno può usare l\'account.',
        ],
        'email_changed' => [
            'subject' => 'L\'email del tuo account su :product è cambiata',
            'intro' => 'L\'indirizzo del tuo account su :product è stato cambiato in :email.',
            'intro_staff' => 'La redazione di :product ha cambiato l\'indirizzo del tuo account in :email.',
            'confirm' => 'Da adesso i messaggi dell\'account, compresa la reimpostazione della password, arrivano al nuovo indirizzo, che va confermato con il collegamento appena spedito lì.',
            'not_you' => 'Se non l\'hai chiesto tu, scrivi subito a :address: qualcuno potrebbe aver preso il tuo account.',
        ],
        'already_registered' => [
            'subject' => 'Hai già un account su :product',
            'intro' => 'Qualcuno ha provato a registrarsi con questo indirizzo, ma hai già un account: entra con questo collegamento.',
            'action' => 'Entra',
            'password' => 'Se non ricordi la password, puoi sceglierne una nuova da «Password dimenticata» nella pagina di accesso.',
            'ignore' => 'Se non sei stato tu, ignora questo messaggio: il tuo account non è cambiato e nessuno è entrato.',
        ],
        'magic' => [
            'subject' => 'Il tuo collegamento di accesso a :product',
            'intro' => 'Ecco il collegamento per entrare senza password.',
            'action' => 'Entra',
            'expires' => 'Il collegamento scade fra :minutes minuti e vale una volta sola.',
            'ignore' => 'Se non l\'hai chiesto tu, puoi ignorare questo messaggio: nessuno è entrato.',
        ],
    ],

    'api' => [
        'saved' => 'Data salvata.',
        'unsaved' => 'Data tolta dai salvati.',
        'not_savable' => 'Questa data non si può salvare: è passata o non è pubblica.',
        'merged' => 'Salvataggi migrati sull\'account.',
        'unfollowed' => 'Non lo segui più.',
        'device_revoked' => 'Dispositivo revocato.',
        'session_revoked' => 'Sessione revocata.',
        'notifications_read' => 'Notifiche segnate come lette.',
        'deleted' => 'Account cancellato.',
        'magic_link_sent' => 'Se l\'indirizzo è registrato, riceverai un collegamento per entrare.',
        'email_verified' => 'Indirizzo confermato.',
    ],

    'hidden_venues' => [
        'hide' => 'Non mostrarmi questo locale',
        'show' => 'Mostra di nuovo questo locale',
        'hidden' => 'Non vedrai più le date di questo locale negli elenchi, nella mappa e nelle proposte. Restano nei tuoi salvati e nei biglietti.',
        'shown' => 'Le date di questo locale tornano negli elenchi.',
        'hidden_notice' => 'Hai nascosto questo locale: le sue date non compaiono negli elenchi.',
        'title' => 'Locali nascosti',
        'help' => 'Le loro date non compaiono negli elenchi, nella mappa, nella ricerca e nelle proposte.',
        'none' => 'Nessun locale nascosto. Puoi nasconderne uno dalla sua scheda.',
    ],

    'access_needs' => [
        'title' => 'Le mie esigenze di accessibilità',
        'help' => 'Le applico da solo agli elenchi degli eventi quando hai fatto l’accesso. Puoi sempre scegliere «Mostra tutto» su una singola ricerca.',
        'banner' => 'Filtri del tuo profilo: :needs',
        'show_all' => 'Mostra tutto',
        'manage' => 'Cambia le esigenze',
    ],

    'attended' => [
        'title' => 'Le mie serate',
        'lead' => 'Le date in cui sei entrato con un biglietto inCittà, dalla più recente.',
        'empty' => 'Qui compariranno le serate in cui il tuo biglietto è passato dal controllo ingressi.',
        'entries' => '{1} Un ingresso|[2,*] :count ingressi',
        'menu' => 'Le mie serate',
        'empty_title' => 'Ancora nessuna serata',
        'tickets' => 'I miei biglietti',
        'count' => '{1} Una serata|[2,*] :count serate',
    ],
];
