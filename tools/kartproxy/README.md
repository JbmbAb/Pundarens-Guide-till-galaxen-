# Kartproxy (Lantmäteriet) för Pundarens Guide

Lantmäteriets lager (terrängkartan och de historiska flygbilderna) kräver en nyckel och en token.
Varken nyckel eller token får finnas i APK:n. Därför kör ägaren den här lilla proxyn på en egen dator
(t.ex. Mimer). Den håller nyckeln och delar ut vanliga kartrutor till appen.

* Bara Pythons standardbibliotek (3.9+). Inga beroenden.
* Nyckeln läses ur miljövariabeln `LANTMATERIET_API_KEY` i formen `nyckel hemlighet` (consumer key och
  consumer secret från Lantmäteriets API-portal). Den skrivs aldrig ut. Inte heller token skrivs ut.
* Proxyn byter nyckeln mot en OAuth2-token (client_credentials, giltig 1 h) och förnyar den själv.
* Rutorna cachas på disk i 7 dygn (`~/.cache/pundaren-kartproxy`). Det skonar Lantmäteriet och gör att
  samma områden går fort.
* Lyssnar bara på `127.0.0.1:8787`.

## Starta

```sh
export LANTMATERIET_API_KEY="…"          # sätts av dig, skrivs inte i någon fil i repot
python3 tools/kartproxy/kartproxy.py      # --port, --cache, --cache-dygn går att ändra
```

## Nå den från telefonen (https)

Appen godtar bara https (`usesCleartextTraffic="false"`). Det enklaste är Tailscale Serve, som ger
ett ts.net-certifikat och bara släpper in enheter i ditt eget tailnet:

```sh
tailscale serve --bg 8787
```

Skriv sedan in adressen som `tailscale serve status` visar (t.ex. `https://mimer.<tailnet>.ts.net`)
under **Kartlager → Kartproxy** i appen. NOT_VERIFIED: kommandot är inte provat på Mimer. Syntaxen för
`tailscale serve` har ändrats mellan versioner, så kontrollera med `tailscale serve --help`.

## Vägar

| Väg | Källa | Licens |
|---|---|---|
| `/lm/topowebb/{z}/{x}/{y}.png` | Topografisk webbkarta Visning, översiktlig (WMTS 3857, z 0–15) | CC0, **stängs 2026-12-31** (proxyn svarar 410 därefter) |
| `/lm/topowebb_nedtonad/{z}/{x}/{y}.png` | samma, nedtonad | CC0, stängs 2026-12-31 |
| `/lm/historiska/{kod}/{z}/{x}/{y}.jpg` | Ortofoto historiska Visning (WMS GetMap per ruta) | CC0 |
| `/halsa` | `{"ok": true, "token": true/false, "mapillary": true/false}` | – |
| `/mly/tiles/{z}/{x}/{y}.mvt` | Mapillary täckningsrutor (vektor, z 0–14) | Mapillarys villkor; mellanlagras inte på disk |
| `/mly/nara?lat=..&lon=..` | närmaste Mapillary-bild inom 60 m (Graph API) | bilder CC BY-SA 4.0 |
| `/mly/bild/{id}` och `/mly/bild/{id}.jpg` | bildens uppgifter (fotograf, datum, sekvens, länk) och bilden 1024 px | CC BY-SA 4.0 |
| `/mly/sekvens/{id}` | bildernas id i sekvensens ordning | – |

`{kod}` är `OI.Histortho_60`, `OI.Histortho_75` eller `OI.Histortho_bw_1993` … `OI.Histortho_bw_2005`
(och `color`/`ir` 2002–2005). Andra värden nekas.

## Prövat

2026-12-01 i verkstaden: alla vägarna ovan gav 200 med bild mot Lantmäteriet. En upprepad ruta kom
ur cachen. Varken nyckel eller token fanns i logg, svar eller cache. Tester utan nät:
`python3 -m unittest tools/kartproxy/test_kartproxy.py`.

## Efter 2026-12-31

Terrängkartan kan då inte längre strömmas fritt. Alternativ (Lantmäteriets avvecklingssida):
Topografisk webbkarta Nedladdning, raster (CC BY 4.0, gratis, men kräver prenumeration i API-portalen;
gav 403 med nuvarande nyckel) som egen plattserver här, eller den avgiftsbelagda Visning, cache.

## Mapillary (gatubilder)

Sätt Mapillarys klientnyckel (från mapillary.com/dashboard/developers) i miljön innan proxyn startas:

```
export MAPILLARY_TOKEN=...   # skrivs aldrig ut
```

Saknas den svarar `/mly/*` med 503 och resten fungerar som vanligt. Nyckeln skickas bara till Mapillary:
i rutadressen (det enda sättet för vektorrutor) och som `Authorization: OAuth`-huvud till Graph API.
Den finns aldrig i svar till appen, i loggen eller på disk. Loggen skriver inte ut frågedelen, så platsen
där användaren tryckte hamnar inte i loggen. Mapillarys svar mellanlagras inte på disk, eftersom villkoren
inte uttryckligen tillåter det.

Prövat 2026-12-01 i verkstaden med ägarens nyckel: alla `/mly`-vägar gav 200, bildfilen var en JPEG, och
nyckeln fanns inte i svar eller logg.


## Lokal PostGIS (via Tailscale Serve)

Om du har en lokal PostgreSQL/PostGIS-databas på hemnätverket (t.ex. `192.168.50.132:33297`) kan kartproxyn
exponera dess geometritabeller som Mapbox Vector Tiles (MVT) över HTTPS i ditt tailnet, utan att databasen
eller lösenordet någonsin exponeras i appen.

1. Installera PostgreSQL-drivrutinen i Python på Mimer (krävs bara om `POSTGIS_DSN` används):

```powershell
python -m pip install "psycopg[binary]"
```

2. Sätt `POSTGIS_DSN` i PowerShell-sessionen (skrivs aldrig till fil, logg eller git) och starta proxyn:

```powershell
$env:POSTGIS_DSN = "postgresql://<användare>:<lösenord>@192.168.50.132:33297/<databas>"
python tools/kartproxy/kartproxy.py --port 8787
```

Proxyn kan startas med enbart `POSTGIS_DSN`, eller tillsammans med `LANTMATERIET_API_KEY` och `MAPILLARY_TOKEN`.

3. Exponera proxyn med HTTPS i ditt tailnet via Tailscale Serve (appen tillåter bara `https://`):

```powershell
tailscale serve --bg 8787
```

(Om port 443 redan används kan du i stället köra `tailscale serve --bg --https=8787 8787` och ange `https://mimer.<tailnet>.ts.net:8787` i appen.)

### Vägar för PostGIS

| Väg | Innehåll |
|---|---|
| `/halsa` | JSON med `"postgis": true/false` (utan hemligheter) |
| `/postgis/lager` | Listar tillgängliga geometritabeller från `geometry_columns` (exkl. systemscheman) |
| `/postgis/tiles/{schema}.{tabell}/{z}/{x}/{y}.mvt` | Vektorruta (MVT, `ST_AsMVT`/`ST_AsMVTGeom` i EPSG:3857); svarar `204` om rutan är tom |

Bara tabeller som finns i `geometry_columns` (och har giltiga identifierare) tillåts, anslutningen öppnas
skrivskyddad (`default_transaction_read_only=on`) och `POSTGIS_DSN` syns aldrig i svar, felmeddelanden eller logg.
