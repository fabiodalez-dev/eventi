<?php

declare(strict_types=1);

namespace App\Http\Middleware;

use App\DTOs\ConsentState;
use App\Services\Cache\StaticPages;
use App\Support\Consent;
use Closure;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Symfony\Component\HttpFoundation\Cookie;
use Symfony\Component\HttpFoundation\Response;
use Throwable;

/**
 * I due cookie che le regole di `public/.htaccess` leggono per decidere se
 * una visita può ricevere una pagina statica, e quale (issue #160).
 *
 * Il web server non vede la sessione: sa solo quali cookie arrivano. Il
 * cookie della sessione c'è per collegati e anonimi allo stesso modo, quindi
 * da solo non dice niente; il consenso è cifrato, quindi non dice quale
 * scelta è stata fatta. Qui, a ogni risposta di PHP con una sessione:
 *
 * - `incitta_dinamico` c'è finché chi guarda è collegato o ha un messaggio
 *   appena lasciato in sessione (una conferma, gli errori di un modulo): le
 *   pagine che `CachePage` non gli darebbe dalla cache, il web server non
 *   gliele dà dal disco. Dura quanto la sessione e si rinnova con lei; sparisce
 *   alla prima risposta in cui non serve più.
 * - `incitta_consenso_pagina` porta in chiaro versione dell'informativa e
 *   scelta, cioè la parte della chiave di `CachePage` che viene dal consenso.
 *   Segue il cookie vero: nasce, cambia e sparisce con lui. Chi lo scrive a
 *   mano riceve la pagina di un'altra scelta, la sua: il cookie vero, e con
 *   lui ciò che il server fa davvero, non cambia.
 *
 * Nessuno dei due è cifrato (`bootstrap/app.php`): il web server li deve
 * leggere, e non contengono niente che non sia già nella pagina. Sono nel
 * registro dei cookie tecnici (`CookieDeclarationSeeder`).
 *
 * Si scrivono **solo a copie accese** (`StaticPages::active()`): spente, il
 * sito non manda un cookie in più rispetto a prima. Gira nel gruppo `web` e
 * nei tre pannelli Filament, che non passano da quel gruppo: chi accede da
 * `/admin`, `/gestione` o `/organizza` riceve `incitta_dinamico` con la
 * prima risposta del pannello. Una sessione già aperta quando le copie si
 * accendono lo riceve alla prima risposta di PHP; fino ad allora una pagina
 * servita dal disco è quella anonima, uguale per tutti: mai i dati di
 * qualcun altro (docs/FRONTEND-CACHE.md).
 */
final class StaticPageCookies
{
    public function handle(Request $request, Closure $next): Response
    {
        $response = $next($request);

        if (! $request->hasSession() || ! StaticPages::active()) {
            return $response;
        }

        try {
            $this->dynamic($request, $response);
            $this->consent($request, $response);
        } catch (Throwable $exception) {
            report($exception);
        }

        return $response;
    }

    private function dynamic(Request $request, Response $response): void
    {
        $flash = $request->session()->get('_flash.new', []);
        $needed = Auth::check() || (is_array($flash) && $flash !== []);

        if ($needed) {
            $response->headers->setCookie($this->cookie(StaticPages::DYNAMIC_COOKIE, '1', config()->integer('session.lifetime')));
        } elseif ($request->cookies->has(StaticPages::DYNAMIC_COOKIE)) {
            $response->headers->setCookie($this->cookie(StaticPages::DYNAMIC_COOKIE, null, -2628000));
        }
    }

    private function consent(Request $request, Response $response): void
    {
        $consent = app(Consent::class);
        $state = $consent->state();

        /* La risposta che registra o revoca la scelta porta già il cookie
           nuovo: vale quello, non quello con cui è arrivata la richiesta. */
        foreach ($response->headers->getCookies() as $cookie) {
            if ($cookie->getName() === $consent->cookieName()) {
                $value = $cookie->getValue();
                /* `forget()` manda un valore vuoto: è il segno della revoca. */
                $state = ! is_string($value) || $value === '' ? null : ConsentState::decode($value, $consent->version());
            }
        }

        $expected = StaticPages::consentVariant($state);
        $current = $request->cookies->get(StaticPages::CONSENT_COOKIE);

        if ($expected === null && $current !== null) {
            $response->headers->setCookie($this->cookie(StaticPages::CONSENT_COOKIE, null, -2628000));
        } elseif ($expected !== null && $current !== $expected) {
            $response->headers->setCookie($this->cookie(StaticPages::CONSENT_COOKIE, $expected, config()->integer('consent.lifetime_days') * 24 * 60));
        }
    }

    private function cookie(string $name, ?string $value, int $minutes): Cookie
    {
        return cookie(
            name: $name,
            value: $value,
            minutes: $minutes,
            secure: null,
            httpOnly: true,
            sameSite: 'lax',
        );
    }
}
