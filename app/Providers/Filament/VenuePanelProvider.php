<?php

declare(strict_types=1);

namespace App\Providers\Filament;

use App\Filament\Shared\ManagementBell;
use App\Filament\Support\PanelNavigation;
use App\Filament\Venue\Pages\Dashboard;
use App\Http\Middleware\AuthenticatePanel;
use App\Http\Middleware\AuthenticatePanelSession;
use App\Http\Middleware\RevalidateImpersonation;
use App\Http\Middleware\StaticPageCookies;
use App\Models\User;
use App\Models\Venue;
use Filament\FontProviders\LocalFontProvider;
use Filament\Http\Middleware\DisableBladeIconComponents;
use Filament\Http\Middleware\DispatchServingFilamentEvent;
use Filament\Navigation\NavigationBuilder;
use Filament\Panel;
use Filament\PanelProvider;
use Filament\Support\Colors\Color;
use Filament\View\PanelsRenderHook;
use Illuminate\Cookie\Middleware\AddQueuedCookiesToResponse;
use Illuminate\Cookie\Middleware\EncryptCookies;
use Illuminate\Foundation\Http\Middleware\PreventRequestForgery;
use Illuminate\Routing\Middleware\SubstituteBindings;
use Illuminate\Session\Middleware\StartSession;
use Illuminate\Support\Facades\Blade;
use Illuminate\View\Middleware\ShareErrorsFromSession;

/**
 * Il pannello dei locali, §10 del piano.
 *
 * **Chi lo usa non è seduto a una scrivania.** È in piedi dietro al bancone,
 * con il telefono in una mano: ogni scelta qui dentro è subordinata a questo.
 * Il menu ha gli stessi gruppi degli altri due pannelli, tutti aperti
 * (`PanelNavigation`); nessuna colonna che non si legga su 390 pixel,
 * nessuna azione che non si possa premere con il pollice.
 *
 * **Tenancy su `Venue`.** Il locale sta nell'indirizzo
 * (`/gestione/{slug}/eventi`) e Filament restringe da sé ogni query a quello,
 * ma la restrizione non è il muro: il muro sono
 * `User::canAccessTenant()`, che risponde 404 a un locale che non è tuo prima
 * ancora di aprire la pagina, e le Policy di `app/Policies`, che verificano il
 * `venue_id` riga per riga. Tre barriere per la stessa domanda, perché §18
 * scenario F chiede che regga anche a un ID scritto a mano nell'indirizzo.
 *
 * **Nessuna registrazione libera.** Chi entra qui è stato invitato — dalla
 * redazione come referente, o da un referente come collaboratore
 * (`InviteVenueMemberAction`). Si entra dal login unico del sito (`/accedi`),
 * e il recupero della password è quello del sito: è il collegamento che
 * l'invito stesso porta con sé.
 */
class VenuePanelProvider extends PanelProvider
{
    public function panel(Panel $panel): Panel
    {
        return $panel
            ->id('venue')
            ->path('gestione')
            /*
             * Menu laterale e menu della persona come negli altri due
             * pannelli (`PanelNavigation`): «Biglietti e partecipanti» e
             * «Il tuo accesso» ora sono voci del menu laterale.
             */
            ->navigation(fn (NavigationBuilder $builder): NavigationBuilder => PanelNavigation::venue($builder))
            ->userMenuItems(PanelNavigation::userMenu())
            ->renderHook(PanelsRenderHook::USER_MENU_PROFILE_BEFORE, fn () => view('filament.partials.user-menu-identity'))
            // Accesso e recupero della password sono quelli del sito; il tema pure: vedi `AdminPanelProvider`.
            ->darkMode(true)
            ->themeSwitcher(false)
            ->renderHook(PanelsRenderHook::HEAD_START, fn () => view('filament.partials.theme-bootstrap'))
            ->renderHook(PanelsRenderHook::TOPBAR_END, fn () => view('filament.partials.topbar-actions'))
            /*
             * La campanella degli avvisi a chi gestisce (D74): gli stessi
             * dell'area «Notifiche» dell'app, di questo soggetto. Non pigra:
             * il soggetto si legge al montaggio, quando la pagina del
             * pannello conosce ancora il tenant.
             */
            ->databaseNotifications(livewireComponent: ManagementBell::class, isLazy: false)
            ->font('Manrope Variable', provider: LocalFontProvider::class)
            ->viteTheme('resources/css/filament/admin/theme.css')
            ->brandName(fn (): string => (string) config('app.name'))
            ->colors([
                'primary' => Color::hex('#b54d23'),
            ])
            ->tenant(Venue::class, ownershipRelationship: 'venue')
            // Lo switcher ha senso solo per chi gestisce più di un locale:
            // a tutti gli altri sarebbe un menu con una voce sola.
            ->tenantMenu(fn (): bool => self::managesSeveralVenues())
            ->discoverResources(in: app_path('Filament/Venue/Resources'), for: 'App\Filament\Venue\Resources')
            ->discoverPages(in: app_path('Filament/Venue/Pages'), for: 'App\Filament\Venue\Pages')
            ->discoverWidgets(in: app_path('Filament/Venue/Widgets'), for: 'App\Filament\Venue\Widgets')
            ->pages([
                Dashboard::class,
            ])
            /*
             * Il segnaposto trascinabile dei moduli.
             *
             * **Non `->assets()` con `Vite::asset()`.** Quel metodo risolve il
             * percorso *quando il pannello si registra*, e i provider vengono
             * istanziati anche da `package:discover` — che gira dentro
             * `composer install`, prima che gli asset esistano. Il risultato
             * era `ViteManifestNotFoundException` a ogni installazione pulita:
             * verde in locale, dove il manifest c'era gia', e rosso sulla CI
             * su tutti e tre i job insieme, compresa l'analisi statica che con
             * le mappe non c'entra niente.
             *
             * Con il render hook la risoluzione avviene mentre si disegna la
             * pagina, quando il manifest c'e' per definizione.
             *
             * `@vite` marca i moduli da se': Vite compila con
             * `import`/`export`, e servito come script classico il browser si
             * ferma su «Cannot use import statement outside a module» — un
             * errore che parla di sintassi mentre il guasto e' una mappa che
             * non compare.
             */
            ->renderHook(
                PanelsRenderHook::HEAD_END,
                fn (): string => Blade::render("@vite(['resources/js/filament-map.js', 'resources/css/filament-map.css'])"),
            )

            ->middleware([
                EncryptCookies::class,
                AddQueuedCookiesToResponse::class,
                StartSession::class,
                AuthenticatePanelSession::class,
                RevalidateImpersonation::class,
                /* Chi è collegato al pannello non deve ricevere dal web
                   server le pagine pubbliche statiche (issue #160). */
                StaticPageCookies::class,
                ShareErrorsFromSession::class,
                PreventRequestForgery::class,
                SubstituteBindings::class,
                DisableBladeIconComponents::class,
                DispatchServingFilamentEvent::class,
            ])
            ->authMiddleware([
                AuthenticatePanel::class,
            ]);
    }

    private static function managesSeveralVenues(): bool
    {
        $user = auth()->user();

        return $user instanceof User && $user->managesSeveralVenues();
    }
}
