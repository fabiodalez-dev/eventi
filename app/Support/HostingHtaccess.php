<?php

declare(strict_types=1);

namespace App\Support;

/**
 * Il blocco che cPanel aggiunge in fondo a `public/.htaccess` per servire il
 * sito con PHP 8.4.
 *
 * Dalla issue #160 lo stesso blocco, identico, chiude il file versionato:
 * con lui al suo posto cPanel non ha niente da aggiungere e git niente da
 * sovrascrivere. `isOnlyPhp84Handler()` riconosce il server rimasto al file
 * di prima, a cui cPanel l'ha aggiunto da sé.
 */
final class HostingHtaccess
{
    public const BLOCK = <<<'HTACCESS'
# php -- BEGIN cPanel-generated handler, do not edit
# Set the “ea-php84” package as the default “PHP” programming language.
<IfModule mime_module>
  AddHandler application/x-httpd-ea-php84 .php .php8 .phtml
</IfModule>
# php -- END cPanel-generated handler, do not edit
HTACCESS;

    /** Il file sul server è quello versionato più il solo blocco di cPanel? */
    public static function isOnlyPhp84Handler(string $original, string $current): bool
    {
        return rtrim($current) === rtrim($original)."\n\n".self::BLOCK;
    }

    /** Il file finisce con il blocco di cPanel, identico? */
    public static function endsWithPhp84Handler(string $content): bool
    {
        return str_ends_with(rtrim($content), "\n\n".self::BLOCK);
    }
}
