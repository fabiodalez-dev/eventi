# Misurare le prestazioni

`php artisan serve` non comprime le risposte e usa un solo processo. Per questo
non va usato per confrontare Lighthouse o il TTFB con la produzione.

Il server locale di misura è FrankenPHP:

```bash
brew install dunglas/frankenphp/frankenphp
frankenphp php-server --root public --listen 127.0.0.1:8094
```

Verificare che la risposta sia compressa:

```bash
curl -sS -o /dev/null -D - -H 'Accept-Encoding: br, gzip' http://127.0.0.1:8094/ | grep -i content-encoding
```

Poi eseguire Lighthouse con lo stesso profilo usato per le misure precedenti:

```bash
npx lighthouse http://127.0.0.1:8094/ --output=json --quiet --chrome-flags="--headless"
```

Un numero locale e uno di produzione non sono confrontabili se i database
contengono eventi diversi. Fra i due ambienti si confrontano CSS, JavaScript e
font, che provengono dalla stessa build; non il peso o il tempo delle immagini.

## Tetti di peso

Il peso di ciò che una pagina scarica prima di potersi eseguire ha un tetto, verificato in due posti. `tests/Feature/Web/FirstLoadTest.php` legge `public/build/manifest.json` e misura i file compressi: 30 kB per `app.js` con ciò che importa in modo statico, 35 kB aggiungendo `map.js`, 38 kB per `app.css`, 30 kB per le animazioni e 10 per Flip. Gira con gli altri test, quindi vale anche quando Lighthouse è in pausa. `lighthouserc.cjs` ferma il lavoro sopra 75 kB di script e 40 kB di fogli di stile trasferiti per pagina, sopra 0,1 di spostamento dell'impaginazione e sopra 300 ms di tempo di blocco.

Sono tetti, non obiettivi: stanno larghi rispetto ai valori del 2 dicembre 2026 (24,1 kB, 28,8 kB, 31,3 kB, 28,6 kB e 9,2 kB; 60 kB di script e 32,5 kB di CSS trasferiti). Quando il peso cresce per una ragione buona si alza il numero, nel test e in `lighthouserc.cjs`, con la ragione nel messaggio di commit.

Per vedere che cosa importa che cosa, dopo `npm run build`:

```bash
node -e 'const m=require("./public/build/manifest.json");for(const[k,v]of Object.entries(m))if(v.file.endsWith(".js"))console.log(k,"->",v.file,"statici:",v.imports??[],"a richiesta:",v.dynamicImports??[])'
```

Un file che compare fra gli «statici» di `resources/js/app.js` viene scaricato da ogni pagina prima del primo script.
