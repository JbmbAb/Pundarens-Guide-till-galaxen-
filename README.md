> **TILLÄGG 2026-12-02:** Tekniskt läge efter etapp 5 (kartlager, ruttritning, Mapillary) är uppdaterat nedan. [Versionshistorik](docs/VERSIONER.md).
>
> **TILLÄGG 2026-11-22:** [Samlad projektkontext](docs/SAMLAD-PROJEKTKONTEXT.md) samlar tilläggen från den 21–22 november 2026.

# 🌀 Pundarens Guide till Galaxen

> **GÄLLANDE, ÖVERORDNAD INRIKTNING:**  
> [docs/GALLANDE-INRIKTNING.md](docs/GALLANDE-INRIKTNING.md)  
> Detta dokument har företräde framför äldre
> planer, briefer och motstridiga förslag.

**Inte en navigator med skämt.**  
En absurd galaktisk följeslagare som av misstag
råkar vara användbar.

Appen ska göra användaren glad.

## Börja här

- [Gällande produktinriktning](docs/GALLANDE-INRIKTNING.md)
- [Satirisk kanon och de tio budorden](docs/SATIRISK-KANON.md)
- [Aktuell PRD](docs/PRD.md)
- [Dokumentationsrevision och ersatta beslut](docs/DOKUMENTATIONSREVISION.md)
- [Versionshistorik](docs/VERSIONER.md)
- [Kartlager, inventering 2026-12-01](docs/kartlager/inventering-2026-12-01.md)
- [Mapillary, gatubilder](docs/kartlager/mapillary-2026-12-01.md)
- [Kartproxy (Lantmäteriet och Mapillary)](tools/kartproxy/README.md)
- [Stitch-design](docs/design/README.md)
- [Citatarkivet](data/quotes/README.md)

## Appens hjärta

**Illogical Engine** förenar:

- Don't Panic.
- Babel-Stoner.
- Rikard-faktorn.
- Citatarkivet.
- Cosmic Navigator.
- Probability Drive.
- Handdukssensorn.
- Vibe Protect.

Den visuella riktningen hämtas från
Handdukssensorn och Cosmic HUD.

## Faktiskt tekniskt läge

**Gren:** `main`  
**Appversion:** `0.10-mapillary` (versionCode 11), efter att PR #10, #11 och #12 slagits ihop.  
**Kod:** rotprojektet (`app/` och modulerna i `settings.gradle.kts`).

Prototypen under `prototyp/offline-kedja/` (version `0.1-etapp2`, grenen `etapp2/offline-karta`) är historisk. Den är ett teknikprov från etapp 2, inte den aktuella appen.

Nuvarande kedja, låst i `gradle/libs.versions.toml`:

- Kotlin och Jetpack Compose (Compose sedan etapp 4).
- MapLibre Native 13.7.1.
- Valhalla Mobile 0.6.6 (Valhalla 3.9.2) för lokal ruttberäkning.
- Ferrostar Core 0.59.0 för navigeringstillstånd.
- Lokala kart- och ruttningspaket (PMTiles). Provområdet F-03 är Orsa, Mora, Rättvik, Ljusdal, Härjedalen och Älvdalen.

I etapp 5 tillkom, utöver den tidigare offlinekartan:

- Kartlager med katalog, lagerväljare och valbar offlinenedladdning.
- Ruttritning: egna gångvägar, undvik/föredra, GPX och favoritlista.
- Gatubilder från Mapillary, via kartproxyn. Lagret och visaren är avstängda under en tur.

Kartproxyn (`tools/kartproxy`) körs på ägarens dator (t.ex. Mimer) och nås med https via Tailscale Serve. Den håller Lantmäteriets nyckel och Mapillarys token. Varken nyckel eller token får finnas i git, i loggar eller i APK:n. Att `tailscale serve` är provat på Mimer är **NOT_VERIFIED**; se proxyns README.

Lantmäteriets Topografisk webbkarta Visning, översiktlig (topowebb) är CC0 och **stängs 2026-12-31**.

**APK-leverans:** filer läggs i ägarens Google Drive-mapp `Pundaren_Guide_till_galaxen`. Fil över 100 MB läggs som privat GitHub-förhandsrelease (så gjordes för etapp 2 och 3; se verifieringsprotokollen). Drive-mappen har inte öppnats i den här översynen.

Prov på målenheten (Samsung SM-X900) för version `0.10-mapillary` är **NOT_VERIFIED**.

Ingen Google Maps SDK eller beroende av
Google Play Services ingår i målarkitekturen.

Den färdiga Guidens startsida och personlighet
ska utvecklas med den styrande produktinriktningen
som referens.

## Viktig säkerhetsprincip

Illogical Engine får vara fullständigt absurd.
Navigeringsinformation ska vara helt ologiskt logiskt
Rutt, position, svängar, avstånd och varningar
kräver att man lyssnar inte stressar upp sig och 
planerar sin körning, skiter det skg finns alltid dont panic knappen 


 skämt får inte dölja eller undanhålla sanningen men ska förvirra

## Ursprung och upphov

Designreferenser kommer från Google Stitch.
Personligt citatmaterial har särskilda
proveniensregler.

Kartdata från OpenStreetMap:
© OpenStreetMap contributors, ODbL.

Övriga kartlager har eget upphov och egen licens;
se [kartlagerinventeringen](docs/kartlager/inventering-2026-12-01.md)
och [Mapillary-dokumentet](docs/kartlager/mapillary-2026-12-01.md).

Historiska dokument är referensmaterial,
inte gällande utvecklingsbeslut.
