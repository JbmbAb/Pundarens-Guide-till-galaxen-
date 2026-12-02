# Kartlager: inventering 2026-12-01 (Europe/Stockholm)

> **TILLÄGG 2026-12-02:** Mapillary (gatubilder) lades in i katalogen samma dag, efter den här inventeringen. Lagret finns i `data/kartlager/katalog.json` (id `mapillary`) och beskrivs i [mapillary-2026-12-01.md](mapillary-2026-12-01.md). Tabellen "I appen (ACCEPT)" nedan är den ursprungliga inventeringen och räknar inte upp Mapillary.


Ägarens beställning: "Möjlighet att nyttja samtliga kartlager som är godkända och tillgängliga" och
"Behöver ej vara offline enbart men MÖJLIGHET ska finnas". Varje endpoint är provad från verkstaden
(HTTP-status och innehållstyp, kartbild 256 px över Orsa i EPSG:3857). Licenserna är lästa i källan
som länkas. Status: ACCEPT = provad och licensen läst, NOT_VERIFIED = inte kunnat bekräfta, MISSING =
saknas. Ingenting är gissat. Inga nycklar eller tokens finns i den här filen.

Lagren med ACCEPT finns i appens katalog (`data/kartlager/katalog.json`). Övriga finns bara här.

## I appen (ACCEPT)

| Lager | Typ | Endpoint | Auth | HTTP | Licens (källa) | Upphov | Offline | Slutdatum |
|---|---|---|---|---|---|---|---|---|
| Terrängkarta (topowebb) | WMTS 3857 z0–15, via kartproxy som XYZ | maps.lantmateriet.se/open/topowebb-ccby/v1/wmts | OAuth2-token (proxy) | 200 image/png | CC0, [Geotorget](https://geotorget.lantmateriet.se/geodataprodukter/topografisk-webbkarta-visning-oversiktlig-api) | © Lantmäteriet | Tillåten (CC0) t.o.m. 2026-12-31 | **2026-12-31** ([avveckling](https://www.lantmateriet.se/sv/geodata/vara-produkter/Produktnyheter/Geografisk-information/avveckling-av-produkten-topografisk-webbkarta-visning-oversiktlig/)) |
| Terrängkarta, nedtonad | samma | samma, lager topowebb_nedtonad | samma | 200 (GetCapabilities; ruta via proxy 200) | CC0 | © Lantmäteriet | Tillåten t.o.m. 2026-12-31 | **2026-12-31** |
| Historiska flygbilder (1960, 1975, 1993–2005) | WMS, via kartproxy som XYZ | maps.lantmateriet.se/historiska-ortofoton/wms/v1 | OAuth2-token (proxy) | 200 image/jpeg | CC0, [Geotorget](https://geotorget.lantmateriet.se/geodataprodukter/ortofoto-historiska-visning-api). STAC-filerna märks CC-BY-4.0 | © Lantmäteriet | Tillåten | – |
| OpenStreetMap standard | XYZ | tile.openstreetmap.org | Eget User-Agent | 200 image/png | ODbL, [Tile Usage Policy](https://operations.osmfoundation.org/policies/tiles/) | © OpenStreetMap contributors | **Förbjuden** (policy §4) | – |
| OpenTopoMap | XYZ | a.tile.opentopomap.org | – | 200 image/png | CC-BY-SA, [about](https://opentopomap.org/about) | Kartdata © OSM-bidragsgivare, SRTM, Kartstil © OpenTopoMap (CC-BY-SA) | **Förbjuden** (inga massnedladdningar) | – |
| SGU Jordarter 1:25–100 000 | WMS | maps3.sgu.se/geoserver/jord/ows | – | 200 image/png | CC0, [SGU licensvillkor](https://www.sgu.se/produkter-och-tjanster/geologiska-data/om-geologiska-data/licensvillkor/) | Källa: Sveriges geologiska undersökning | Tillåten | – |
| SGU Berggrund 1:50–250 000 | WMS | maps3.sgu.se/geoserver/berg/ows | – | 200 image/png | CC0 (samma) | Källa: SGU | Tillåten | – |
| Skyddade områden (Naturvårdsregistret) | WMS | geodata.naturvardsverket.se/naturvardsregistret/wms | – | 200 image/png | CC0, [beskrivning 1.5](https://geodata.naturvardsverket.se/nedladdning/naturvardsregistret/Naturvardsregistret_beskrivning_av_oppna_data.pdf) | Källa: Naturvårdsverket | Tillåten | – |
| Natura 2000 | WMS | geodata.naturvardsverket.se/n2000/wms | – | 200 image/png | CC0 (samma) | Källa: Naturvårdsverket | Tillåten | – |
| Nyckelbiotoper | WMS | geodpags.skogsstyrelsen.se/…/GeodataportalVisaNyckelbiotop/MapServer/WMSServer | – | 200 image/png | CC0, [Skogsstyrelsens villkor](https://www.skogsstyrelsen.se/e-tjanster-och-kartor/karttjanster/geodatatjanster/villkor/) | Källa: Skogsstyrelsen | Tillåten | – |
| Avverkningsanmälningar | WMS | …/GeodataportalVisaAvverkningsanmalan/MapServer/WMSServer | – | 200 image/png | CC0 (samma) | Källa: Skogsstyrelsen | Tillåten (åldras snabbt) | – |
| Fornlämningar m.m. (RAÄ) | WMS | pub.raa.se/visning/lamningar_v1/wms | – | 200 image/png | "Fria att använda, ange gärna källa", [RAÄ Fornsök FAQ](https://www.raa.se/hitta-information/fornsok/fragor-och-svar-om-fornsok/). Exakt CC0/CC BY för WMS: NOT_VERIFIED | Källa: Riksantikvarieämbetet | Tillåten | – |

Lantmäteriets lager når appen bara via ägarens kartproxy (`tools/kartproxy`), som håller nyckeln.
Proxyn provades mot Lantmäteriet 2026-12-01: alla fyra vägarna gav 200 med bild.

## Inte i appen

| Lager | Status | Vad som hänt / vad som saknas |
|---|---|---|
| Terrängkarta Nedladdning, raster (GeoPackage, STAC-karta) | NOT_VERIFIED (403) | CC BY 4.0, gratis ([villkor](https://www.lantmateriet.se/globalassets/geodata/geodataprodukter/anvandningsvillkor-for-twk_nedladdning.pdf)). dl1 svarar 403 med nuvarande token. Troligen krävs prenumeration på API:t i Lantmäteriets API-portal. Ersättare efter 2026-12-31 |
| Ortofoto (aktuellt), maps.lantmateriet.se/ortofoto/wms/v1.3 | NOT_VERIFIED (403) | Ingen åtkomst med nuvarande token. Licens inte läst |
| Markhöjdmodell 1 m (STAC-höjd dtm-cog) → terrängskuggning | ACCEPT för åtkomst (206), inte byggt | CC-BY-4.0 / användningsvillkor för värdefulla datamängder (STAC-länk). Ingen visningstjänst hittad. Terrängskuggning måste räknas fram i verkstaden eller på Mimer och läggas som PMTiles. Inte gjort |
| Generalstabskartan, Ekonomiska kartan, Häradsekonomiska kartan | NOT_VERIFIED | CC0 enligt Geotorget, bara FTP (ftp://download-opendata.lantmateriet.se/). Port 21 går inte att nå från verkstaden. Ingen WMS hittad |
| CyclOSM | NOT_VERIFIED | Ruta 200, men användningsvillkoren för tile.openstreetmap.fr är inte lästa |
| Trafikverket NVDB | MISSING | Nedladdning via Lastkajen kräver konto. Inget konto finns |
| SMHI (radar m.m.) | NOT_VERIFIED | API:t svarar 200, men ingen kartrutetjänst i 3857 är provad och licensen inte läst |
| Länsstyrelsen (riksintressen m.m.) | NOT_VERIFIED | Den gissade WMS-adressen gav 499. Rätt endpoint inte hittad |
| Google Maps/Earth | Utesluten | Googles tjänster är förbjudna i appen |

## Storlek för offline (uppskattning)

Snitt per ruta mätt över Orsa centrum (tätort, alltså snarare för högt): terrängkarta ~50 kB,
historisk flygbild ~19 kB, överlägg 2–20 kB. För en 10×10 km-ruta: terrängkarta upp till z15 ≈ 22 MB,
flygbild per årtal upp till z16 ≈ 32 MB. Hela F-03 upp till z14: terrängkarta ≈ 3,1 GB. Appen har ett
tak på 30 000 rutor per nedladdning.
